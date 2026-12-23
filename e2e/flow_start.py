#!/usr/bin/env python3
"""Route 1: nieuwe telefoon. Van eerste start tot apps openen, downloaden, terminal en alle schermformaten."""
from android import *

prepare(); sh("rm -rf /sdcard/Download/*")
NEW = json.loads(server("curl -fsS https://raw.githubusercontent.com/Sjefke123/ServerDeck/main/output/update.json"))["versionName"]

@step("Eerste start", must=True)
def _():
    print(re.findall(r"TotalTime: \d+", start())); wait("Choose your style", 60); shot("welkom")
@step("Thema kiezen kleurt meteen mee")
def _():
    press(slide_to("Light", "Midnight")); shot("welkom-licht"); press(slide_to("Midnight", "Light")); shot("welkom-blauw"); press(slide_to("AMOLED black", "Midnight")); swipe(); shot("welkom-onder")
@step("Fout wachtwoord geeft duidelijke uitleg")
def _():
    tap("Continue", exact=True); wait("Connect your server"); shot("inloggen")
    tap("Connect", exact=True); wait("Enter the address"); shot("inloggen-leeg")
    connect("Thuisserver", "sjef", pw="verkeerd123"); time.sleep(1); m = wait(["Login failed", "not accept", "wrong", "incorrect"], 40); print("melding:", m["text"]); shot("inloggen-fout"); assert not seen("Online", True)
POPUP = []
@step("Inloggen; nooit even 'Offline' na het inloggen", must=True)
def _():
    edit("Password", PW, secret=True); f = scroll_to("Connect", exact=True); shot("inloggen-ingevuld")
    sh(f"input tap {f['x']} {f['y']}; input tap {f['x']} {f['y']}")   # twee keer tikken mag geen twee servers maken
    t = time.time(); states = []
    while time.time() - t < 45:
        l = texts()
        if f"ServerDeck {NEW} is ready" in l: POPUP.append(1); shot("update-melding"); tap("Later", exact=True); gone("Update now"); continue   # kan meteen na het inloggen al komen
        s = [x for x in l if x in ("Offline", "Online") or x.startswith("Connecting to")]; states += s[:1]
        assert "Offline" not in s, f"even 'Offline' te zien: {states}"
        if "Online" in s: break
    print("volgorde:", states, f"na {time.time()-t:.0f}s"); assert "Online" in states, f"geen Online: {l[:40]}"; shot("home")
@step("Melding dat er een nieuwe versie is, pas na het inloggen")
def _():
    if not POPUP: wait(f"ServerDeck {NEW} is ready", 60); shot("update-melding"); tap("Later", exact=True); gone("Update now")
@step("Er is maar één server")
def _(): more("Servers"); l = [x for x in texts() if x == f"sjef@{HOST}"]; shot("servers"); assert len(l) == 1, f"{len(l)} servers"
@step("Home met meters en apps")
def _():
    tab("Home"); until("apps op Home", 90, lambda: seen("Jellyfin")); top(); l = texts(); assert {"CPU", "Memory", "Disk"} <= set(l), l[:40]; shot("home-vol")
    for i in range(3): swipe(); shot(f"home-{i+2}")
    assert seen("Customize this page")
FOUND = set()
@step("Alle apps gevonden, met naam")
def _():
    tab("Apps"); until("zoeken klaar", 120, lambda: not seen("Searching…")); top(); shot("apps")
    for i in range(9):
        FOUND.update(texts()); swipe(frac=0.4)
        if i in (0, 2): shot(f"apps-{i+2}")
    n = " | ".join(FOUND).lower(); miss = [a for a in ("portainer", "jellyfin", "sonarr", "immich", "uptime kuma", "testsite binnen", "testsite buiten") if a not in n]
    assert not miss, f"ontbreekt: {miss}; gezien: {sorted(FOUND)[:70]}"; assert "kapotte" not in n, "een poort zonder website hoort geen app te zijn"

