#!/usr/bin/env bash
# Zet verkleinde schermfoto's in het testlog (base64), zodat ze ook zonder download van het artifact te bekijken zijn.
set -eu
dir="$1"; tmp=$(mktemp -d); python3 -c 'import PIL' 2>/dev/null || pip install -q pillow
python3 - "$dir" "$tmp" <<'PY'
import sys,glob,os
from PIL import Image
def xwd(f):   # beeld van Xvfb (-fbdir)
    import struct; b=open(f,"rb").read(); h=struct.unpack(">25I",b[:100]); return Image.frombytes("RGB",(h[4],h[5]),b[h[0]+h[19]*12:],"raw","BGRX",h[12])
for f in sorted(glob.glob(sys.argv[1]+"/*.png")+glob.glob(sys.argv[1]+"/*.xwd")):
    try: im=xwd(f) if f.endswith(".xwd") else Image.open(f).convert("RGB")
    except Exception as e: print("overgeslagen", f, e); continue
    m=int(os.environ.get("SHOT_MAX","1000")); im.thumbnail((m,m)); im.save(sys.argv[2]+"/"+os.path.basename(f)[:-4]+".webp",quality=62)
PY
cp "$dir"/*.xml "$tmp"/ 2>/dev/null && gzip -q "$tmp"/*.xml || true   # schermopbouw van mislukte stappen
tar -C "$tmp" -cf - . | base64 -w 4000 | sed 's/^/SHOTDATA /'
