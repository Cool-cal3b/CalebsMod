package go_services

import (
	"encoding/json"
	"fmt"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"time"
)

const (
	// The staging directory sits next to the running executable so that every
	// rename during the swap stays on one volume and is therefore atomic. A
	// staging directory in %TEMP% can land on a different drive, where
	// os.Rename degrades to a copy and stops being crash-safe.
	updateStagingDir = ".calebsmod-update"

	// Windows refuses to delete a running executable but allows renaming it,
	// which is what makes an in-process self-update possible at all. The
	// displaced binary keeps this suffix until a later launch can remove it.
	//
	// macOS has no such restriction - a running .app can be replaced outright -
	// but the same rename-aside dance is used there anyway, because it is what
	// makes the swap recoverable: an interruption leaves either the old install
	// or the new one, never a half-written one.
	oldExeSuffix = ".old"

	versionFileName = "CurrentCalebModClientVersion.txt"

	updateDownloadTimeout = 10 * time.Minute

	// A release smaller than this is a truncated download or an error page,
	// never a real Wails build.
	minReleaseZipBytes = 1024 * 1024
)

// ReleaseInfo is the payload of /api/server/latest-client-release. Sha256 is
// optional: releases uploaded before the server started publishing a digest
// have none, and those fall back to the size check alone.
type ReleaseInfo struct {
	Version     string `json:"version"`
	DownloadURL string `json:"downloadUrl"`
	Sha256      string `json:"sha256,omitempty"`
}

// UpdateStatus describes how the running binary compares to the latest
// release. Supported is false when this build was not installed by the
// bootstrapper - a dev run or a hand-copied exe - where replacing the binary
// underneath the developer would be surprising rather than helpful.
type UpdateStatus struct {
	CurrentVersion  string `json:"currentVersion"`
	LatestVersion   string `json:"latestVersion"`
	UpdateAvailable bool   `json:"updateAvailable"`
	Supported       bool   `json:"supported"`
	Error           string `json:"error,omitempty"`
}

// UpdateProgress drives the update UI. Total is 0 while the size of the work
// is still unknown, which the frontend renders as an indeterminate bar.
type UpdateProgress struct {
	Phase string `json:"phase"`
	Done  int64  `json:"done"`
	Total int64  `json:"total"`
}

var updateProgressHandler func(UpdateProgress)

func SetUpdateProgressHandler(fn func(UpdateProgress)) {
	updateProgressHandler = fn
}

func reportUpdateProgress(phase string, done, total int64) {
	if updateProgressHandler != nil {
		updateProgressHandler(UpdateProgress{Phase: phase, Done: done, Total: total})
	}
}

func versionFilePath() (string, error) {
	// The version file lives in the bootstrapper's data directory regardless of
	// where the executable itself was started from, so the bootstrapper and the
	// self-updater always read the same number. On macOS those are genuinely
	// different places - state in ~/Library, the bundle in ~/Applications.
	dir, err := AppDataDir()
	if err != nil {
		return "", err
	}
	return filepath.Join(dir, versionFileName), nil
}

// installTarget is the thing an update replaces: the executable on Windows,
// the whole .app bundle on macOS.
//
// This is the distinction that makes filepath.Dir(os.Executable()) wrong on a
// Mac. There the running binary is at
// <app>/Contents/MacOS/CalebsModClient, so treating its parent as the install
// directory would stage the download inside the bundle being replaced and swap
// only the inner Mach-O, leaving the bundle's Info.plist and resources behind.
func installTarget(exePath string) string {
	if runtime.GOOS != "darwin" {
		return exePath
	}

	// Walk up out of Contents/MacOS to the bundle root. Falls back to the
	// executable itself if this build is not running from a bundle at all,
	// which is the case for `wails dev` and a bare `go build`.
	dir := filepath.Dir(exePath)
	for dir != "" && dir != string(filepath.Separator) {
		if strings.HasSuffix(dir, ".app") {
			return dir
		}
		parent := filepath.Dir(dir)
		if parent == dir {
			break
		}
		dir = parent
	}
	return exePath
}