def open_app(name): tab("Apps"); top(); edit("Search apps", name); press(wait(name, 10, True, last=True), 2)
@step("App rechtstreeks openen")
def _(): open_app("Jellyfin"); wait("Welcome to nginx", 40); shot("browser"); tap("Back to ServerDeck", exact=True)
@step("App met live verbinding (WebSocket) openen")
def _(): open_app("Uptime Kuma"); wait(["Create your admin account", "Maak", "Setup Database"], 60); shot("browser-kuma"); tap("Back to ServerDeck", exact=True)
@step("App die alleen via SSH te bereiken is")
def _(): open_app("Testsite binnen"); wait("Bezoek 1", 40); assert seen("through SSH"); shot("browser-ssh")
@step("Bestand downloaden via SSH")
def _(): tap("Rapport downloaden"); until("rapport.txt in Downloads", 40, lambda: "rapport van Testsite binnen" in download("rapport.txt")); shot("download")
@step("Bestand dat de pagina zelf maakt")
def _(): tap("Export maken"); until("export.json in Downloads", 40, lambda: "gelukt" in download("export.json"))
@step("Pagina die om een wachtwoord vraagt")
def _():
    tap("Geheime pagina"); wait("asks for a name and password", 20); shot("browser-login"); edit("User name", "sjef"); edit("Password", "fout", secret=True); tap("Log in", exact=True, last=True); wait("not right", 20)
    edit("User name", "sjef"); edit("Password", PW, secret=True); tap("Log in", exact=True, last=True); wait("Achter het slot", 20); shot("browser-geheim"); back(); wait("Bezoek", 20)
@step("Invoerveld onderaan verdwijnt niet achter het toetsenbord")
def _():
    for _ in range(3): swipe()
    f = next(n for n in nodes() if n["cls"].endswith("EditText")); press(f, 2)   # de naam van een leeg veld staat niet in de schermlijst
    shot("browser-toetsenbord"); type_text("hallo"); assert seen("hallo"), texts()[:30]; g = find("hallo"); assert g["y"] < H*0.66, f"veld op {g['y']} van {H}"; hide_keyboard()
@step("Download rechtstreeks (zonder SSH)")
def _(): tap("Back to ServerDeck", exact=True); sh("rm -f /sdcard/Download/rapport*"); open_app("Testsite buiten"); wait("Bezoek", 40); tap("Rapport downloaden"); until("rapport in Downloads", 60, lambda: "rapport van Testsite buiten" in download("rapport.txt"))
@step("Eigen certificaat wordt via SSH nagekeken")
def _():
    tap("More", exact=True); tap("New tab", exact=True); edit("Address", f"https://{HOST}:9443"); tap("Open", exact=True); f = wait(["New Portainer installation", "Portainer", "does not open"], 60); shot("browser-certificaat"); assert f["want"] != "does not open", texts()[:30]
@step("Adres zonder http")
def _(): tap("Change address", secs=3) if seen("Change address") else press(find("10.0.2.2:9443")); edit("Address", f"{HOST}:8096"); tap("Open", exact=True); wait("Welcome to nginx", 40)
@step("Openstaande tabbladen")
def _(): tab_n = wait("tabs", 5); press(tab_n, 2); shot("tabbladen"); assert seen("Testsite binnen") and seen("Uptime Kuma"), texts()[:40]
@step("Tabbladen blijven na afsluiten; cookie ook")
def _():
    key(3); time.sleep(2); sh(f"am kill {PKG}"); time.sleep(2); assert not sh(f"pidof {PKG}").strip(), "app leeft nog"; start(); wait("They stay here", 60); shot("terug-waar-ik-was"); tab("Home"); wait("Online", 60, True); tab("Open"); wait("Testsite binnen", 10); shot("tabbladen-na-herstart")
    tap("Testsite binnen", exact=True); f = wait(["Bezoek", "does not open"], 40); shot("tab-na-herstart"); assert f["want"] == "Bezoek" and "Bezoek 1" != f["text"], f["text"]; tap("Back to ServerDeck", exact=True)

def cmd(s): type_text(s); key(66)
@step("Terminal: typen komt precies zo aan")
def _():
    page("Terminal"); wait("Terminal keyboard input", 20); time.sleep(3); shot("terminal"); server("rm -f /home/sjef/t*.txt")
    cmd("echo test-$((6*7)) $COLUMNS $LINES > t1.txt"); out = until("t1.txt", 20, lambda: server("cat /home/sjef/t1.txt 2>/dev/null")); print("terminal:", out); assert out.startswith("test-42 "), out; c, r = map(int, out.split()[1:]); assert c >= 40 and r >= 12, f"te klein: {c}x{r}"
