#!/usr/bin/env python3
"""Bedient de ServerDeck-app op een emulator (adb + uiautomator) en maakt van elk scherm een foto.
Een mislukte stap stopt de rest niet; aan het eind volgt een overzicht en een foutcode."""
import os, re, subprocess, sys, time, xml.etree.ElementTree as ET

PKG = os.environ.get("E2E_PACKAGE", "nl.serverhub.app"); OUT = os.environ.get("E2E_OUT", "shots"); PW = os.environ["E2E_PASSWORD"]
os.makedirs(OUT, exist_ok=True)
results = []; n = 0

def adb(*a, timeout=60, binary=False):
    r = subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
    return r.stdout if binary else r.stdout.decode("utf-8", "replace")
def sh(cmd, **k): return adb("shell", cmd, **k)

def shot(name):
    global n; n += 1
    with open(f"{OUT}/{n:02d}-{name}.png", "wb") as f: f.write(adb("exec-out", "screencap", "-p", binary=True))

def nodes():
    for _ in range(4):
        sh("rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml >/dev/null 2>&1")
        x = adb("exec-out", "cat", "/sdcard/ui.xml")
        try: root = ET.fromstring(x[x.index("<?xml"):])
        except Exception: time.sleep(0.7); continue
        out = []
        for e in root.iter("node"):
            b = list(map(int, re.findall(r"-?\d+", e.get("bounds", "[0,0][0,0]"))))
            out.append(dict(text=e.get("text", ""), desc=e.get("content-desc", ""), cls=e.get("class", ""), b=b, x=(b[0]+b[2])//2, y=(b[1]+b[3])//2, enabled=e.get("enabled") == "true", pkg=e.get("package", ""), scroll=e.get("scrollable") == "true"))
        return out
    return []

def match(nd, want, exact):
    for v in (nd["text"], nd["desc"]):
        if v and ((v == want) if exact else (want.lower() in v.lower())): return True
    return False
def find(want, exact=False, last=False):
    m = [x for x in nodes() if match(x, want, exact) and x["b"][3] > x["b"][1]]
    return (m[-1] if last else m[0]) if m else None
def wait(want, secs=20, exact=False):
    t = time.time()
    while time.time() - t < secs:
        f = find(want, exact)
        if f: return f
        time.sleep(0.6)
    raise AssertionError(f"niet gevonden: {want!r}; zichtbaar: {[ (x['text'] or x['desc'])[:40] for x in nodes() if x['text'] or x['desc']][:40]}")
def tap(want, secs=15, exact=False, last=False):
    wait(want, secs, exact); f = find(want, exact, last) or wait(want, 5, exact)
    sh(f"input tap {f['x']} {f['y']}"); time.sleep(0.9)
W, H = 1080, 2400
def size():
    global W, H
    m = re.findall(r"(\d+)x(\d+)", sh("wm size")); W, H = map(int, m[-1])
def swipe(up=True, frac=0.45):
    a, b = (int(H*0.72), int(H*(0.72-frac))) if up else (int(H*0.3), int(H*(0.3+frac)))
    sh(f"input swipe {W//2} {a} {W//2} {b} 350"); time.sleep(0.7)
def scroll_to(want, tries=12, exact=False):
    for _ in range(tries):
        f = find(want, exact)
        if f and f["y"] < H*0.9: return f
        swipe()
    raise AssertionError(f"niet gevonden na scrollen: {want!r}")
def type_text(s):
    sh("input text '" + s.replace(" ", "%s").replace("'", "") + "'"); time.sleep(0.4)
def keyboard():
    o = sh("dumpsys input_method"); return "mInputShown=true" in o or bool(re.search(r"mImeWindowVis=(0x)?[1-9]", o))
def hide_keyboard():
    for _ in range(3):
        if not keyboard(): return
        sh("input keyevent 4"); time.sleep(1.0)
def tap_until(want, expect, tries=4, secs=12, exact=False):
    """Tikt opnieuw als er niets gebeurt (het scherm kan net verschuiven, bv. door het toetsenbord)."""
    for _ in range(tries):
        f = find(want, exact)
        if f: sh(f"input tap {f['x']} {f['y']}")
        t = time.time()
        while time.time() - t < secs:
            time.sleep(0.8); vis = nodes()
            for e in expect:
                if any(match(x, e, False) for x in vis): return e
    raise AssertionError(f"{want!r} aangetikt, maar geen van {expect} verscheen; zichtbaar: {[(x['text'] or x['desc'])[:60] for x in nodes() if x['text'] or x['desc']][:30]}")
def field(label, value, clear=0):
    f = scroll_to(label); sh(f"input tap {f['x']} {f['y']+8}"); time.sleep(0.5)
    if clear: sh("input keyevent 123; " + "; ".join(["input keyevent 67"]*clear))
    type_text(value); hide_keyboard()
def back(): sh("input keyevent 4"); time.sleep(0.9)
def alive():
    if not sh(f"pidof {PKG}").strip(): raise AssertionError("app is gestopt (crash?)")

def step(name):
    def deco(fn):
        t = time.time()
        try: fn(); alive(); results.append((name, "OK", f"{time.time()-t:.0f}s")); print(f"[OK]   {name}", flush=True)
        except Exception as e:
            results.append((name, "FOUT", str(e)[:600])); print(f"[FOUT] {name}: {str(e)[:600]}", flush=True)
            try: shot("FOUT-" + re.sub(r"\W+", "-", name)[:40])
            except Exception: pass
        return fn
    return deco

def bottom(tab): tap(tab, exact=True, last=True); time.sleep(1.2)
def main_tab(tab):
    for _ in range(4):
        if find(tab, True): break
        back()
    bottom(tab)