// parseVersion splits the "X.YY" release format into comparable numbers.
func parseVersion(v string) (int, int, bool) {
	parts := strings.Split(strings.TrimSpace(v), ".")
	if len(parts) != 2 {
		return 0, 0, false
	}
	major, err := strconv.Atoi(parts[0])
	if err != nil {
		return 0, 0, false
	}
	minor, err := strconv.Atoi(parts[1])
	if err != nil {
		return 0, 0, false
	}
	return major, minor, true
}

// isNewerVersion reports whether latest is strictly ahead of current. Ordering
// matters rather than plain inequality: pointing a client at a server that has
// rolled a release back should not prompt anyone to "update" downwards, and an
// unparseable version on either side means we stay quiet instead of guessing.
func isNewerVersion(current, latest string) bool {
	cMajor, cMinor, cOK := parseVersion(current)
	lMajor, lMinor, lOK := parseVersion(latest)
	if !cOK || !lOK {
		return false
	}
	if lMajor != cMajor {
		return lMajor > cMajor
	}
	return lMinor > cMinor
}

// FetchLatestRelease asks the server which client build is current.
func FetchLatestRelease() (ReleaseInfo, error) {
	var release ReleaseInfo

	resp, err := MakeGetRequest(LatestReleaseEndpoint())
	if err != nil {
		return release, err
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		return release, fmt.Errorf("server returned status %d", resp.StatusCode)
	}

	if err := json.NewDecoder(resp.Body).Decode(&release); err != nil {
		return release, fmt.Errorf("could not read the release info: %w", err)
	}
	if release.Version == "" || release.DownloadURL == "" {
		return release, fmt.Errorf("server returned an incomplete release")
	}
	if runtime.GOOS == "linux" && release.Sha256 == "" {
		return release, fmt.Errorf("server did not publish a checksum for the Linux release")
	}
	return release, nil
}

// CheckForClientUpdate compares the installed version against the server. It
// reports failures in the returned struct rather than as an error: a client
// that cannot reach the server should still start and play offline, so the UI
// wants a status it can show quietly, not an exception.
func CheckForClientUpdate() UpdateStatus {
	status := UpdateStatus{CurrentVersion: GetClientVersion()}

	// No version file means the bootstrapper never installed this binary.
	status.Supported = status.CurrentVersion != "" && !IsRunningInDevMode()
	if !status.Supported {
		return status
	}

	release, err := FetchLatestRelease()
	if err != nil {
		status.Error = err.Error()
		return status
	}

	status.LatestVersion = release.Version
	status.UpdateAvailable = isNewerVersion(status.CurrentVersion, release.Version)
	return status
}

// currentExePath resolves the running binary, following any symlink so the
// swap targets the real file rather than a link to it.
func currentExePath() (string, error) {
	exe, err := os.Executable()
	if err != nil {
		return "", err
	}
	if resolved, err := filepath.EvalSymlinks(exe); err == nil {
		return resolved, nil
	}
	return exe, nil
}

