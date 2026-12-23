# Installeren en bouwen

## Op je telefoon
1. Download de APK: <https://github.com/Sjefke123/ServerDeck/releases/latest/download/ServerDeck-android.apk>
2. Open het bestand en sta *installeren uit onbekende bronnen* toe.
3. Een nieuwe versie meldt zich vanzelf. Zelf kijken kan bij **More → Settings → App update**.

## Op je computer
Zie [Computer-app](DESKTOP.md).

## Server koppelen
Je hebt nodig: het adres van je server (bijvoorbeeld het Tailscale-adres), de SSH-poort, je gebruikersnaam en je wachtwoord of SSH-sleutel. Op de server wordt **niets geïnstalleerd**.

De eerste keer toont ServerDeck de sleutel van de server, met de opdracht waarmee je die op de server zelf kunt nakijken.

- **Al gekoppeld op de computer?** Kies daar bij de server *Show QR code for phone* en scan die met je telefoon.
- **Tailscale SSH aan?** Dan werkt inloggen met een wachtwoord niet. Zet het uit met `sudo tailscale set --ssh=false`, of gebruik een SSH-sleutel.
- **Docker, services en updates** hebben beheerdersrechten nodig. Je gebruiker moet `sudo` mogen gebruiken; voor Docker volstaat ook de groep `docker`.

## Zelf bouwen
Nodig: JDK 21. Voor Android ook de Android SDK (platform 35, build-tools 34).
```
cd android && ./gradlew :app:testDebugUnitTest :app:assembleDebug
cd desktop && ./gradlew test run
```

Een uitgave ondertekenen: maak een keystore en zet `android/keystore.properties` neer (nooit committen):
```
storeFile=../keys/serverhub-release.jks
storePassword=…
keyAlias=…
keyPassword=…
```
Daarna `scripts/release.sh "korte tekst over wat er nieuw is"`. Een update moet met **dezelfde sleutel** ondertekend zijn als de app die al op je telefoon staat.

## Testen tegen een echte server
Computer-app: zet `SD_TEST_PORT` en `SD_TEST_PASS`. Android: zet `SSHTEST_PORT`, `SSHTEST_USER` en `SSHTEST_PASS`. Draai daarna dezelfde testopdrachten; zonder deze instellingen tellen de servertests als overgeslagen. Gebruik een testserver (`e2e/server-setup.sh`), niet je eigen: er worden diensten gestopt en bestanden gemaakt.
