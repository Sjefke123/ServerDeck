# ServerDeck

Eén Android-app voor je eigen Debian-server: inloggen met je (Tailscale-)adres + SSH-login en ServerDeck scant zelf wat er draait.
**Niets installeren op de server.**

- **Home** met live status (CPU, RAM, opslag, netwerk, uptime, Docker), widgets per app/container, snelknoppen
- **Apps** automatisch ontdekt (containers + websites), in de ingebouwde browser met tabs, sessies, autofill (Proton Pass e.d.)
- **Server**: monitoring, historie (up/down + afspelen), opslag, versies & updates, services, Docker, herstarten
- **Bestanden** (SFTP) met fotogalerij, **SSH-terminal**, back-ups, meldingen, auditlog
- **Updaten**: server (`apt`), containers, en de app zelf (knop in Instellingen)
- 9 thema's, biometrische vergrendeling, geheimen in de Android Keystore


**Computer:** [Windows, macOS en Linux](docs/DESKTOP.md) · **Google-login:** [instellen](docs/GOOGLE.md)

## Aan de slag
Download de nieuwste APK uit [`output/`](https://github.com/Sjefke123/ServerDeck/tree/main/output) (`ServerDeck-<versie>-release.apk`) → zie **[docs/INSTALLATIE.md](docs/INSTALLATIE.md)**.

## Documentatie
- [Installeren en bouwen](docs/INSTALLATIE.md) · [Architectuur](docs/ARCHITECTUUR.md) · [Testrapport](docs/TESTRAPPORT.md) · [Versies](output/VERSIES.md)

## Status & eerlijkheid
Getest: 42 JVM-tests (parsers, alerts, catalogus, back-upcodec, SSH tegen een echte lokale sshd). Niet automatisch getest: de Android-UI op een echt toestel.
Bugs? Meer → Diagnostiek → Exporteren.
