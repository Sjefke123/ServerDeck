#!/usr/bin/env python3
"""Route 3: bijwerken vanaf de vorige uitgave. Alles wat de gebruiker had moet er daarna nog zijn, zonder opnieuw inloggen."""
from android import *

OLD, NEW = sys.argv[1:3]; print("oud:", adb("install", OLD).strip()[-60:]); prepare(); version = lambda: re.findall(r"versionName=(\S+)", sh(f"dumpsys package {PKG}"))[0]; print("versie:", version())
def old_field(label, value, clear=0):
    f = scroll_to(label); sh(f"input tap {f['x']} {f['y']+8}"); time.sleep(0.6)
    if clear: key(123); [key(67) for _ in range(clear)]
    type_text(value); hide_keyboard()
def old_later():
    if seen("Later", True): tap("Later", exact=True)

@step("Vorige versie instellen", must=True)
def _():
    start(); wait("ServerDeck", 60); time.sleep(2); old_later(); tap(scroll_to("Continue", exact=True)["text"], exact=True); wait("Log in and scan server", 20); old_field("Server name", "Thuisserver"); old_field("Tailscale IP or name", HOST); old_field("SSH port", "2223", 6); old_field("Username", "sjef"); old_field("Password", PW)
    scroll_to("Log in and scan server"); tap_until("Log in and scan server", ["Matches", "Login failed", "refused"]); tap_until("Matches", ["Logged in", "failed"], secs=25); wait("Logged in", 40); shot("oud-ingelogd"); press(scroll_to("Save and start")); time.sleep(20); shot("oud-home"); tap("Apps", exact=True, last=True); time.sleep(5); shot("oud-apps")
APPS = set()
@step("Apps van de vorige versie noteren", must=True)
def _():
    if seen("0 apps", True):   # de vorige versie probeerde het na een gemiste verbinding niet zelf opnieuw
        tap("Home", exact=True, last=True)
        if seen("Retry", True): tap("Retry", exact=True); time.sleep(12)
        tap("Apps", exact=True, last=True)
        if seen("Discover apps", True): tap("Discover apps", exact=True)
        until("apps", 60, lambda: any(a in x.lower() for x in texts() for a in ("immich", "portainer", "jellyfin"))); time.sleep(12)   # niet alles past op het scherm
    for _ in range(6): APPS.update(x for x in texts() if any(a in x.lower() for a in ("portainer", "jellyfin", "sonarr", "immich", "kuma"))); swipe()
    print("apps:", sorted(APPS)); assert len(APPS) >= 4
    for _ in range(3): key(3)
    time.sleep(3)
@step("Bijwerken", must=True, running=False)   # Android stopt een app die wordt bijgewerkt
def _():
    code = lambda: re.findall(r"versionCode=(\d+)", sh(f"dumpsys package {PKG}"))[0]; old = code(); o = adb("install", "-r", NEW); print(o.strip()[-80:]); assert "Success" in o, o; print("versie:", version(), code()); assert int(code()) >= int(old)
@step("Nog steeds ingelogd, server en apps zijn er nog", must=True)
def _():
    start(); wait("Online", 90, True); shot("nieuw-home"); l = texts(); assert "Thuisserver" in l, l[:30]; tab("Apps"); time.sleep(8); until("zoeken klaar", 120, lambda: not seen("Searching…")); top(); shot("nieuw-apps"); n = set()
    for _ in range(9): n.update(x.lower() for x in texts()); swipe(frac=0.4)
    j = " | ".join(n); miss = [a for a in ("portainer", "jellyfin", "sonarr", "immich", "uptime kuma") if a not in j]; assert not miss, miss
    for a in ("jellyfin", "sonarr", "uptime kuma"): assert sum(x == a for x in n) == 1, f"{a} staat dubbel"
@step("Eén server en de sleutel wordt nog vertrouwd")
def _(): more("Servers"); l = [x for x in texts() if x == f"sjef@{HOST}"]; assert len(l) == 1, l; more("Settings"); scroll_to("Trusted servers"); shot("nieuw-vertrouwd")
@step("Terminal en beheerdersrechten werken meteen")
def _():
    page("Terminal"); wait("Terminal keyboard input", 20); time.sleep(4); type_text("echo na-update > na.txt"); key(66); until("na.txt", 20, lambda: server("cat /home/sjef/na.txt 2>/dev/null")); hide_keyboard(); tap("Back", exact=True); page("Services"); wait("running", 40); edit("Search services", "demo-app"); time.sleep(1); old = server("systemctl show demo-app -p ExecMainStartTimestampMonotonic --value"); press(beside("demo-app", "Restart", True)); until("herstart", 40, lambda: server("systemctl show demo-app -p ExecMainStartTimestampMonotonic --value") not in (old, "0"))
finish()
