#!/usr/bin/env bash
set -euo pipefail

fail() { printf 'Error: %s\n' "$*" >&2; exit 1; }

launch=true
case "${1:-}" in
    '') ;;
    --no-launch) launch=false ;;
    *) fail 'Usage: bash install-calebsmod-linux.sh [--no-launch]' ;;
esac
[[ $# -le 1 ]] || fail 'Expected at most one option.'
[[ $(uname -s) == Linux ]] || fail 'This installer is for Linux.'
case "$(uname -m)" in
    x86_64) arch=amd64 ;;
    aarch64|arm64) arch=arm64 ;;
    *) fail 'CalebsMod is available for 64-bit x86 and ARM Linux.' ;;
esac

for dependency in curl python3 unzip sha256sum ldd flock; do
    command -v "$dependency" >/dev/null || fail "Please install $dependency and run the installer again."
done

data_dir="$HOME/.local/share/CalebsMod"
applications_dir="$HOME/.local/share/applications"
if [[ "${XDG_DATA_HOME:-}" == /* ]]; then
    applications_dir="$XDG_DATA_HOME/applications"
fi
client="$data_dir/CalebsModClient"
version_file="$data_dir/CurrentCalebModClientVersion.txt"
icon="$data_dir/calebsmod.png"
desktop_id=com.calebwash.calebsmod.client
mkdir -p "$data_dir" "$applications_dir"

exec 9>"$data_dir/.install.lock"
flock 9
staging=$(mktemp -d "$data_dir/.install.XXXXXXXX")
desktop_temp=''
cleanup() {
    rm -rf -- "$staging"
    if [[ -n "$desktop_temp" ]]; then rm -f -- "$desktop_temp"; fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

echo 'Checking for the latest CalebsMod release...'
curl --proto '=https' --proto-redir '=https' --fail --silent --show-error --location --max-time 30 \
    "https://mc.calebwash.com/api/server/latest-client-release?platform=linux-$arch" \
    -o "$staging/release.json" || fail 'Could not find the current Linux release.'
metadata=$(python3 - "$staging/release.json" <<'PY'
import json
import re
import sys
from urllib.parse import urlsplit

with open(sys.argv[1], encoding='utf-8') as source:
    release = json.load(source)

version = release.get('version', '')
digest = release.get('sha256', '')
url = release.get('downloadUrl', '')
if (not re.fullmatch(r'[0-9]+\.[0-9]{2}', version) or version == '0.00'
        or not re.fullmatch(r'[a-fA-F0-9]{64}', digest)
        or urlsplit(url).scheme != 'https' or not urlsplit(url).hostname
        or any(char.isspace() for char in url)):
    sys.exit('The server did not provide a valid, checksummed Linux release.')

print(version, digest, url)
PY
)
read -r version digest url <<< "$metadata"

if [[ ! -x "$client" || ! -s "$icon" || ! -f "$version_file" || $(<"$version_file") != "$version" ]]; then
    echo "Downloading CalebsMod $version..."
    curl --proto '=https' --proto-redir '=https' --fail --show-error --location --max-time 600 --progress-bar \
        "$url" -o "$staging/client.zip"
    printf '%s  %s\n' "$digest" "$staging/client.zip" | sha256sum --check --status \
        || fail 'The download failed its SHA-256 check.'

    unzip -p "$staging/client.zip" CalebsModClient > "$staging/CalebsModClient"
    unzip -p "$staging/client.zip" calebsmod.png > "$staging/calebsmod.png"
    chmod 755 "$staging/CalebsModClient"
    if ! libraries=$(ldd "$staging/CalebsModClient" 2>&1) || [[ "$libraries" == *'not found'* ]]; then
        printf '%s\n' "$libraries" >&2
        fail 'CalebsMod needs compatible GTK 3 and WebKitGTK 4.1 libraries. On Ubuntu or Debian, install libgtk-3-0 and libwebkit2gtk-4.1-0.'
    fi

    printf '%s\n' "$version" > "$staging/version"
    mv -fT -- "$staging/calebsmod.png" "$icon"
    mv -fT -- "$staging/CalebsModClient" "$client"
    mv -fT -- "$staging/version" "$version_file"
fi

desktop_temp=$(mktemp "$applications_dir/.$desktop_id.XXXXXXXX")
python3 - "$client" "$icon" "$desktop_id" > "$desktop_temp" <<'PY'
import sys


def desktop_string(value):
    return value.replace('\\', '\\\\').replace('\n', '\\n').replace('\t', '\\t').replace('\r', '\\r')


client, icon, desktop_id = sys.argv[1:]
command = ''.join(('\\' + char) if char in '\\"$`' else char for char in client)
command = '"' + desktop_string(command).replace('%', '%%') + '"'
print(f'''[Desktop Entry]
Type=Application
Name=CalebsMod
Exec={command}
Icon={desktop_string(icon)}
Terminal=false
Categories=Game;
StartupWMClass={desktop_id}''')
PY
chmod 644 "$desktop_temp"
mv -fT -- "$desktop_temp" "$applications_dir/$desktop_id.desktop"

echo "CalebsMod $version is installed. Open CalebsMod from your applications menu."
if "$launch" && [[ -n "${DISPLAY:-}${WAYLAND_DISPLAY:-}" ]]; then
    (exec 9>&-; nohup "$client" > "$data_dir/client.log" 2>&1 </dev/null) &
fi
