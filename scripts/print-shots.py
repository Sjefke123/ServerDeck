"""Zet verkleinde schermfoto's in het testlog (base64), zodat ze ook zonder download van het artifact te bekijken zijn. Gebruik: print-shots.py <map>"""
import base64, glob, gzip, io, os, site, struct, subprocess, sys, tarfile
try: from PIL import Image
except ImportError:
    if subprocess.run([sys.executable, "-m", "pip", "install", "-q", "pillow"], capture_output=True).returncode: subprocess.run([sys.executable, "-m", "pip", "install", "-q", "--break-system-packages", "pillow"])
    sys.path.append(site.getusersitepackages())   # die map bestond bij het opstarten misschien nog niet
    from PIL import Image

def load(f):
    if f.endswith(".png"): return Image.open(f).convert("RGB")
    b = open(f, "rb").read(); h = struct.unpack(">25I", b[:100])   # beeld van Xvfb (-fbdir)
    return Image.frombytes("RGB", (h[4], h[5]), b[h[0] + h[19]*12:], "raw", "BGRX", h[12])

out = io.BytesIO(); tar = tarfile.open(fileobj=out, mode="w"); size = int(os.environ.get("SHOT_MAX", "1000"))
def add(name, data): i = tarfile.TarInfo(name); i.size = len(data); tar.addfile(i, io.BytesIO(data))
for f in sorted(sum((glob.glob(f"{sys.argv[1]}/*.{e}") for e in ("png", "xwd", "xml")), [])):
    name = os.path.splitext(os.path.basename(f))[0]
    if f.endswith(".xml"): add(name + ".xml.gz", gzip.compress(open(f, "rb").read())); continue   # schermopbouw van een mislukte stap
    try: im = load(f)
    except Exception as e: print("overgeslagen", f, e); continue
    im.thumbnail((size, size)); b = io.BytesIO(); im.save(b, "WEBP", quality=62); add(name + ".webp", b.getvalue())
tar.close(); s = base64.b64encode(out.getvalue()).decode()
for i in range(0, len(s), 4000): print("SHOTDATA", s[i:i+4000])
