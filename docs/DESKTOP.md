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
| Debian/Ubuntu | `ServerDeck-linux-x64.deb` (`sudo apt install ./ServerDeck-linux-x64.deb`) |
| Fedora, Nobara, Arch en andere | `ServerDeck-linux-x64.tar.gz` (uitpakken, start `ServerDeck/bin/ServerDeck`) |
| Alles met Java 17+ | `ServerDeck-any-os-java17.jar` (`java -jar ServerDeck-any-os-java17.jar`) |

De installers zijn niet ondertekend met een betaald certificaat, dus Windows en macOS waarschuwen bij de eerste start als je ze zelf downloadt.

- **Windows:** *Meer informatie* → *Toch uitvoeren*.
- **macOS:** open de app één keer, ga naar *Systeeminstellingen → Privacy en beveiliging* en kies *Open toch*.

Gegevens staan in `~/.serverdeck`. Wachtwoorden worden alleen bewaard als je dat aanvinkt of Google-sync gebruikt. Ze zijn versleuteld, maar de sleutel staat in dezelfde map: wie bij je gebruikersaccount kan, kan ze lezen.

Zelf bouwen: `cd desktop && ./gradlew run`. De workflow *Release* bouwt alle installers.