@step("Terminal: letters op het schermtoetsenbord")
def _():
    if not keyboard(): sh(f"input tap {W//2} {H//4}"); time.sleep(2)
    assert keyboard(), "geen toetsenbord"; shot("terminal-toetsenbord"); keys = {(n["desc"] or n["text"]).lower(): n for n in nodes(True) if "inputmethod" in n["pkg"] and (n["desc"] or n["text"])}; print("toetsen:", sorted(keys)[:60])
    word = "hello"; assert all(c in keys for c in word), "toetsen niet herkend"
    type_text("echo "); [press(keys[c], 0.15) for c in word]; type_text(" > t2.txt"); key(66); out = until("t2.txt", 15, lambda: server("cat /home/sjef/t2.txt 2>/dev/null")); assert out == "hello", f"getypt: {out!r}"
@step("Terminal: volledig scherm, draaien en twee tegelijk")
def _():
    hide_keyboard(); sh(f"input tap {W//2} {H//4}"); time.sleep(1); cmd("clear; ls --color=always documenten | head -5; echo klaar"); time.sleep(2); cmd("top"); time.sleep(4); shot("terminal-top"); hide_keyboard(); time.sleep(2); shot("terminal-top-hoog")
    sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1"); time.sleep(4); shot("terminal-liggend"); sh("settings put system user_rotation 0"); time.sleep(3); alive()
    sh(f"input tap {W//2} {H//4}"); time.sleep(1); type_text("q"); time.sleep(1); cmd("tput cols > t3.txt"); print("kolommen na draaien:", until("t3.txt", 15, lambda: server("cat /home/sjef/t3.txt 2>/dev/null")))
    hide_keyboard(); tap("New terminal", exact=True); time.sleep(4); n = server("ps -u sjef -o args= | grep -c '^-bash'"); shot("terminal-twee"); assert int(n) >= 2, f"{n} terminals op de server"; tap("Back", exact=True); tab("Open"); shot("open-terminals"); assert seen("Terminal")

def tour(name, pages=("Home", "Apps", "Server", "More")):
    for p in pages: tab(p); time.sleep(2); shot(f"{name}-{p.lower()}"); alive()
@step("Liggend")
def _():
    tab("Home"); sh("settings put system user_rotation 1"); time.sleep(4); size(); globals().update(W=H, H=W)
    import android; android.W, android.H = max(android.W, android.H), min(android.W, android.H)
    try: tour("liggend")
    finally: sh("settings put system user_rotation 0"); time.sleep(3); size()
@step("Klein scherm")
def _():
    sh("wm size 720x1280; wm density 320"); time.sleep(5); size()
    try: tour("klein"); page("Docker"); time.sleep(3); shot("klein-docker"); back()
    finally: sh("wm size reset; wm density reset"); time.sleep(4); size()
@step("Tablet")
def _():
    sh("wm size 2000x1400; wm density 240"); time.sleep(5); size()
    try: tour("tablet"); page("Docker"); time.sleep(3); shot("tablet-docker"); back()
    finally: sh("wm size reset; wm density reset"); time.sleep(4); size()
@step("Grote letters")
def _():
    sh("settings put system font_scale 1.5"); time.sleep(4)
    try: tour("groot"); page("Services"); time.sleep(3); shot("groot-services"); back()
    finally: sh("settings put system font_scale 1.0"); time.sleep(3)
@step("Licht thema overal")
def _(): more("Settings"); scroll_to("AMOLED black", exact=True, low=0.8); press(slide_to("Light", "AMOLED black")); shot("licht-instellingen"); back(); tour("licht"); page("Docker"); time.sleep(3); shot("licht-docker"); back(); page("Logs"); time.sleep(4); shot("licht-logs"); back()
@step("Update van een andere maker wordt geweigerd")
def _(): more("Settings"); top(); tap("Update now", exact=True); wait("not signed by the maker", 120); shot("update-geweigerd")
finish()
