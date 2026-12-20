# Testrapport SERVER HUB 1.0.0

## Geslaagd (daadwerkelijk uitgevoerd)
- **34 JVM-unittests, 0 gefaald** (`./gradlew :app:testDebugUnitTest`):
  - SSH-uitvoer-parsers (CPU/RAM/swap/schijf/netwerk/temp/uptime, Docker JSON, poorten, services, processen, apt), shell-quoting, pad-veiligheid (`..`-ontsnapping)
  - Alert-engine (alleen bij statusovergang, drempels, uitgeschakelde categorieën, Docker/back-up/AMP/Minecraft/app-health)
  - App-catalogus (zoeken/filteren/sorteren, merge zonder duplicaten, export/import, ontdekte apps)
  - Config-back-up (zonder geheimen, AES-GCM met wachtwoord, verkeerd wachtwoord/corrupt)
  - ANSI-terminal, profiel-URL-bouw, QR-koppelcode, URL-normalisatie (https standaard)
  - AMP/Immich/n8n-clients tegen een **gesimuleerde** server (MockWebServer): login-flow, headers, foutafhandeling
  - HubApi foutmapping
- Debug-APK en release-APK bouwen foutloos; release is R8-geminimaliseerd en ondertekend (`apksigner verify` OK), minSdk 26, targetSdk 34.

## Niet uitgevoerd (geen emulator/KVM, geen toegang tot jouw server) — dus NIET als geslaagd gemarkeerd
APK-installatie en eerste start, echte SSH-login, Docker/services/bestanden op een echte Debian, AMP/Immich/n8n tegen echte installaties,
browser (tabs/uploads/downloads), app-switcher, notificaties op het toestel, biometrie, QR-scan, back-knop, schermformaten, UI-tests.
Verwacht dat er bij de eerste echte run bugs zijn; stuur de diagnostiek-export (Meer → Diagnostiek) als iets niet werkt.

## Configuratie vereist
- AMP-URL/gebruiker/wachtwoord, Immich-URL + API-sleutel (admin voor statistieken), n8n-URL + API-sleutel: invullen in het serverprofiel.
- sudo-rechten voor de SSH-gebruiker voor service-/power-acties; Docker-toegang via groep `docker` of sudo.
- Back-upmap/-opdracht optioneel in het profiel.