// ApplyClientUpdate downloads the latest release and replaces the running
// executable with it, returning the path to relaunch.
//
// The swap is the rename dance Windows allows on a running image: the live
// executable is renamed aside, the new one is renamed into its place, and the
// displaced file is deleted by a later launch once the process holding it has
// exited. Every step is a rename within one directory, so an interruption
// leaves either the old binary or the new one in place, never a half-written
// file - which is the failure the copy-over-the-top install could produce.
func ApplyClientUpdate() (string, error) {
	exePath, err := currentExePath()
	if err != nil {
		return "", fmt.Errorf("could not locate the running client: %w", err)
	}
	target := installTarget(exePath)
	installDir := filepath.Dir(target)
	unlock, err := lockClientUpdate(installDir)
	if err != nil {
		return "", fmt.Errorf("could not lock the client installation: %w", err)
	}
	defer unlock()

	release, err := FetchLatestRelease()
	if err != nil {
		return "", err
	}

	current := GetClientVersion()
	if !isNewerVersion(current, release.Version) {
		return "", fmt.Errorf("no newer version to install (installed %s, server has %s)", current, release.Version)
	}

	staging, err := os.MkdirTemp(installDir, updateStagingDir+"-")
	if err != nil {
		return "", fmt.Errorf("could not create the update folder: %w", err)
	}
	defer os.RemoveAll(staging)

	zipPath := filepath.Join(staging, "client.zip")
	reportUpdateProgress("downloading", 0, 0)
	if err := downloadRelease(zipPath, release.DownloadURL); err != nil {
		return "", fmt.Errorf("download failed: %w", err)
	}

	reportUpdateProgress("verifying", 0, 0)
	if err := verifyReleaseZip(zipPath, release.Sha256); err != nil {
		return "", err
	}

	reportUpdateProgress("extracting", 0, 0)
	extractDir := filepath.Join(staging, "extracted")
	if err := ExtractZip(zipPath, extractDir); err != nil {
		return "", fmt.Errorf("could not unpack the update: %w", err)
	}

	newExe := findClientExecutable(extractDir)
	if newExe == "" {
		return "", fmt.Errorf("the downloaded release did not contain %s", ClientAppName())
	}
	if err := PrepareNotificationAgentForUpdate(); err != nil {
		return "", err
	}

	reportUpdateProgress("installing", 0, 0)
	swap := swapExecutable
	if runtime.GOOS == "linux" {
		// Linux can atomically replace a running executable.
		swap = os.Rename
	}
	if err := swap(target, newExe); err != nil {
		_ = EnsureNotificationAgentRunning()
		return "", fmt.Errorf("could not replace the installed client: %w", err)
	}

	if err := writeInstalledVersion(release.Version); err != nil {
		// The new binary is already in place, so the update did happen. A
		// stale version file only means the next check offers the same update
		// again, which is recoverable; failing here is not.
		fmt.Printf("Warning: could not record the new version: %v\n", err)
	}

	// A user who only ever updates from inside the app never re-runs the
	// bootstrapper, so this is the point where a pre-shortcut install, or one
	// whose shortcut was deleted, gets a Start Menu entry back. Existing entries
	// are refreshed with the Windows notification identity.
	if err := EnsureClientShortcut(); err != nil {
		fmt.Printf("Note: could not create the Start Menu shortcut: %v\n", err)
	}
	if err := StartUpdatedNotificationAgent(target); err != nil {
		fmt.Printf("Note: could not start the updated notification agent: %v\n", err)
	}

	reportUpdateProgress("done", 1, 1)

	// Relaunching wants the bundle on macOS, not the Mach-O inside it.
	return target, nil
}

// swapExecutable puts newExe at exePath, moving the running binary aside. On
// failure it restores the original so the user is never left without a client.
//
// Every path here is RemoveAll rather than Remove because on macOS the thing
// being swapped is an .app bundle - a directory - and Remove refuses those.
func swapExecutable(exePath, newExe string) error {
	oldPath := exePath + oldExeSuffix

	// A leftover from a previous update would block the rename below.
	os.RemoveAll(oldPath)

	if err := os.Rename(exePath, oldPath); err != nil {
		return fmt.Errorf("could not move the current client aside: %w", err)
	}

	if err := os.Rename(newExe, exePath); err != nil {
		// Put the working client back before giving up.
		if restoreErr := os.Rename(oldPath, exePath); restoreErr != nil {
			return fmt.Errorf("update failed (%w) and the original client could not be restored from %s: %v", err, oldPath, restoreErr)
		}
		return fmt.Errorf("could not install the new client: %w", err)
	}

	return nil
}

func writeInstalledVersion(version string) error {
	path, err := versionFilePath()
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(path), 0755); err != nil {
		return err
	}
	return os.WriteFile(path, []byte(version), 0644)
}

// downloadRelease streams the release zip to disk, reporting progress so a
// slow connection does not look like a hang.
func downloadRelease(dest, url string) error {
	client := &http.Client{Timeout: updateDownloadTimeout}

	resp, err := client.Get(url)
	if err != nil {
		return err
	}
	defer resp.Body.Close()

	if resp.StatusCode != http.StatusOK {
		return fmt.Errorf("server returned status %d", resp.StatusCode)
	}

	out, err := os.Create(dest)
	if err != nil {
		return err
	}
	defer out.Close()

	total := resp.ContentLength
	var done int64
	buf := make([]byte, 64*1024)

	for {
		n, readErr := resp.Body.Read(buf)
		if n > 0 {
			if _, writeErr := out.Write(buf[:n]); writeErr != nil {
				return writeErr
			}
			done += int64(n)
			reportUpdateProgress("downloading", done, total)
		}
		if readErr == io.EOF {
			break
		}
		if readErr != nil {
			return readErr
		}
	}

	// A connection cut mid-transfer otherwise looks like a complete download
	// of a smaller file, and would go on to replace a working binary.
	if total > 0 && done != total {
		return fmt.Errorf("download ended early (%d of %d bytes)", done, total)
	}

	return out.Sync()
}

