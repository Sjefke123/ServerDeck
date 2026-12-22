# ServerDeck

Eén app voor je eigen Debian-server, op Android, Windows, Mac en Linux: inloggen met je (Tailscale-)adres + SSH-login en ServerDeck scant zelf wat er draait.
**Niets installeren op de server.**

## Downloaden

### 📱 Android
**[Download ServerDeck voor Android (APK)](https://github.com/Sjefke123/ServerDeck/releases/latest/download/ServerDeck-android.apk)** · [hulp bij installeren](docs/INSTALLATIE.md)

### 💻 Computer
**Windows** (open PowerShell):
```powershell
irm https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/install.ps1 | iex
```

**Mac en Linux** (open Terminal):
```bash
curl -fsSL https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/install.sh | bash
```

Hetzelfde commando werkt ook om bij te werken. Liever zelf downloaden? Alles staat op de [Releases-pagina](https://github.com/Sjefke123/ServerDeck/releases/latest).

## Wat kan het

- **Home** met live status (CPU, RAM, opslag, netwerk, uptime, Docker), widgets per app/container, snelknoppen
- **Apps** automatisch ontdekt (containers + websites), in de ingebouwde browser met tabs, sessies, autofill (Proton Pass e.d.)
- **Server**: monitoring, historie (up/down + afspelen), opslag, versies & updates, services, Docker, herstarten
- **System**: processen, poorten, verbindingen, firewall (alleen lezen); **Logs** en **herstelpunten** (computer-app)
- **Bestanden** (SFTP) met fotogalerij, **SSH-terminal**, back-ups, meldingen, auditlog
- **Updaten**: server (`apt`), containers, en de app zelf (knop in Instellingen)
- 9 thema's, biometrische vergrendeling, geheimen in de Android Keystore

## Documentatie
- [Installeren en bouwen](docs/INSTALLATIE.md) · [Computer-app](docs/DESKTOP.md) · [Google-login instellen](docs/GOOGLE.md) · [Architectuur](docs/ARCHITECTUUR.md) · [Testrapport](docs/TESTRAPPORT.md) · [Versies](output/VERSIES.md)

## Status & eerlijkheid
Getest: 78 Android-tests en 33 tests van de computer-app (parsers, alerts, catalogus, back-ups, updater, SSH tegen een echte lokale sshd). Niet automatisch getest: de Android-UI op een echt toestel.
Bugs? Meer → Diagnostiek → Exporteren.
