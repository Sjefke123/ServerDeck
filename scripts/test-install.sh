#!/usr/bin/env bash
# Proeft install.sh in een schone wegwerp-Linux, precies zoals een gebruiker het doet: installeren, starten, nog een keer installeren,
# een kapotte download, een versie die niet start, bijwerken vanaf de vorige uitgave en verwijderen. Er staat geen Java en geen Docker op.
# Start als root in een container:  test-install.sh <map met installatiebestanden> <map voor schermfoto's>
#   VORIGE=<adres van de vorige uitgave>  NOBARA=1 (Fedora doet alsof het Nobara is, met ook een apt erop)
set -uo pipefail
DIST=$1; SHOTS=$2; HERE=$(cd "$(dirname "$0")/.." && pwd); . /etc/os-release; BAD=0
ok() { echo "[OK]   $*"; }; bad() { echo "[FOUT] $*"; BAD=$((BAD + 1)); }
check() { local n="$1"; shift; if "$@"; then ok "$n"; else bad "$n"; fi; }
cp "$HERE/install.sh" /install.sh; chmod 755 /install.sh; [ "$(uname -m)" = aarch64 ] && CPU=arm64 || CPU=x64
command -v java && bad "er staat al Java op, dan bewijst dit niets"

# ---------- alleen wat elk systeem met een bureaublad al heeft ----------
quiet() { "$@" >/tmp/pkg.log 2>&1 || { tail -20 /tmp/pkg.log; echo "Kon de proefomgeving niet klaarzetten."; exit 1; }; }
export DEBIAN_FRONTEND=noninteractive
case " $ID ${ID_LIKE:-} " in
  *" debian "*|*" ubuntu "*) KIND=deb; quiet apt-get update; quiet apt-get install -y curl sudo procps xvfb x11-utils fonts-dejavu-core ;;
  *" fedora "*|*" rhel "*) KIND=home; [ "$ID" = fedora ] || { quiet dnf install -y epel-release; }; quiet dnf install -y --allowerasing curl tar gzip procps-ng util-linux /usr/bin/Xvfb /usr/bin/xwininfo dejavu-sans-fonts ;;
  *" arch "*) KIND=home; quiet pacman -Sy --noconfirm curl tar gzip procps-ng xorg-server-xvfb xorg-xwininfo ttf-dejavu ;;
  *" suse "*|*" opensuse "*) KIND=home; quiet zypper -n install curl tar gzip procps util-linux xorg-x11-server-Xvfb xwininfo dejavu-fonts ;;
  *) echo "onbekend systeem $ID"; exit 1 ;;
esac
id jan >/dev/null 2>&1 || useradd -m jan
if [ -n "${NOBARA:-}" ]; then sed -i 's/^ID=.*/ID=nobara/; s/^ID_LIKE=.*//' /etc/os-release; echo 'ID_LIKE="rhel centos fedora"' >> /etc/os-release; printf '#!/bin/sh\necho "nep-apt: hier had niemand moeten komen"; exit 9\n' > /usr/bin/apt-get; cp /usr/bin/apt-get /usr/bin/dpkg; chmod 755 /usr/bin/apt-get /usr/bin/dpkg; fi
[ $KIND = deb ] && echo 'jan ALL=(ALL) NOPASSWD: ALL' > /etc/sudoers.d/jan
Xvfb :9 -screen 0 1280x860x24 -fbdir "$SHOTS" >/dev/null 2>&1 & sleep 2

jan() { su jan -c "cd; $1"; }                                          # als gewone gebruiker
inst() { jan "SERVERDECK_BASE=$1 bash /install.sh ${2:-}" 2>&1 | grep -vE '^ *#|^$|^(Get|Hit|Ign|Selecting|Preparing|Unpacking|Setting up|Processing|Reading|Building)'; return "${PIPESTATUS[0]}"; }
app() { if [ -x /opt/serverdeck/bin/ServerDeck ]; then echo /opt/serverdeck/bin/ServerDeck; else echo /home/jan/.local/bin/serverdeck; fi; }
version() { jan "$(app) --version" 2>&1 | tail -1; }
starts() { # opent echt een venster en blijft draaien
  jan "DISPLAY=:9 nohup $(app) >/tmp/app.log 2>&1 &"; local i
  for i in $(seq 40); do xwininfo -display :9 -root -tree 2>/dev/null | grep -q '"ServerDeck"' && break; sleep 1; done
  sleep 6; local w=0; xwininfo -display :9 -root -tree 2>/dev/null | grep -q '"ServerDeck"' && pgrep -u jan -f 'bin/[Ss]erver[Dd]eck' >/dev/null && w=1; cp "$SHOTS/Xvfb_screen0" "$SHOTS/$1.xwd"
  if [ "${2:-}" = laat-open ]; then return $((1 - w)); fi
  pkill -u jan -f 'bin/[Ss]erver[Dd]eck'; sleep 2; pkill -9 -u jan -f 'bin/[Ss]erver[Dd]eck'; [ $w = 1 ] || { echo "venster na ${i}s niet open:"; tail -25 /tmp/app.log; return 1; }
  if grep -E "Exception|Error" /tmp/app.log | grep -v "GL"; then return 1; fi
}

echo "===== $PRETTY_NAME ($(uname -m)) ====="
WANT=$(cat "$DIST/version.txt")
if [ -n "${VORIGE:-}" ]; then
  if inst "$VORIGE" >/tmp/out 2>&1; then OLD=$(version); echo "vorige uitgave: $OLD"; jan 'mkdir -p .serverdeck; echo bewaard > .serverdeck/proef.txt'
  else tail -5 /tmp/out; bad "vorige uitgave installeren"; fi