// verifyReleaseZip checks the download before anything is allowed to replace a
// working binary. When the server publishes a digest this is a real integrity
// check; without one only the size is known, which still catches truncated
// downloads and error pages served in place of the file.
func verifyReleaseZip(path, expectedSha256 string) error {
	info, err := os.Stat(path)
	if err != nil {
		return err
	}
	if info.Size() < minReleaseZipBytes {
		return fmt.Errorf("the downloaded update is too small (%d bytes) to be a real release", info.Size())
	}

	if expectedSha256 == "" {
		return nil
	}

	actual, err := hashFile(path)
	if err != nil {
		return fmt.Errorf("could not checksum the download: %w", err)
	}
	if !strings.EqualFold(actual, expectedSha256) {
		return fmt.Errorf("the downloaded update is corrupt (expected checksum %s, got %s)", expectedSha256, actual)
	}
	return nil
}

// findClientExecutable locates the client inside an extracted release,
// tolerating the extra top-level folder some zip tools introduce.
//
// On macOS the thing being looked for is a directory - the .app bundle - so
// the walk cannot simply skip directories the way the Windows search does.
func findClientExecutable(dir string) string {
	wantBundle := runtime.GOOS == "darwin"
	wantName := strings.ToLower(ClientAppName())

	var exact, fallback string

	filepath.Walk(dir, func(path string, info os.FileInfo, err error) error {
		if err != nil {
			return nil
		}
		name := strings.ToLower(info.Name())

		if wantBundle {
			if !info.IsDir() || !strings.HasSuffix(name, ".app") {
				return nil
			}
			if name == wantName {
				exact = path
				return filepath.SkipAll
			}
			if fallback == "" && strings.Contains(name, "calebsmod") {
				fallback = path
			}
			// Never descend into a bundle: everything inside it is its
			// contents, not another candidate.
			return filepath.SkipDir
		}

		if info.IsDir() {
			return nil
		}
		if runtime.GOOS == "linux" && (!info.Mode().IsRegular() || info.Mode().Perm()&0111 == 0) {
			return nil
		}
		if name == wantName {
			exact = path
			return filepath.SkipAll
		}
		// A release should only ever contain the one binary, but a stray
		// `wails dev` build has shipped in a zip before. It sorts ahead of the
		// real exe, and it exits immediately without a dev server, so taking
		// the first fuzzy match installed a client that would not start.
		if runtime.GOOS == "windows" && fallback == "" && strings.HasSuffix(name, ".exe") &&
			strings.Contains(name, "calebsmod") && !strings.Contains(name, "-dev") {
			fallback = path
		}
		return nil
	})

	if exact != "" {
		return exact
	}
	return fallback
}

// CleanupStaleUpdateFiles removes what a previous update left behind. It runs
// at startup and ignores every failure: right after a self-update the old
// binary is still held open by the process that launched this one, so the
// delete is expected to fail once and to succeed on the launch after.
func CleanupStaleUpdateFiles() {
	exePath, err := currentExePath()
	if err != nil {
		return
	}

	installDir := filepath.Dir(installTarget(exePath))
	os.RemoveAll(filepath.Join(installDir, updateStagingDir))

	entries, err := os.ReadDir(installDir)
	if err != nil {
		return
	}
	for _, entry := range entries {
		// No IsDir() guard: on macOS the displaced install is a whole .app
		// bundle, so skipping directories here would leak one per update.
		if strings.HasSuffix(entry.Name(), oldExeSuffix) {
			os.RemoveAll(filepath.Join(installDir, entry.Name()))
		}
	}
}

// RelaunchClient starts the freshly installed client. The child is not tied to
// this process, so it keeps running once the old window closes.
func RelaunchClient(exePath string) error {
	return LaunchApp(exePath)
}
