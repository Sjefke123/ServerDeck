# Installeren en bouwen

## Op je telefoon
1. Download de nieuwste `output/ServerDeck-<versie>-release.apk` (zie `output/update.json` voor de actuele versie).
2. Open het bestand en sta "installeren uit onbekende bronnen" toe.
3. Volgende versies: Meer → Instellingen → **App-update** (leest `output/update.json` uit deze repo, controleert SHA-256).

## Server koppelen
Je hebt alleen nodig: het (Tailscale-)adres van je Debian-server, SSH-poort, gebruikersnaam en wachtwoord (of SSH-sleutel).
ServerDeck logt in via SSH en scant zelf containers, services, schijven en websites; er wordt **niets op de server geïnstalleerd**.
Vertrouw bij de eerste verbinding de getoonde hostkey (vergelijk met `ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub`).

Staat **Tailscale SSH** aan op de server (`tailscale up --ssh`), dan werkt wachtwoord-login niet: zet uit met `sudo tailscale set --ssh=false` of gebruik een SSH-sleutel.

## Zelf bouwen
Vereist JDK 17+, Android SDK (platform 35, build-tools 34).
```
cd android
./gradlew :app:testDebugUnitTest :app:assembleDebug     # tests + debug-APK
```
Release ondertekenen: maak een keystore, zet `android/keystore.properties` (nooit committen):
```
storeFile=../keys/haven.jks
storePassword=…
keyAlias=…
keyPassword=…
```
Daarna `scripts/release.sh "korte release-notes"`. Updates moeten met **dezelfde sleutel** zijn ondertekend als de geïnstalleerde app.

## SSH-integratietest (optioneel)
`SSHTEST_PORT=2222 SSHTEST_USER=… SSHTEST_PASS=… ./gradlew :app:testDebugUnitTest` draait ook de tests tegen een echte sshd.
