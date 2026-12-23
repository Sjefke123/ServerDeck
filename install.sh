#!/usr/bin/env bash
# ServerDeck installeren of bijwerken op Mac en Linux:
#   curl -fsSL https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/install.sh | bash
# Verwijderen (je servers en instellingen blijven bewaard):
#   curl -fsSL https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/install.sh | bash -s -- --uninstall
set -Eeuo pipefail
# nooit stil stoppen
trap '[ "$BASH_SUBSHELL" != 0 ] || echo "ServerDeck: installation stopped at line $LINENO (code $?). Please report this message." >&2' ERR

BASE="${SERVERDECK_BASE:-https://github.com/Sjefke123/ServerDeck/releases/latest/download}"
PAGE=https://github.com/Sjefke123/ServerDeck/releases
DIR="$HOME/.local/share/serverdeck"; LINK="$HOME/.local/bin/serverdeck"; ENTRY="$HOME/.local/share/applications/serverdeck.desktop"; MAC=/Applications/ServerDeck.app

stop() { echo "ServerDeck: $*" >&2; exit 1; }
has() { command -v "$1" >/dev/null 2>&1; }

sha() { if has sha256sum; then sha256sum "$1"; else shasum -a 256 "$1"; fi | cut -d' ' -f1; }
get() {
  echo "Downloading $1 ..."
  curl -fL --progress-bar --retry 3 --connect-timeout 20 -o "$TMP/$1" "$BASE/$1" || stop "download failed. Check your internet connection and try again, or see $PAGE"
  local want code
  if [ ! -f "$TMP/SHA256SUMS" ]; then
    code=$(curl -fsSL --retry 3 --connect-timeout 20 -w '%{http_code}' -o "$TMP/SHA256SUMS" "$BASE/SHA256SUMS" 2>/dev/null) || {
      [ "$code" = 404 ] && return 0   # alleen uitgaven tot en met 1.11.1 hebben dit bestand niet
      stop "download failed. Check your internet connection and try again, or see $PAGE"; }
  fi
  want=$(grep -F "  $1" "$TMP/SHA256SUMS" | head -n 1 | cut -d' ' -f1 || true)
  [ -n "$want" ] && [ "$want" = "$(sha "$TMP/$1")" ] || stop "the download is damaged, so nothing was installed. Please try again."
}

install_mac() {
  local arch=arm64; [ "$(uname -m)" = x86_64 ] && arch=intel
  # Terminal onder Rosetta meldt x86_64 op een Apple-chip
  [ "$(sysctl -n sysctl.proc_translated 2>/dev/null || echo 0)" = 1 ] && arch=arm64
  if [ "$arch" = arm64 ] && ! curl -fsL -r 0-0 -o /dev/null "$BASE/ServerDeck-macos-arm64.dmg"; then arch=arm64-intel; fi
  if [ "$arch" = arm64 ]; then unpack_mac arm64 || arch=arm64-intel; fi
  if [ "$arch" = arm64-intel ]; then
    echo "Installing the Intel version, which also runs on Apple chips (macOS may ask to install Rosetta)."
    unpack_mac intel || echo "macOS asks to install Rosetta the first time you open ServerDeck."
  elif [ "$arch" = intel ]; then unpack_mac intel || stop "this version does not start on your Mac, so nothing was changed. Please report this at $PAGE"; fi
  rm -rf "$MAC"; mv "$TMP/ServerDeck.app" "$MAC"
  echo "Done. Open ServerDeck from Applications."
}
# Haalt de app uit het schijfbestand; mislukt als hij op deze Mac niet start
unpack_mac() {
  get "ServerDeck-macos-$1.dmg"; mkdir -p "$TMP/mnt"
  hdiutil attach -quiet -nobrowse -readonly -mountpoint "$TMP/mnt" "$TMP/ServerDeck-macos-$1.dmg"
  rm -rf "$TMP/ServerDeck.app"; cp -R "$TMP/mnt/ServerDeck.app" "$TMP/ServerDeck.app"; hdiutil detach -quiet "$TMP/mnt"
  "$TMP/ServerDeck.app/Contents/MacOS/ServerDeck" --version >/dev/null 2>&1
}

