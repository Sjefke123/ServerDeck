# Versies (app heette Haven t/m 1.2.0 en Aether in 1.3.0–1.3.1; bestanden van die versies behouden hun naam)

| Versie | Build | Bestand | Wat is nieuw |
|---|---|---|---|
| 1.9.0 | 18 | `ServerDeck-1.9.0-release.apk` | Server update fixed: runs detached on the server (survives lost connection/sleeping phone), live progress card with log, `--allow-releaseinfo-change`, lock/sudo pre-checks with clear messages, reboot-required hint. Errors are now logged automatically and persist; "Report a problem" copies a redacted report (no passwords/IPs/usernames) to paste to Claude |
| 1.8.1 | 17 | `ServerDeck-1.8.1-release.apk` | Apps: categories as a compact bar at the top (icon + name + count) instead of the left column; compact tiles, 3 per row using the full width |
| 1.8.0 | 16 | `ServerDeck-1.8.0-release.apk` | SSH terminal rebuilt as a real xterm-style emulator (cursor addressing, alternate screen, scroll regions, 256/true color, DEC line drawing, wide chars, terminal replies): vim, htop, less, top and Claude Code render correctly; live keyboard input (every key goes to the server), key row with arrows/Ctrl/Esc/Tab/PgUp, scrollback. Apps: new tile grid grouped by category (list view toggle), compact rows, no duplicate text |
| 1.7.0 | 15 | `ServerDeck-1.7.0-release.apk` | Apps: categories as a left-hand rail (icon + count, only categories that have apps), automatic categorization of popular self-hosted apps (media, gaming, AI, files, security, network, productivity…), 4 new categories, existing "Other" apps re-sorted on scan |
| 1.6.1 | 14 | `ServerDeck-1.6.1-release.apk` | Apps: a logo strip at the top with every app (tap to open, status dot); folders only for groups of 2+ apps (single apps stay loose); "Favorites" label fixed |
| 1.6.0 | 13 | `ServerDeck-1.6.0-release.apk` | Groups/folders: apps and containers that belong together (same Docker Compose project) are shown in one folder; auto-assigned on scan, editable per app ("Group / folder"); collapsible folders in Apps and Docker |
| 1.5.1 | 12 | `ServerDeck-1.5.1-release.apk` | Popup when a new ServerDeck version is available (Update now / Later, with progress); apps without a logo get an add-photo button, and you can pick your own photo in Edit app (or re-fetch from the website) |
| 1.5.0 | 11 | `ServerDeck-1.5.0-release.apk` | New warm design (default "Warm Dark" + "Warm Light": terracotta accent, cream/charcoal, serif headings, flat cards instead of glow), real app logos fetched from each app's own website (apple-touch-icon/favicon), terracotta launcher icon |
| 1.4.0 | 10 | `ServerDeck-1.4.0-release.apk` | Complete app in English (all screens, messages, notifications, dates) |
| 1.3.4 | 9 | `ServerDeck-1.3.4-release.apk` | Browser: autofill-controle in Instellingen (welke service actief, WebView-versie, advies), autofill ook op de browser-container, menu-optie 'Openen in Firefox (extensies)' |
| 1.3.3 | 8 | `ServerDeck-1.3.3-release.apk` | Repo is hernoemd naar **Sjefke123/ServerDeck** en openbaar: update-knop wijst daarheen (main), oude instellingen worden automatisch omgezet, geen token meer nodig |
| 1.3.2 | 7 | `ServerDeck-1.3.2-release.apk` | Nieuwe naam: **ServerDeck** (voorheen Haven/Aether). Nieuw app-icoon (gestapelde servers). Verder gelijk aan 1.3.1 |
| 1.3.1 | 6 | `Aether-1.3.1-release.apk` | Bestanden: alle aangekoppelde schijven/mounts automatisch als map (met gebruiksbalk), snellere bestandsacties |
| 1.3.0 | 5 | `Aether-1.3.0-release.apk` | Nieuwe naam: **Aether** (voorheen Haven). Verder gelijk aan 1.2.0 |
| 1.2.0 | 4 | `Haven-1.2.0-release.apk` | Terminal-fix (leeg scherm: resize op achtergrondthread, thread-veilige weergave, prompt afdwingen), Server updaten (apt) en containers bijwerken (compose pull/up), app-update-melding op Home, fotogalerij in Bestanden (miniaturen, volledig scherm, zoom), kaarten met verloop/gloed |
| 1.1.1 | 3 | `Haven-1.1.1-release.apk` | SSH: geen herhaalde verbindingspogingen meer (kon fail2ban triggeren), duidelijke melding bij Tailscale SSH/fail2ban, vaste hostkey-soort; vlotter (minder herberekenen, geen kaartschaduwen, updates elke 30 min); 5 nieuwe thema's (Oceaan, Zonsondergang, Bos, Roze nacht, Papier) |
| 1.1.0 | 2 | `Haven-1.1.0-release.apk` | Nieuwe naam Haven + icoon, thema-keuze bij start, SSH-fix (BouncyCastle) + 1-tik verbinden, Opslag-/Versies-/Historie-tabs (up/down, CPU, RAM, afspelen), widgets per app/container (selecteerbaar, start/stop), autofill (Proton Pass), update-knop via GitHub, AMP/Immich/n8n-extra's verwijderd (blijven gewone apps), mail-export |
| 1.0.0 | 1 | `Haven-1.0.0-release.apk` | Eerste versie (SSH-agentloos, auto-scan, browser, terminal, bestanden) |

`update.json` wijst naar de nieuwste versie; de app-knop (Meer → Instellingen → App-update) leest dit bestand.
