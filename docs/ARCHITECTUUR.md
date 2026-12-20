# Architectuur (Android, `android/app/src/main/java/nl/serverhub/app`)

| Map | Doel |
|---|---|
| `ui/` | Thema's (AMOLED, Donker, Licht, Oceaan, Zonsondergang, Bos, Roze nacht, Papier), componenten, iconen |
| `navigation/` | Routes, hoofdnavigatie, Meer-scherm |
| `dashboard/` | Home, widgets, widget per app/container |
| `appmanager/` | App-catalogus, bewerken, handmatig ontdekken, automatische scan |
| `browser/` | Tabs + WebView (veilig geconfigureerd, autofill), app-switcher in `switcher/` |
| `ssh/` | SSH-sessies/terminal, `SshExec` (commando's+SFTP), `SshBackend` (alle serverdata), parsers, ANSI-terminal |
| `serverapi/` | `HubBackend`-interface + modellen (`HubApi` is een ongebruikt overblijfsel van een eigen server-API) |
| `monitoring/` | Peilen van de server, alert-engine, historie (up/down/CPU/RAM) |
| `notifications/` | Android-meldingen + WorkManager-achtergrondcontrole |
| `server/` | Serverbeheer-tabs: monitoring, historie, opslag, versies, services, Docker, systeem |
| `files/` | Bestandsbeheer (SFTP) + fotogalerij |
| `backup/`, `security/`, `storage/`, `settings/`, `update/`, `diagnostics/` | Back-up/export, Keystore-geheimen + biometrie, DataStore, instellingen, zelf-update, diagnostiek |

Ontwerpkeuzes: agentloos via SSH; geheimen alleen versleuteld (Android Keystore); strikte hostkey- en TLS-controle (geen bypass); pure logica (parsers, alerts, catalogus) is JVM-getest.
