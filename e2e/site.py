#!/usr/bin/env python3
"""Testwebsite voor de emulatortest: downloads (gewoon en door de pagina zelf gemaakt), een inlogvenster (HTTP Basic), een cookie en een invoerveld onderaan.
Gebruik: site.py <adres> <poort> <titel>   (wachtwoord voor /geheim staat in SITE_PASSWORD)"""
import base64, http.server, os, sys

HOST, PORT, TITLE = sys.argv[1], int(sys.argv[2]), sys.argv[3]
SECRET = "Basic " + base64.b64encode(f"sjef:{os.environ['SITE_PASSWORD']}".encode()).decode()
PAGE = """<!doctype html><html><head><meta name=viewport content="width=device-width,initial-scale=1"><title>{t}</title>
<style>body{{font:17px sans-serif;margin:20px;background:#10201a;color:#e8f5ee}}a,button{{display:block;margin:14px 0;padding:14px;background:#0f7a55;color:#fff;border:0;border-radius:10px;font-size:17px;text-decoration:none}}input{{width:90%;padding:12px;font-size:17px}}</style></head>
<body><h1>{t}</h1><p id=n>Bezoek ?</p><a href="/rapport.txt">Rapport downloaden</a><button onclick="maak()">Export maken</button><a href="/geheim">Geheime pagina</a><div style="height:700px"></div><input id=o aria-label="Onderste veld" placeholder="Onderste veld">
<script>var b=1+Number((document.cookie.match(/bezoek=(\\d+)/)||[0,0])[1]);document.cookie='bezoek='+b+';max-age=999999;path=/';document.getElementById('n').textContent='Bezoek '+b;
function maak(){{var a=document.createElement('a');a.href=URL.createObjectURL(new Blob([JSON.stringify({{gelukt:true}})],{{type:'application/json'}}));a.download='export.json';document.body.appendChild(a);a.click()}}</script></body></html>"""

class Handler(http.server.BaseHTTPRequestHandler):
    def send(self, code, body, kind="text/html; charset=utf-8", **headers):
        self.send_response(code); self.send_header("Content-Type", kind); self.send_header("Content-Length", str(len(body)))
        for k, v in headers.items(): self.send_header(k.replace("_", "-"), v)
        self.end_headers(); self.wfile.write(body)
    def do_GET(self):
        if self.path == "/rapport.txt": self.send(200, f"rapport van {TITLE}\n".encode(), "application/octet-stream", Content_Disposition='attachment; filename="rapport.txt"')
        elif self.path == "/geheim":
            if self.headers.get("Authorization") == SECRET: self.send(200, b"<title>Geheim</title><h1>Achter het slot</h1>")
            else: self.send(401, b"<h1>Geen toegang</h1>", WWW_Authenticate='Basic realm="Testsite"')
        elif self.path == "/": self.send(200, PAGE.format(t=TITLE).encode())
        else: self.send(404, b"<h1>Niet gevonden</h1>")
    do_HEAD = do_GET
    def log_message(self, f, *a): print(f"{self.client_address[0]} {f % a}", flush=True)

http.server.ThreadingHTTPServer((HOST, PORT), Handler).serve_forever()
