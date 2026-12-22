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

Of klik in de app op **Check for updates** (inlogscherm of tabblad *Updates*, vanaf versie 1.10.1).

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

Gegevens staan in `~/.serverdeck`. Wachtwoorden worden alleen bewaard als je dat aanvinkt of Google-sync gebruikt. Ze zijn versleuteld, maar de sleutel staat in dezelfde map: wie bij je gebruikersaccount kan, kan ze lezen.

Zelf bouwen: `cd desktop && ./gradlew run`. De workflow *Release* bouwt alle installers.

## Wat kan de computer-app

- **Dashboard** met grafieken en waarschuwingen; kies zelf welke kaarten je ziet.
- **Apps:** automatisch zoeken, online/offline, favorieten, categorieën, verbindingstest.
- **Docker, System, Services, Storage, Files, Terminal, Updates, Logs, Backups.**
- **Sneltoetsen:** Ctrl+1 t/m Ctrl+9 en Ctrl+0 voor de eerste tien tabbladen, Ctrl+F voor apps zoeken (Mac: Cmd).
- **Weergave** (paletknop): AMOLED emerald, warm donker of licht, compacte modus, in het systeemvak blijven.

### Updaten
De app controleert elke 6 uur. Een download gaat verder na een onderbreking en wordt met SHA-256 gecontroleerd. Vooraf wordt een herstelpunt gemaakt. Op Mac en bij het tar.gz-pakket komt de oude versie terug als de nieuwe niet start. De installers zijn **niet digitaal ondertekend**: de controle beschermt tegen beschadigde downloads, niet tegen een gekaapte GitHub-account.

### Herstelpunten
In `~/.serverdeck/backups`. Een geëxporteerd herstelpunt bevat je versleutelde wachtwoorden **en** de sleutel: bewaar het zorgvuldig.
