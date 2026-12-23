# Architectuur

ServerDeck bestaat uit twee apps die dezelfde kern en dezelfde schermen gebruiken.

| Map | Wat zit erin |
|---|---|
| `shared/kotlin` | De kern: SSH-verbinding, uitlezen van de server, Docker, back-ups, app-herkenning, waarschuwingen, versleutelde back-up van de instellingen |
| `shared/ui` | De schermen die op telefoon en computer hetzelfde zijn: Docker, Services, System, Storage, Updates, Backups, Logs, plus thema's, grafieken en logo's |
| `shared/assets`, `shared/resources` | Lettertypen (met hun licenties) en de merkkleuren en -logo's van bekende apps |
| `android/` | De Android-app: Home, Apps, ingebouwde browser, terminal, bestanden, meldingen, instellingen |
| `desktop/` | De computer-app voor Windows, macOS en Linux |
| `e2e/` | Testroutes die de Android-app op een echte emulator bedienen, tegen een echte SSH- en Docker-server |
| `scripts/` | Uitbrengen, en het echt installeren en starten op elk systeem |

Kleine verschillen tussen de twee apps (bestand kiezen, klembord, melding tonen) staan per app in `nl/serverhub/ui/Platform.kt`, met dezelfde functienamen.

## Keuzes

- **Niets op de server installeren.** Alles gaat via SSH met gewone opdrachten. Eén verbinding wordt gedeeld; er lopen hooguit zes opdrachten tegelijk.
- **Een app die hangt houdt de rest niet op.** Elke container en poort wordt apart gecontroleerd, met een eigen tijdslimiet. Gevonden apps staan meteen op het scherm.
- **Apps openen via SSH.** Een app die alleen op de server zelf luistert, opent via een tunnel op `http://<naam>.localhost:<poort>`.
- **Beheerdersrechten.** Waar `sudo` nodig is, staat dat erbij. Het wachtwoord gaat via de invoer van het programma, nooit in de opdracht zelf.
- **Sleutel van de server.** Die wordt de eerste keer getoond en daarna bij elke verbinding gecontroleerd. Een andere sleutel wordt geweigerd.
- **Wachtwoorden** staan altijd versleuteld: op Android met de Android Keystore, op de computer met een eigen sleutel en naar keuze de sleutelhanger van het systeem.
- **Certificaten** worden altijd gecontroleerd. Een eigen certificaat van je server vertrouw je alleen als het via SSH hetzelfde blijkt te zijn.

## Uitbrengen

`.github/workflows/desktop.yml` (*Release*) bouwt alles, installeert en start het op elk systeem, en brengt het daarna pas uit. Lukt de controle na het uitbrengen niet, dan wordt de vorige versie weer de nieuwste. `.github/workflows/e2e.yml` (*E2E*) test de Android-app.
