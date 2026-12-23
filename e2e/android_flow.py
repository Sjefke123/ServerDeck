#!/usr/bin/env python3
from android import *

size(); sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0")
adb("logcat", "-c")
sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")

@step("Eerste start")
def _():
    t = time.time(); r = sh(f"am start -W -n {PKG}/nl.serverhub.app.MainActivity"); print(re.findall(r"TotalTime: \d+", r))
    wait("ServerDeck", 40); shot("welkom"); swipe(); swipe(); shot("welkom-onder")
@step("Stijl kiezen en doorgaan")
def _(): scroll_to("Continue", exact=True); tap("Continue", exact=True); wait("Log in and scan server", 15); shot("wizard")
@step("Inloggen en server vertrouwen")
def _():
    field("Server name", "Thuisserver"); field("Tailscale IP or name", "10.0.2.2"); field("SSH port", "2223", clear=6); field("Username", "sjef"); field("Password", PW)
    scroll_to("Log in and scan server"); time.sleep(1); shot("wizard-ingevuld")
    tap_until("Log in and scan server", ["Matches", "Login failed", "refused"]); shot("wizard-vertrouwen")
    tap_until("Matches", ["Logged in", "failed"], secs=25); wait("Logged in", 25); shot("wizard-klaar")
@step("Opslaan en Home")
def _(): scroll_to("Save and start"); tap_until("Save and start", ["Good", "Apps"]); time.sleep(12); shot("home"); swipe(); shot("home-2"); swipe(); shot("home-3"); swipe(); shot("home-4")
if any(r[1] != "OK" for r in results): print("Inloggen lukte niet; stop."); sys.exit(1)

@step("Apps gevonden")
def _():
    main_tab("Apps"); time.sleep(6); shot("apps"); swipe(); shot("apps-2")
    for _ in range(3): swipe(False)
    seen = set()
    for _ in range(6): seen |= {x["text"] for x in nodes() if x["text"]}; swipe()
    miss = [a for a in ("Portainer", "Jellyfin", "Sonarr", "Immich", "Uptime Kuma") if not any(a.lower().replace(" ", "") in s.lower().replace("-", "").replace(" ", "") for s in seen)]
    assert not miss, f"ontbreekt in Apps: {miss}; gezien: {sorted(seen)[:60]}"
@step("App openen in de browser")
def _():
    for _ in range(6): swipe(False)
    f = None
    for _ in range(6):
        f = find("ellyfin")
        if f: break
        swipe()
    assert f, "Jellyfin-tegel niet gevonden"; sh(f"input tap {f['x']} {f['y']}"); time.sleep(7); shot("browser"); wait("nginx", 15); back(); shot("na-browser")
for tab in ("Monitoring", "Updates", "History", "Storage", "Versions", "Services", "Docker", "System"):
    @step(f"Server: {tab}")
    def _(tab=tab):
        main_tab("Server")
        for _ in range(9):
            f = find(tab, True)
            if f and f["y"] < H*0.35 and 0 < f["x"] < W: break
            t = [x for x in nodes() if x["text"] in ("Monitoring", "Updates", "History", "Storage", "Versions", "Services", "Docker") and x["y"] < H*0.35]
            y = t[0]["y"] if t else int(H*0.14); sh(f"input swipe {int(W*0.85)} {y} {int(W*0.25)} {y} 300"); time.sleep(0.6)
        tap(tab, exact=True); time.sleep(7); shot("server-" + tab.lower()); swipe(); shot("server-" + tab.lower() + "-2")
@step("Tabs")
def _(): main_tab("Tabs"); shot("tabs")
for title, wantext in (("Files", None), ("Backups", None), ("Notifications", None), ("Audit log", None), ("Settings", None), ("Diagnostics", None)):
    @step(f"Meer: {title}")
    def _(title=title):
        main_tab("More"); shot("meer") if title == "Files" else None
        tap(title, exact=True); time.sleep(4); shot("meer-" + title.lower().replace(" ", "-")); swipe(); shot("meer-" + title.lower().replace(" ", "-") + "-2"); back()
@step("Bestanden: map met 1500 bestanden")
def _():
    main_tab("More"); tap("Files", exact=True); time.sleep(2); tap("Home", 15); time.sleep(2); t = time.time(); tap("documenten"); wait("bestand 0", 25); print("map geopend in", round(time.time()-t, 1), "s"); shot("bestanden"); swipe(); swipe(); shot("bestanden-2"); back(); back()
@step("Terminal")
def _():
    main_tab("More"); tap("SSH terminal", exact=True); time.sleep(3); shot("terminal-start")
    for t in ("Connect", "Trust"):
        f = find(t)
        if f: sh(f"input tap {f['x']} {f['y']}"); time.sleep(3)
    time.sleep(4); sh(f"input tap {W//2} {H//3}"); time.sleep(1); type_text("uname -a; ls documenten | head -3"); sh("input keyevent 66"); time.sleep(3); shot("terminal"); type_text("htop"); sh("input keyevent 66"); time.sleep(3); shot("terminal-htop"); type_text("q"); hide_keyboard(); back()
@step("Liggend scherm")
def _():
    main_tab("Home"); sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1"); time.sleep(4); size(); shot("liggend-home"); tap("Apps", exact=True, last=True); time.sleep(3); shot("liggend-apps"); sh("settings put system user_rotation 0"); time.sleep(2)

log = adb("logcat", "-d", "-v", "brief", timeout=120)
open(f"{OUT}/logcat.txt", "w").write(log)
crash = [l for l in log.splitlines() if "FATAL EXCEPTION" in l or "ANR in " + PKG in l]
i = log.find("FATAL EXCEPTION")
if crash: results.append(("Geen crashes", "FOUT", log[i:i+2500]))
else: results.append(("Geen crashes", "OK", ""))
# De eerste stappen moeten lukken, anders heeft de rest geen zin
print("\n===== OVERZICHT ====="); [print(f"{r[1]:5} {r[0]}  {r[2][:300]}") for r in results]
sys.exit(1 if any(r[1] != "OK" for r in results) else 0)
