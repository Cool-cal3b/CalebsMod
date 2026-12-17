package go_services

import (
	"os"
	"path/filepath"

	"golang.org/x/sys/unix"
)

// Share the installer lock so Bash installs and in-app updates cannot overlap.
func lockClientUpdate(installDir string) (func(), error) {
	lock, err := os.OpenFile(filepath.Join(installDir, ".install.lock"), os.O_CREATE|os.O_WRONLY, 0644)
	if err != nil {
		return nil, err
	}
	if err := unix.Flock(int(lock.Fd()), unix.LOCK_EX|unix.LOCK_NB); err != nil {
		lock.Close()
		return nil, err
	}
	return func() { lock.Close() }, nil
}
