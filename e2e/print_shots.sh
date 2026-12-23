#!/usr/bin/env bash
# Zet verkleinde schermfoto's in het testlog (base64), zodat ze ook zonder download van het artifact te bekijken zijn.
set -eu
dir="$1"; tmp=$(mktemp -d); python3 -c 'import PIL' 2>/dev/null || pip install -q pillow
python3 - "$dir" "$tmp" <<'PY'
import sys,glob,os
from PIL import Image
for f in sorted(glob.glob(sys.argv[1]+"/*.png")):
    try: im=Image.open(f).convert("RGB")
    except Exception as e: print("overgeslagen", f, e); continue
    m=int(os.environ.get("SHOT_MAX","1000")); im.thumbnail((m,m)); im.save(sys.argv[2]+"/"+os.path.basename(f)[:-4]+".webp",quality=62)
PY
tar -C "$tmp" -cf - . | base64 -w 4000 | sed 's/^/SHOTDATA /'
