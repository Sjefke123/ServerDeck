# SERVER HUB (Android)

Eén Android-app voor je Debian-server: inloggen met **IP + gebruikersnaam + wachtwoord** (SSH). De app scant de server zelf
(systeem, Docker-containers, services, poorten/apps) — **er wordt niets op de server geïnstalleerd of gewijzigd**.

## Installeren
1. Zet `output/ServerHub-1.0.0-release.apk` op je telefoon en open hem (sta "installeren uit onbekende bronnen" toe).
2. Open SERVER HUB → wizard → vul IP, SSH-poort, gebruiker en wachtwoord in → **Inloggen en server scannen**.
3. Controleer bij de eerste keer de getoonde SSH-vingerafdruk (`ssh-keygen -lf /etc/ssh/ssh_host_ed25519_key.pub` op de server) en vertrouw.
4. Apps → **Ontdekken** voegt Docker-apps (gepubliceerde poorten) en luisterende poorten toe. AMP/Immich/n8n stel je in het serverprofiel in.

De release-APK is ondertekend met `keys/serverhub-release.jks` (lokaal, niet in git; wachtwoord in `android/keystore.properties`).
Bewaar die sleutel: updates moeten met dezelfde sleutel getekend zijn.

## Wat doet het (SSH-modus)
| Onderdeel | Hoe |
|---|---|
| Serverstatus (CPU/RAM/schijf/netwerk/uptime/temp/services) | `/proc`, `df`, `systemctl` via SSH, live elke 5–120 s |
| Docker | `docker ps/images/volume/logs/inspect/start/stop/restart` (sudo-terugval als je niet in de groep `docker` zit) |
| Services | `systemctl` lijst, logs (`journalctl`), start/stop/herstart via `sudo` |
| Herstarten/afsluiten | `sudo systemctl reboot/poweroff`, met getypte bevestiging |
| Updates | `apt list --upgradable` (leest alleen; installeert niets) |
| Bestanden | SFTP, beperkt tot je thuismap + mappen die jij toevoegt; pad-ontsnapping (`..`) geblokkeerd |
| Back-ups | bekijkt jouw back-upmap; start jóuw eigen opdracht alleen op knopdruk; verwijdert nooit iets |
| Browser/tabs/app-switcher | WebView met meerdere tabs, sessies/cookies bewaard, Custom Tab/extern per app |
| AMP, Immich, n8n | officiële API's van je bestaande installaties (AMP-login, Immich `x-api-key`, n8n `X-N8N-API-KEY`) |
| SSH-terminal | meerdere sessies, hostkey-controle (TOFU + blokkade bij wijziging), Ed25519-sleutels genereren/importeren |
| Meldingen | server on/offline, CPU/RAM/schijf-drempels, container gestopt, service failed, AMP/Immich/Minecraft, back-up, updates; WorkManager op de achtergrond (min. 15 min) |
| Beveiliging | geheimen in Android Keystore (AES-GCM), biometrische vergrendeling, geen SSL-bypass, WebView hardened, auditlog van acties |

## Beperkingen (eerlijk)
- De app is **niet getest op een echt toestel of echte server** (zie TESTRAPPORT.md). Er is hier geen emulator/KVM en geen toegang tot jouw server.
- Terminal: regelgebaseerd (kleuren, Ctrl-toetsen); geen volledig-scherm-programma's zoals vim/htop.
- Immich-camerarol-back-up op de achtergrond kan alleen de officiële Immich-app. SERVER HUB opent Immich-web (uploaden via bestandskiezer werkt).
- n8n's publieke API kan geen workflow "runnen"; wel (de)activeren en mislukte uitvoeringen opnieuw proberen.
- Server-back-up **herstellen** gebeurt bewust niet vanuit de app.
- De `Backend.API`-code (`HubApi`) is een overblijfsel van een eerder plan met een eigen serverservice; er is geen serverkant meer en de UI biedt het niet aan.
- Poort-discovery kent het protocol (http/https) niet; controleer ontdekte items voor je ze toevoegt.

## Bouwen
```
cd android && ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease
```
Vereist JDK 17+, Android SDK (platform 35, build-tools 34).