fi
inst "file://$DIST" | tee /tmp/out; R=${PIPESTATUS[0]}
[ "$R" = 0 ] && [ "$(version)" = "$WANT" ] && ok "installeren${OLD:+ over $OLD heen}: $(version)" || bad "installeren (code $R, versie $(version), verwacht $WANT)"
[ -z "${VORIGE:-}" ] || check "eigen gegevens zijn bewaard" test "$(cat /home/jan/.serverdeck/proef.txt)" = bewaard
FIX=$(sed -n 's/^Fix it with: sudo //p' /tmp/out)
if [ -n "$FIX" ]; then
  [ $KIND = deb ] && bad "het .deb-pakket haalt niet alles zelf op"
  echo "advies van de installatie uitvoeren: $FIX"; case "$FIX" in dnf*) FIX="dnf -y${FIX#dnf}" ;; zypper*) FIX="zypper -n${FIX#zypper}" ;; pacman*) FIX="${FIX/--needed/--needed --noconfirm}" ;; esac
  if eval "$FIX" >/tmp/pkg.log 2>&1; then ok "het advies klopt"; else tail -8 /tmp/pkg.log; bad "het advies werkt niet"; fi
fi
check "starten, venster open" starts "$ID-${VERSION_ID:-nieuw}-$CPU"
starts "$ID-tweede-keer" laat-open; rm -f "$SHOTS/$ID-tweede-keer.xwd"
fast() { # het bestand voor sneller opstarten verschijnt vanzelf, en Java start er echt mee (-Xshare:on weigert als het niet past)
  local d=$LIB; for _ in $(seq 90); do ls "$d"/faststart-*.jsa >/dev/null 2>&1 && break; sleep 2; done
  ls "$d" | grep faststart; [ "$(jan "_JAVA_OPTIONS=-Xshare:on $(app) --version" 2>&1 | tail -1)" = "$WANT" ] && ls "$d"/faststart-*.jsa >/dev/null; }
# precies hoe de updater van 1.11.1 de nieuwe versie start: met resten van het oude proces
LIB=$(jan "readlink -f \"\$(dirname \"\$(readlink -f $(app))\")/../lib/app\"")
check "start ook met resten van het vorige proces" test "$(jan "_JPACKAGE_LAUNCHER=0 LD_LIBRARY_PATH=:$LIB $(app) --version" 2>&1 | tail -1)" = "$WANT"
check "sneller opstarten klaargezet en bruikbaar" fast
inst "file://$DIST" > /tmp/out; R=$?; [ $R = 0 ] && ! grep -q missing /tmp/out && grep -q "still open" /tmp/out && [ "$(version)" = "$WANT" ] && ok "nog een keer installeren terwijl hij openstaat" || { cat /tmp/out; bad "nog een keer installeren (code $R)"; }
pkill -9 -u jan -f 'bin/[Ss]erver[Dd]eck'; sleep 1; check "daarna weer starten" starts "$ID-${VERSION_ID:-nieuw}-$CPU-opnieuw"

F=$([ $KIND = deb ] && echo ServerDeck-linux-$CPU.deb || echo ServerDeck-linux-$CPU.tar.gz)
mkdir -p /tmp/kapot; head -c 3000000 "$DIST/$F" > "/tmp/kapot/$F"; cp "$DIST/SHA256SUMS" /tmp/kapot/
inst file:///tmp/kapot > /tmp/out; R=$?; [ $R != 0 ] && grep -q "download is damaged" /tmp/out && [ "$(version)" = "$WANT" ] && ok "kapotte download geweigerd, oude versie werkt nog" || { cat /tmp/out; bad "kapotte download (code $R)"; }
if [ $KIND = home ]; then
  mkdir -p /tmp/stuk/ServerDeck/bin; printf '#!/bin/sh\necho "kan niet starten"; exit 3\n' > /tmp/stuk/ServerDeck/bin/ServerDeck; chmod 755 /tmp/stuk/ServerDeck/bin/ServerDeck; tar -czf "/tmp/stuk/$F" -C /tmp/stuk ServerDeck; (cd /tmp/stuk && sha256sum "$F" > SHA256SUMS)
  inst file:///tmp/stuk > /tmp/out; R=$?; [ $R != 0 ] && grep -q "nothing was changed" /tmp/out && [ "$(version)" = "$WANT" ] && ok "versie die niet start geweigerd, oude versie werkt nog" || { cat /tmp/out; bad "versie die niet start (code $R)"; }
fi
jan 'mkdir -p .serverdeck; touch .serverdeck/blijft'; inst "" --uninstall > /tmp/out; R=$?; [ $R = 0 ] && [ ! -e "$(app)" ] && [ ! -e /opt/serverdeck ] && [ ! -e /home/jan/.local/share/serverdeck ] && [ -e /home/jan/.serverdeck/blijft ] && ok "verwijderen, instellingen blijven" || { cat /tmp/out; bad "verwijderen (code $R)"; }
if [ $KIND = deb ]; then   # geen beheerder? dan in de eigen map
  rm /etc/sudoers.d/jan; inst "file://$DIST" > /tmp/out; R=$?; [ $R = 0 ] && [ -x /home/jan/.local/bin/serverdeck ] && [ "$(version)" = "$WANT" ] && ok "installeren zonder beheerdersrechten" || { cat /tmp/out; bad "installeren zonder beheerdersrechten (code $R)"; }
  check "starten zonder beheerdersrechten" starts "$ID-$VERSION_ID-$CPU-eigen-map"
fi
rm -f "$SHOTS/Xvfb_screen0"; chmod -R a+rwX "$SHOTS"; echo "===== $BAD fout ====="; [ $BAD = 0 ]
