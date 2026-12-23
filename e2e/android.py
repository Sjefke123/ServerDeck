"""Bedient ServerDeck op een emulator (adb + uiautomator), kijkt op de testserver zelf of iets echt gebeurd is en maakt van elk scherm een foto.
Een mislukte stap stopt de rest niet; aan het eind volgt een overzicht en een foutcode."""
import json, os, re, subprocess, sys, time, xml.etree.ElementTree as ET

PKG = "nl.serverhub.app"; OUT = os.environ.get("E2E_OUT", "shots"); PW = os.environ["E2E_PASSWORD"]; HOST = "10.0.2.2"   # zo heet deze machine binnen de emulator
os.makedirs(OUT, exist_ok=True)
results = []; count = 0; W, H = 1080, 2400

# ---------- telefoon en server ----------
def adb(*a, timeout=90, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
    return r.stdout if binary else r.stdout.decode("utf-8", "replace")
def sh(cmd, **k): return adb("shell", cmd, **k)
def server(cmd, timeout=60):
    """Opdracht op de testserver, als beheerder."""
    r = subprocess.run(["sudo", "bash", "-c", cmd], capture_output=True, timeout=timeout); return (r.stdout + r.stderr).decode("utf-8", "replace").strip()
def until(what, secs, f):
    """Wacht tot [f] iets waars teruggeeft."""
    t = time.time(); v = None
    while time.time() - t < secs:
        v = f()
        if v: return v
        time.sleep(0.8)
    raise AssertionError(f"duurde te lang: {what} (laatste: {str(v)[:200]})")

def shot(name):
    global count; count += 1
    with open(f"{OUT}/{count:02d}-{name}.png", "wb") as f: f.write(adb("exec-out", "screencap", "-p", binary=True))

# ---------- wat staat er op het scherm ----------
def nodes(windows=False):
    for _ in range(5):
        x = adb("exec-out", f"rm -f /sdcard/ui.xml; uiautomator dump {'--windows ' if windows else ''}/sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml")
        try: root = ET.fromstring(x[x.index("<?xml"):])
        except Exception: time.sleep(0.6); continue
        out = []
        for e in root.iter("node"):
            b = list(map(int, re.findall(r"-?\d+", e.get("bounds", "[0,0][0,0]"))))
            out.append(dict(text=e.get("text", ""), desc=e.get("content-desc", ""), cls=e.get("class", ""), b=b, x=(b[0]+b[2])//2, y=(b[1]+b[3])//2, on=e.get("enabled") == "true", pkg=e.get("package", ""), sel=e.get("checked") == "true"))
        return out
    return []
def texts(l=None): return [x["text"] or x["desc"] for x in (nodes() if l is None else l) if x["text"] or x["desc"]]
def match(n, want, exact):
    for v in (n["text"], n["desc"]):
        if v and ((v == want) if exact else (want.lower() in v.lower())): return True
    return False
def pick(l, want, exact=False, last=False):
    m = [x for x in l if match(x, want, exact) and x["b"][3] > x["b"][1] and x["b"][2] > x["b"][0]]
    return (m[-1] if last else m[0]) if m else None
def find(want, exact=False, last=False): return pick(nodes(), want, exact, last)
def seen(want, exact=False): return find(want, exact) is not None
def wait(want, secs=20, exact=False, last=False):
    """[want]: tekst, of een lijst waarvan er één moet verschijnen."""
    w = [want] if isinstance(want, str) else want; t = time.time(); l = []
    while True:
        l = nodes()
        for x in w:
            f = pick(l, x, exact, last)
            if f: f["want"] = x; return f
        if time.time() - t > secs: raise AssertionError(f"niet gevonden: {want!r}; zichtbaar: {[s[:46] for s in texts(l)][:45]}")
        time.sleep(0.5)
def gone(want, secs=20, exact=False): until(f"{want!r} verdwijnt", secs, lambda: not seen(want, exact))

# ---------- bedienen ----------
def press(n, pause=0.8): sh(f"input tap {n['x']} {n['y']}"); time.sleep(pause)
def tap(want, secs=15, exact=False, last=False, pause=0.8): f = wait(want, secs, exact, last); press(f, pause); return f
def tap_until(want, expect, tries=3, secs=12, exact=False):
    """Tikt opnieuw als er niets gebeurt (het scherm kan net verschuiven, bv. door het toetsenbord)."""
    for i in range(tries):
        f = find(want, exact)
        if f: press(f)
        try: return wait(expect, secs)
        except AssertionError:
            if i == tries - 1: raise
def size():
    global W, H
    m = re.findall(r"(\d+)x(\d+)", sh("wm size")); W, H = map(int, m[-1])
def swipe(up=True, frac=0.45, x=None):
    x = x or W//2; a, b = (int(H*0.74), int(H*(0.74-frac))) if up else (int(H*0.3), int(H*(0.3+frac)))
    sh(f"input swipe {x} {a} {x} {b} 380"); time.sleep(0.6)
def top():
    for _ in range(3): swipe(False, 0.6)
def scroll_to(want, tries=12, exact=False, low=0.86):
    y = None
    for _ in range(tries):
        f = find(want, exact)
        if f and H*0.06 < f["y"] < H*(0.96 if f["y"] == y else low): return f   # onderaan de pagina kan hij niet hoger
        y = f and f["y"]; swipe(frac=0.35)
    raise AssertionError(f"niet gevonden na scrollen: {want!r}; zichtbaar: {[s[:46] for s in texts()][:45]}")
def beside(want, button, exact=False, secs=12):
    """De knop [button] op dezelfde regel als [want]."""
    t = time.time()
    while True:
        l = nodes(); r = [x for x in l if match(x, want, exact) and x["b"][3] > x["b"][1]]   # de tekst kan ook in het zoekveld staan
        m = [(abs(x["y"] - q["y"]), i, x) for q in r for i, x in enumerate(l) if match(x, button, True) and abs(x["y"] - q["y"]) < H*0.045]
        if m: return min(m)[2]
        if time.time() - t > secs: raise AssertionError((f"geen {button!r} naast {want!r}" if r else f"{want!r} niet gevonden") + f"; zichtbaar: {[s[:46] for s in texts(l)][:45]}")
        time.sleep(0.6)
def content(want, secs=20):
    """[want] in de pagina zelf, niet de tab onderaan met dezelfde naam."""
    t = time.time()
    while True:
        l = nodes(); m = [x for x in l if match(x, want, True) and x["y"] < H*0.86]
        if m: return m[0]
        if time.time() - t > secs: raise AssertionError(f"niet op de pagina: {want!r}; zichtbaar: {[s[:46] for s in texts(l)][:45]}")
        time.sleep(0.5)
def slide_to(want, near, tries=14):
    """Schuift de rij waar [near] in staat zijwaarts tot [want] goed in beeld is."""
    y = None
    for i in range(tries):
        l = nodes(); f = pick(l, want, True)
        if f and W*0.08 < f["x"] < W*0.9: return f
        y = y or (f or pick(l, near, True) or pick(l, near))["y"]; left = f["x"] <= W*0.08 if f else i >= tries // 2;   # eerst naar het einde zoeken, dan terug
        a, b = (0.25, 0.8) if left else (0.8, 0.25)
        sh(f"input swipe {int(W*a)} {y} {int(W*b)} {y} 350"); time.sleep(0.7)
    raise AssertionError(f"{want!r} niet gevonden naast {near!r}; zichtbaar: {[s[:46] for s in texts()][:45]}")
def type_text(s): sh("input text '" + s.replace("'", "").replace(" ", "%s") + "'"); time.sleep(0.4)
def key(*codes): sh("input keyevent " + " ".join(map(str, codes))); time.sleep(0.4)
def back(): key(4); time.sleep(0.5)
def keyboard():
    o = sh("dumpsys input_method"); return "mInputShown=true" in o or bool(re.search(r"mImeWindowVis=(0x)?[1-9]", o))
def hide_keyboard():
    for _ in range(3):
        if not keyboard(): return
        back(); time.sleep(0.5)
def field(label):
    """Het invoerveld met deze naam; 'all' is alle tekst die erin staat."""
    l = nodes(); a = next((x for x in l if x["desc"] == label), None)
    if not a: return None
    i = [x for x in l if x is not a and a["b"][0] - 12 <= x["x"] <= a["b"][2] + 12 and a["b"][1] - 12 <= x["y"] <= a["b"][3] + 12]   # het tekstvak zelf is een paar punten groter
    a["all"] = [x["text"] for x in [a, *i] if x["text"]]; return a
def edit(label, value, secret=False):
    """Vult een invoerveld en controleert dat het er echt staat."""
    f = None
    for _ in range(8):
        f = field(label)
        if f and H*0.06 < f["y"] < H*0.9: break
        swipe(frac=0.3)
    assert f, f"veld {label!r} niet gevonden; zichtbaar: {texts()[:40]}"
    press(f, 0.6)
    if f["all"]: sh("input keycombination 113 29"); key(67)
    type_text(value); hide_keyboard()
    if not secret:
        g = field(label); assert g and value in g["all"], f"veld {label!r} bevat {g and g['all']!r} in plaats van {value!r}"

def start(): return sh(f"am start -W -n {PKG}/nl.serverhub.app.MainActivity")
def alive():
    if not sh(f"pidof {PKG}").strip(): raise AssertionError("de app is gestopt (vastgelopen?)")
def tab(name):
    """Naar een hoofdtab. Zit er een scherm of venster overheen, dan eerst terug."""
    for _ in range(6):
        l = [x for x in nodes() if (x["text"] == name and (x["y"] > H*0.86 or x["x"] < W*0.12)) or (x["desc"] == name and W > H and x["x"] < W*0.12)]   # liggend staan er alleen pictogrammen
        if l: press(l[-1], 1.2); return
        if not any(x["pkg"] == PKG for x in nodes()): start()
        else: back()
    raise AssertionError(f"tab {name!r} niet bereikbaar; zichtbaar: {texts()[:40]}")
def page(name): tab("Server"); top(); press(scroll_to(name, exact=True)); time.sleep(1.5)
def more(name): tab("More"); press(scroll_to(name, exact=True)); time.sleep(1.2)
def toast(want, secs=30): return wait(want, secs)
def download(name): return sh(f"cat '/sdcard/Download/{name}' 2>/dev/null")

def step(name, must=False, running=True):
    def deco(fn):
        t = time.time()
        try: fn(); running and alive(); results.append((name, "OK", f"{time.time()-t:.0f}s")); print(f"[OK]   {name} ({time.time()-t:.0f}s)", flush=True)
        except Exception as e:
            m = f"{type(e).__name__ if not isinstance(e, AssertionError) else ''} {e}".strip().replace(PW, "***")[:1500]; results.append((name, "FOUT", m)); print(f"[FOUT] {name}: {m}", flush=True)
            try:
                f = re.sub(r"\W+", "-", name)[:40]; shot("FOUT-" + f); open(f"{OUT}/{count:02d}-FOUT-{f}.xml", "w").write(adb("exec-out", "uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml"))
            except Exception: pass
            log = [x for x in adb("logcat", "-d", "-v", "time", "-t", "3000").splitlines() if ("serverhub" in x.lower() or "ServerDeck" in x or "Exception" in x) and " D/" not in x]
            print("   logboek:", *[x[:260].replace(PW, "***") for x in log[-12:]], sep="\n   ", flush=True)
            if must: print("Zonder deze stap heeft de rest geen zin."); finish()
        return fn
    return deco

def prepare():
    size(); sh("settings put global window_animation_scale 0; settings put global transition_animation_scale 0; settings put global animator_duration_scale 0; settings put system screen_off_timeout 1800000; svc power stayon true")
    adb("logcat", "-c"); adb("logcat", "-G", "8M"); sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")

def login(name="Thuisserver", user="sjef"):
    """Eerste start tot en met de Home-pagina."""
    start(); wait(["Choose your style", "Connect your server"], 60)
    if seen("is ready"): tap("Later", exact=True)
    if seen("Continue", True): tap("Continue", exact=True); wait("Connect your server", 15)
    connect(name, user)
def connect(name, user, port="2223", pw=None):
    """Vult het inlogscherm in en drukt op Connect; vertrouwt de sleutel als daarom gevraagd wordt."""
    edit("Address", HOST); edit("SSH port", port); edit("User name", user); edit("Password", pw or PW, secret=True); edit("Name (optional)", name)
    done = ["Is this your server?", "Online", "failed", "not accept"]; r = tap_until("Connect", [*done, "Connecting to"], exact=True)
    if r["want"] == "Connecting to": r = wait(done, 40)
    if r["want"] == done[0]: assert "ssh_host_" in " ".join(texts()), texts()[:20]; shot("sleutel"); tap("Yes, connect", exact=True)

def finish():
    log = adb("logcat", "-d", "-v", "time", timeout=180); open(f"{OUT}/logcat.txt", "w").write(log)
    i = log.find("FATAL EXCEPTION"); crash = i >= 0 and PKG in log[i:i+3000]; anr = f"ANR in {PKG}" in log
    results.append(("Niet vastgelopen", "FOUT" if crash or anr else "OK", (log[i:i+3500] if crash else "ANR: " + log[log.find("ANR in"):][:1500]) if crash or anr else ""))
    print("\n===== OVERZICHT ====="); [print(f"{r[1]:5} {r[0]}  {r[2][:400]}") for r in results]
    bad = [r for r in results if r[1] != "OK"]; print(f"\n{len(results)-len(bad)} goed, {len(bad)} fout"); sys.exit(1 if bad else 0)