install_linux() {
  local cpu os; case "$(uname -m)" in
    x86_64|amd64) cpu=x64 ;;
    aarch64|arm64) cpu=arm64 ;;
    *) stop "sorry, the Linux version needs a 64-bit Intel/AMD or ARM computer (this is $(uname -m))." ;;
  esac
  case "$(ldd --version 2>&1 || true)" in *musl*) stop "sorry, this Linux uses musl instead of glibc (such as Alpine). ServerDeck cannot run on it." ;; esac
  os=" $(. /etc/os-release 2>/dev/null || true; echo "${ID:-} ${ID_LIKE:-}") "
  # Alleen echte Debian-systemen krijgen het .deb-pakket: op Fedora of Nobara kan er ook een apt staan
  case "$os" in *" debian "*|*" ubuntu "*) if has apt-get && has dpkg; then
    if [ "$(id -u)" = 0 ]; then install_deb "$cpu" ""; return; fi
    if has sudo && sudo true; then install_deb "$cpu" sudo; return; fi
    echo "No administrator rights: installing ServerDeck in your own folder instead."
  fi ;; esac
  install_home "$cpu"
}
install_deb() {
  local sudo="$2"; get "ServerDeck-linux-$1.deb"
  $sudo apt-get update -q || true
  # ontbreekt op systemen zonder bureaublad; het pakket kan dan zijn menu-item niet plaatsen en breekt af
  $sudo mkdir -p /usr/share/desktop-directories /usr/share/applications
  $sudo env DEBIAN_FRONTEND=noninteractive apt-get install -y --reinstall --allow-downgrades "$TMP/ServerDeck-linux-$1.deb" </dev/null ||
    stop "the package could not be installed; the reason is in the lines above."
  finish_linux /opt/serverdeck "Done. Open ServerDeck from your app menu."
}
# Fedora, Nobara, Arch, openSUSE ...: compleet pakket met eigen Java, in je eigen map (geen sudo nodig)
install_home() {
  local new="$DIR/new" free; has tar && has gzip || stop "this needs the programs tar and gzip. Install them first, for example: sudo dnf install tar gzip"
  mkdir -p "$DIR" "$(dirname "$LINK")" "$(dirname "$ENTRY")"
  free=$(df -Pk "$DIR" | tail -n 1 | tr -s ' ' | cut -d' ' -f4); [ "${free:-0}" -gt 700000 ] || stop "not enough free space in $DIR. ServerDeck needs about 700 MB while installing."
  get "ServerDeck-linux-$1.tar.gz"
  # eerst uitpakken en proberen, dan pas de oude versie vervangen
  rm -rf "$new"; mkdir "$new"; tar -xzf "$TMP/ServerDeck-linux-$1.tar.gz" -C "$new"
  if ! "$new/ServerDeck/bin/ServerDeck" --version >"$TMP/try" 2>&1; then
    cat "$TMP/try" >&2; rm -rf "$new"; stop "this version does not start on your system (the reason is above), so nothing was changed. Please report this at $PAGE"
  fi
  rm -rf "$DIR/ServerDeck"; mv "$new/ServerDeck" "$DIR/ServerDeck"; rmdir "$new"
  ln -sf "$DIR/ServerDeck/bin/ServerDeck" "$LINK"
  printf '[Desktop Entry]\nType=Application\nName=ServerDeck\nComment=Manage your server over SSH\nExec="%s"\nIcon=%s\nCategories=Utility;\nKeywords=server;ssh;docker;terminal;\nTerminal=false\nStartupWMClass=nl-serverhub-desktop-MainKt\n' "$DIR/ServerDeck/bin/ServerDeck" "$DIR/ServerDeck/lib/ServerDeck.png" > "$ENTRY"
  update-desktop-database "$(dirname "$ENTRY")" 2>/dev/null || true
  finish_linux "$DIR/ServerDeck" "Done. Open ServerDeck from your app menu, or run: ~/.local/bin/serverdeck"
}
# Zegt precies wat er ontbreekt als het venster niet open kan
finish_linux() {
  local name list="" r="$1/lib/runtime/lib"
  if has ldd; then for name in $(ldd "$r/libawt_xawt.so" "$r/libfontmanager.so" "$1"/lib/app/libskiko*.so 2>/dev/null | grep 'not found' | sed 's/ *=>.*//; s/^[[:space:]]*//' | sort -u || true); do
    [ -e "$r/$name" ] || [ -e "$r/server/$name" ] || list="$list $name"
  done; fi
  echo "$2"
  if [ -n "$list" ]; then
    echo; echo "ServerDeck is installed, but cannot open its window yet. Your system is missing:$list"
    if has apt-get && [ "$1" = /opt/serverdeck ]; then echo "Fix it with: sudo apt-get install -y libgl1 libxtst6 libxi6 libxrender1 libfontconfig1"
    elif has dnf || has zypper; then echo "Fix it with: sudo $(has dnf && echo dnf || echo zypper) install$(for name in $list; do printf " '%s()(64bit)'" "$name"; done)"
    elif has pacman; then echo "Fix it with: sudo pacman -S --needed libx11 libxext libxi libxrender libxtst libglvnd fontconfig freetype2 harfbuzz"
    else echo "Install the packages of your system that contain these files."; fi
  fi
  if pgrep -f "$1/bin/ServerDeck|$LINK" >/dev/null 2>&1; then echo "ServerDeck is still open: close it completely and open it again to use the new version."; fi
}

uninstall() {
  local found=""
  if [ "$(uname -s)" = Darwin ]; then [ ! -d "$MAC" ] || { rm -rf "$MAC"; found=1; }
  else
    if has dpkg && dpkg -s serverdeck >/dev/null 2>&1; then if [ "$(id -u)" = 0 ]; then apt-get remove -y serverdeck </dev/null; else sudo apt-get remove -y serverdeck </dev/null; fi; found=1; fi
    if [ -d "$DIR" ]; then rm -rf "$DIR" "$LINK" "$ENTRY"; update-desktop-database "$(dirname "$ENTRY")" 2>/dev/null || true; found=1; fi
  fi
  [ -n "$found" ] || stop "nothing to remove: ServerDeck is not installed here."
  echo "ServerDeck is removed. Your servers and settings are still in $HOME/.serverdeck; delete that folder too if you do not need them anymore."
}

main() {
  case "${1:-}" in --uninstall) uninstall; return ;; "") ;; *) stop "unknown option: $1 (only --uninstall is possible)" ;; esac
  has curl || stop "this needs the program curl. Install it first."
  TMP=$(mktemp -d); chmod 755 "$TMP"; trap 'rm -rf "$TMP"' EXIT
  case "$(uname -s)" in
    Darwin) install_mac ;;
    Linux) install_linux ;;
    *) stop "on Windows, open PowerShell and run: irm https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/install.ps1 | iex" ;;
  esac
}
main "$@"
