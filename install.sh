#!/usr/bin/env bash
# ServerDeck installeren of bijwerken op Mac en Linux:
#   curl -fsSL https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/install.sh | bash
set -Eeuo pipefail
# nooit stil stoppen
trap 'echo "ServerDeck: installation stopped at line $LINENO (code $?). Please report this message." >&2' ERR

main() {
  local base="${SERVERDECK_BASE:-https://github.com/Sjefke123/ServerDeck/releases/latest/download}" tmp
  tmp=$(mktemp -d); chmod 755 "$tmp"; trap "rm -rf '$tmp'" EXIT
  get() { echo "Downloading $1 ..."; curl -fL --progress-bar --retry 3 -o "$tmp/$1" "$base/$1" || { echo "Download failed. A new version may still be building: try again in 15 minutes, or see https://github.com/Sjefke123/ServerDeck/releases" >&2; exit 1; }; }

  case "$(uname -s)" in
    Darwin)
      local arch=arm64; [ "$(uname -m)" = x86_64 ] && arch=intel
      # Terminal onder Rosetta meldt x86_64 op een Apple-chip
      [ "$(sysctl -n sysctl.proc_translated 2>/dev/null || echo 0)" = 1 ] && arch=arm64
      if [ "$arch" = arm64 ] && ! curl -fsL -r 0-0 -o /dev/null "$base/ServerDeck-macos-arm64.dmg"; then
        echo "The Apple chip version is not available yet; installing the Intel version (macOS may ask to install Rosetta)."; arch=intel
      fi
      get "ServerDeck-macos-$arch.dmg"
      mkdir "$tmp/mnt"; hdiutil attach -quiet -nobrowse -readonly -mountpoint "$tmp/mnt" "$tmp/ServerDeck-macos-$arch.dmg"
      # eerst kopiëren, dan pas de oude versie vervangen
      cp -R "$tmp/mnt/ServerDeck.app" "$tmp/ServerDeck.app"; hdiutil detach -quiet "$tmp/mnt"
      rm -rf /Applications/ServerDeck.app; mv "$tmp/ServerDeck.app" /Applications/
      echo "Done. Open ServerDeck from Applications." ;;
    Linux)
      local cpu; case "$(uname -m)" in
        x86_64|amd64) cpu=x64 ;;
        aarch64|arm64) cpu=arm64 ;;
        *) echo "Sorry, ServerDeck for Linux needs a 64-bit Intel/AMD or ARM computer (this is $(uname -m))." >&2; exit 1 ;;
      esac
      if command -v apt-get >/dev/null; then
        local sudo=""; [ "$(id -u)" = 0 ] || sudo=sudo
        get ServerDeck-linux-$cpu.deb
        $sudo apt-get update -q || true
        # ontbreekt op systemen zonder bureaublad; het pakket kan dan zijn menu-item niet plaatsen en breekt af
        $sudo mkdir -p /usr/share/desktop-directories /usr/share/applications
        $sudo env DEBIAN_FRONTEND=noninteractive apt-get install -y --reinstall --allow-downgrades "$tmp/ServerDeck-linux-$cpu.deb" </dev/null
        echo "Done. Open ServerDeck from your app menu."
      else
        # Fedora, Nobara, Arch, openSUSE ...: compleet pakket met eigen Java, in je eigen map (geen sudo nodig)
        local dir="$HOME/.local/share/serverdeck" bin="$HOME/.local/bin" apps="$HOME/.local/share/applications"
        get ServerDeck-linux-$cpu.tar.gz
        mkdir -p "$dir" "$bin" "$apps"
        # eerst uitpakken, dan pas de oude versie vervangen
        rm -rf "$dir/new"; mkdir "$dir/new"; tar -xzf "$tmp/ServerDeck-linux-$cpu.tar.gz" -C "$dir/new"
        rm -rf "$dir/ServerDeck"; mv "$dir/new/ServerDeck" "$dir/ServerDeck"; rmdir "$dir/new"
        ln -sf "$dir/ServerDeck/bin/ServerDeck" "$bin/serverdeck"
        printf '[Desktop Entry]\nType=Application\nName=ServerDeck\nComment=Manage your server over SSH\nExec="%s"\nIcon=%s\nCategories=Utility;\nTerminal=false\nStartupWMClass=nl-serverhub-desktop-MainKt\n' "$dir/ServerDeck/bin/ServerDeck" "$dir/ServerDeck/lib/ServerDeck.png" > "$apps/serverdeck.desktop"
        update-desktop-database "$apps" 2>/dev/null || true
        echo "Done. Open ServerDeck from your app menu, or run: ~/.local/bin/serverdeck"
      fi ;;
    *) echo "On Windows, open PowerShell and run: irm https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/install.ps1 | iex" >&2; exit 1 ;;
  esac
}
main
