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

Telefoon en computer kunnen hetzelfde:

- **Overzicht** met live processor, geheugen, opslag, netwerk en waarschuwingen
- **Apps:** vindt zelf je containers en websites, met logo en online/offline; ook apps die alleen op de server zelf luisteren gaan open, via SSH
- **Docker:** starten, stoppen, logs, console, images, volumes, netwerken en nieuwe versies
- **Diensten, processen, poorten en firewall** (de firewall alleen bekijken)
- **Bestanden**, **terminal** (ook voor `htop`, `vim` en Claude Code) en **logs** die live meelopen
- **Back-ups** van je server: volgens schema, controleren en terugzetten
- **Updaten:** de server, je containers en ServerDeck zelf
- **Meldingen** als een schijf volloopt, een dienst of container stopt of een back-up mislukt
- 9 thema's; op de telefoon ook widgets, een ingebouwde browser met tabbladen en een slot met vingerafdruk
- Wachtwoorden staan altijd versleuteld, en ServerDeck vraagt het eerst als je iets stopt, verwijdert of overschrijft

## Documentatie
- [Installeren en bouwen](docs/INSTALLATIE.md) · [Computer-app](docs/DESKTOP.md) · [Google-login instellen](docs/GOOGLE.md) · [Architectuur](docs/ARCHITECTUUR.md) · [Testrapport](docs/TESTRAPPORT.md) · [Versies](output/VERSIES.md)

## Wat is getest

Elke versie wordt pas uitgebracht als de tests slagen, ook op een nagebootste telefoon en op schone Linux-, Windows- en Mac-systemen. Wat precies wel en niet getest is, staat in het [testrapport](docs/TESTRAPPORT.md).

Werkt er iets niet? Telefoon: *More → Help and diagnostics*. Computer: *Settings*. Daar kun je een verslag zonder wachtwoorden kopiëren.
