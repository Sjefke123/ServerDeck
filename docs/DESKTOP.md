# ServerDeck voor Windows, macOS en Linux

Downloads: <https://github.com/Sjefke123/ServerDeck/releases>

| Systeem | Bestand |
|---|---|
| Windows 10/11 | `…-windows-x64.msi` |
| Mac met Apple-chip (M1 en nieuwer) | `…-macos-arm64.dmg` |
| Mac met Intel-chip | `…-macos-intel.dmg` |
| Debian/Ubuntu | `…-linux-x64.deb` (`sudo apt install ./bestand.deb`) |
| Alles met Java 17+ | `…-any-os-java17.jar` (`java -jar bestand.jar`) |

De installers zijn niet ondertekend met een betaald certificaat, dus Windows en macOS waarschuwen bij de eerste start.

- **Windows:** *Meer informatie* → *Toch uitvoeren*.
- **macOS:** open de app één keer, ga naar *Systeeminstellingen → Privacy en beveiliging* en kies *Open toch*.

Gegevens staan in `~/.serverdeck`. Wachtwoorden worden alleen bewaard als je dat aanvinkt of Google-sync gebruikt. Ze zijn versleuteld, maar de sleutel staat in dezelfde map: wie bij je gebruikersaccount kan, kan ze lezen.

Zelf bouwen: `cd desktop && ./gradlew run`. De workflow *Desktop apps* bouwt alle installers.
