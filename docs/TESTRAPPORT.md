# Testrapport ServerDeck 1.12.0

Elke versie wordt automatisch gebouwd en beproefd op GitHub. Mislukt er iets, dan komt de versie niet uit. De uitslagen staan bij [Actions](https://github.com/Sjefke123/ServerDeck/actions).

## Wat elke keer getest wordt

**Onderdelen** (98 tests Android, 93 tests computer-app). Een deel draait tegen een echte testserver met SSH, `sudo`, `systemd` en Docker: apps vinden, containers, diensten, bestanden, back-ups terugzetten, wegvallende verbindingen. Zonder testserver tellen die als *overgeslagen*, niet als geslaagd.

**De Android-app op een nagebootste telefoon** (Android 14) tegen een echte SSH- en Docker-server, in vier routes:
1. een nieuwe telefoon: thema, inloggen, apps openen, browser, terminal, tablet en grote letters;
2. de server beheren: Docker, diensten, updates, back-ups, logs, bestanden, meldingen, slot;
3. bijwerken vanaf de vorige uitgave, met behoud van login, server en apps;
4. sleutelopslag, herstelpunten en updatecontrole.

**De installatie van de computer-app op schone systemen:**

| Systeem | Wat er gebeurt |
|---|---|
| Debian 12 en 13, Ubuntu 22.04, 24.04 en 26.04, Fedora, Nobara\*, Arch, openSUSE Tumbleweed en Leap, AlmaLinux 9 | installeren over de vorige uitgave heen, starten, nog eens installeren, kapotte download, verwijderen |
| Debian 12 en Fedora op ARM64 | idem |
| Windows Server 2025 | idem, met PowerShell 5 en 7 en zonder internet |
| macOS 15 op Intel | idem |

\* Fedora dat zich als Nobara meldt, met ook `apt` erop.

Een versie die niet start wordt ook aangeboden: die moet geweigerd worden terwijl de oude blijft werken (behalve bij het Debian-pakket en Windows).

**Na het uitbrengen** worden de echte adressen nog een keer geprobeerd, met het installatiecommando én de updateknop. Gaat dat mis, dan wordt de uitgave teruggedraaid.

## Snelheid van de computer-app

Gemeten op dezelfde Linux-computer, tot het venster iets laat zien.

| | 1.11.1 | 1.12.0 |
|---|---|---|
| Starten | 1,7 s | 1,0 s (vanaf de tweede start) |
| Geheugen na gebruik van alle pagina's | niet gemeten | 278 MB |
| Download `.tar.gz` | 161 MB | 75 MB |

## Niet getest

- Een echte telefoon en jouw eigen server.
- De versie voor Macs met Apple-chip is gebouwd, maar nooit op zo'n Mac gestart. Start hij niet, dan kiest het installatiecommando zelf de Intel-versie; dat laatste is wel getest.
- Inloggen met een echt Google-account: daarvoor is eerst de [eenmalige instelling](GOOGLE.md) nodig.
- Windows 10 en 11 zelf (wel Windows Server 2025).
