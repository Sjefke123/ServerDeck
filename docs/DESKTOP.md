# ServerDeck voor Windows, macOS en Linux

## Installeren of bijwerken met één commando

**Windows** (open PowerShell):
```powershell
irm https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/install.ps1 | iex
```

**Mac en Linux** (open Terminal):
```bash
curl -fsSL https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/install.sh | bash
```

Op Debian, Ubuntu en verwante systemen wordt het `.deb`-pakket geïnstalleerd. Op Nobara, Fedora, Arch, openSUSE en andere komt ServerDeck in je eigen map (`~/.local/share/serverdeck`), zonder beheerdersrechten en zonder `apt`. Java hoef je niet te hebben: dat zit erin.

**Verwijderen** op Mac en Linux (je servers en instellingen blijven bewaard):
```bash
curl -fsSL https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/install.sh | bash -s -- --uninstall
```
Op Windows: *Instellingen → Apps → ServerDeck*.

## Zelf downloaden

Downloads: <https://github.com/Sjefke123/ServerDeck/releases>

| Systeem | Bestand |
|---|---|
| Windows 10/11 | `ServerDeck-windows-x64.msi` |
| Mac met Apple-chip (M1 en nieuwer) | `ServerDeck-macos-arm64.dmg` |
| Mac met Intel-chip | `ServerDeck-macos-intel.dmg` |
| Linux op ARM64 (bv. Raspberry Pi 5) | `ServerDeck-linux-arm64.deb` of `ServerDeck-linux-arm64.tar.gz` |
| Debian/Ubuntu | `ServerDeck-linux-x64.deb` (`sudo apt install ./ServerDeck-linux-x64.deb`) |
| Fedora, Nobara, Arch en andere | `ServerDeck-linux-x64.tar.gz` (uitpakken, start `ServerDeck/bin/ServerDeck`) |
| Alles met Java 17+ | `ServerDeck-any-os-java17.jar` (`java -jar ServerDeck-any-os-java17.jar`) |

De installers zijn niet ondertekend met een betaald certificaat, dus Windows en macOS waarschuwen bij de eerste start als je ze zelf downloadt.

- **Windows:** *Meer informatie* → *Toch uitvoeren*.
- **macOS:** open de app één keer, ga naar *Systeeminstellingen → Privacy en beveiliging* en kies *Open toch*.

## Waar staan je gegevens

In `~/.serverdeck`. Wachtwoorden staan daar altijd versleuteld, en alleen als je *Remember* aanvinkt of Google-sync gebruikt. De sleutel staat standaard in dezelfde map: wie bij je gebruikersaccount kan, kan ze lezen. Wil je dat niet, zet dan **Settings → Security → Protect saved passwords with your system keyring** aan.

## Wat kan de computer-app

- **Dashboard** met grafieken en waarschuwingen; je kiest zelf welke kaarten je ziet.
- **Apps:** zoekt zelf je containers en websites, met logo, online of offline, favorieten, categorieën en uitleg als iets niet opent.
- **Docker:** containers, logs, console, images, volumes, netwerken, Compose-projecten en nieuwe versies zoeken.
- **Services, System, Storage, Files, Terminal, Updates, Backups en Logs.**
- **Notifications** als een server wegvalt, een schijf volloopt, een dienst of container stopt of een back-up mislukt.
- **Sneltoetsen** (Mac: ⌘ in plaats van Ctrl): Ctrl+K zoekt overal, Ctrl+1 t/m Ctrl+0 opent een pagina, Ctrl+F zoekt een app. De hele lijst staat onderaan bij *Settings*.
- **Uiterlijk:** 9 thema's (standaard AMOLED zwart met groen), 7 accentkleuren, compacte modus, smalle zijbalk en in het systeemvak blijven draaien.

## Sneller opstarten

De eerste keer dat een versie draait, zet ServerDeck op Windows en Linux op de achtergrond een bestand klaar waarmee Java veel minder hoeft te doen (ongeveer 100 MB, in de map van de app). Daarna staat het venster er in ongeveer de helft van de tijd. Op de Mac gebeurt dit niet: daar mag een app zijn eigen map niet zomaar veranderen.

## Updaten

ServerDeck kijkt zelf of er een nieuwe versie is. Je kunt updates ook vanzelf laten installeren (*Settings → Install updates by itself*).

- Een onderbroken download gaat verder waar hij was.
- Het bestand wordt vergeleken met de SHA-256 van de uitgave, en ServerDeck vraagt GitHub of het echt door dit project is gebouwd.
- Vooraf komt er een herstelpunt. Start de nieuwe versie niet, dan komt de oude vanzelf terug (Mac en het `tar.gz`-pakket).
- De installers hebben geen betaald certificaat van Microsoft of Apple.

## Herstelpunten

In `~/.serverdeck/backups`. Een geëxporteerd herstelpunt bevat je versleutelde wachtwoorden **en** de sleutel: bewaar het zorgvuldig.

Zelf bouwen: zie [Installeren en bouwen](INSTALLATIE.md).
