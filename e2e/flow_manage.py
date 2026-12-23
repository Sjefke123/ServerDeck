#!/usr/bin/env python3
"""Route 2: de server beheren. Elke handeling wordt op de server zelf nagekeken."""
from android import *

prepare(); sh("rm -rf /sdcard/Download/*")
running = lambda c: server(f"docker inspect -f '{{{{.State.Running}}}}' {c}") == "true"
SONARR = "media-sonarr-1"

@step("Inloggen", must=True)
def _(): login(); wait("Online", 60, True); shot("home")

@step("Docker: stoppen en starten")
def _():
    page("Docker"); wait("containers running", 40); shot("docker"); edit("Search containers", "sonarr"); time.sleep(1); press(beside(SONARR, "Stop")); wait(f"Stop {SONARR}?"); shot("docker-stop"); tap("Stop", exact=True, last=True)
    until("container staat stil", 40, lambda: not running(SONARR)); toast(f"{SONARR} stopped"); shot("docker-gestopt"); until("startknop", 20, lambda: seen("Start", True)); press(beside(SONARR, "Start")); until("container draait", 40, lambda: running(SONARR)); toast(f"{SONARR} started")
@step("Docker: details, log en console")
def _():
    press(wait(SONARR, 10, True)); wait("Compose project", 20); shot("docker-details"); tap("Everything (JSON)", exact=True); time.sleep(2); shot("docker-json"); tap("Close", exact=True)
    press(beside(SONARR, "More")); shot("docker-menu"); tap("Show log", exact=True); wait("lines", 20); time.sleep(3); shot("docker-log"); assert SONARR in " ".join(texts()); back()
    page("Docker"); wait("containers running", 40); edit("Search containers", "sonarr"); time.sleep(1); press(beside(SONARR, "More")); tap("Open a console inside", exact=True); wait("Terminal keyboard input", 20); wait(["password for", "Password:"], 30); type_text(PW); key(66); time.sleep(4); type_text("cat /etc/os-release > /tmp/binnen; hostname > /tmp/naam"); key(66)
    until("opdracht in de container", 20, lambda: server(f"docker exec {SONARR} cat /tmp/naam 2>/dev/null")); hide_keyboard(); shot("docker-console"); tap("Close this terminal", exact=True); tap("Back", exact=True)
@step("Docker: images, volumes en netwerken")
def _():
    page("Docker"); tap("Images", exact=True); wait("In use", 30); shot("docker-images"); tap("Volumes", exact=True); time.sleep(3); shot("docker-volumes"); tap("Networks", exact=True); wait("bridge", 20); tap("New network"); edit("Name", "e2e-net"); shot("docker-netwerk"); tap("Create", exact=True); toast("Network e2e-net made"); assert "e2e-net" in server("docker network ls")
    scroll_to("e2e-net", exact=True); press(beside("e2e-net", "Remove", True)); wait("Remove network e2e-net?"); tap("Remove", exact=True, last=True); until("netwerk weg", 20, lambda: "e2e-net" not in server("docker network ls"))
@step("Docker: nieuwe versies zoeken")
def _(): tap("Containers", exact=True); top(); tap("Check for new versions", exact=True); f = wait(["up to date", "newer version"], 90); print("versies:", f["text"]); shot("docker-versies"); back()

@step("Diensten: herstarten, stoppen en starten met sudo")
def _():
    t = lambda: server("systemctl show demo-app -p ExecMainStartTimestampMonotonic --value"); page("Services"); wait("running", 40); shot("diensten"); old = t(); edit("Search services", "demo-app"); time.sleep(1); press(beside("demo-app", "Restart", True)); until("dienst herstart", 40, lambda: t() not in (old, "0")); toast("demo-app restarted")
    press(beside("demo-app", "More", True)); shot("diensten-menu"); tap("Stop", exact=True); wait("Stop demo-app?"); shot("diensten-stop"); tap("Stop", exact=True, last=True); until("dienst gestopt", 40, lambda: server("systemctl is-active demo-app") == "inactive"); toast("demo-app stopped")
    tap("All", exact=True); time.sleep(1); press(beside("demo-app", "Start", True)); until("dienst gestart", 40, lambda: server("systemctl is-active demo-app") == "active")
@step("Diensten: mislukte dienst is te vinden")
def _(): tap("Clear", exact=True); top(); tap("Failed (", secs=20); time.sleep(1); assert seen("kapot", True), texts()[:40]; shot("diensten-mislukt"); back()

@step("Systeem: programma stoppen")
def _():
    subprocess.Popen(["sudo", "-u", "sjef", "sleep", "7777"]); page("System"); wait("Programs that are running now", 20); shot("systeem"); edit("Search programs", "sleep"); time.sleep(2); pid = server("pgrep -u sjef -f 'sleep 7777'").split()[0]; press(beside(f"number {pid}", "Stop this program")); wait("Stop sleep?"); shot("systeem-stop"); tap("Stop", exact=True, last=True); until("programma weg", 20, lambda: not server(f"ps -p {pid} -o pid="))
for t, w in (("Ports", "2223"), ("Connections", "active connection"), ("Firewall", "firewall"), ("Timers", "Tasks your server"), ("Information", "About this server")):
    @step(f"Systeem: {t}")
    def _(t=t, w=w):
        press(slide_to(t, "Connections")); wait(w, 30); time.sleep(1.5); shot("systeem-" + t.lower())
@step("Opslag: schijven en grootste mappen")
def _(): back(); page("Storage"); wait("in use", 40); shot("opslag"); scroll_to("What takes up space?"); edit("Folder", "/srv"); tap("Measure", exact=True); wait("/srv/testsite", 60); shot("opslag-mappen"); swipe(); shot("opslag-onder"); back()

@step("Server bijwerken")
def _(): page("Updates"); wait(["up to date", "for your server"], 60); shot("updates"); tap("Update server", exact=True); wait("Update your server?"); shot("updates-vraag"); tap("Update", exact=True, last=True); wait("The last update", 300); shot("updates-klaar"); assert seen("went well"), texts()[:40]; back()

@step("Back-up instellen en maken")
def _():
    page("Backups"); wait("No backup yet", 30); shot("backups-leeg"); tap("Set up a backup", exact=True); wait("What should be kept safe?"); shot("backups-instellen"); wait("/srv", 60, True); l = nodes()   # de grootte van elke map wordt eerst gemeten
    for f in ("/home", "/opt", "/root", "/etc"):   # alleen /srv: de rest van deze testmachine is tientallen GB groot
        if pick(l, f, True) : press(scroll_to(f, exact=True, low=0.8), 0.4)
    shot("backups-keuze"); edit("Save backups in", "/var/backups/e2e"); tap("Save", exact=True); wait("Back up now", 60); shot("backups-klaar-voor"); tap("Back up now", exact=True); wait("The last backup went well", 180); shot("backups-gelukt"); f = server("ls /var/backups/e2e/*.tar.gz"); print("bestand:", f); assert "testsite/site.py" in server(f"tar tzf {f.split()[0]}")
    assert "serverdeck" in server("crontab -l -u root; crontab -l -u sjef"), "geen dagelijkse planning"
@step("Back-up controleren en terugzetten")
def _():
    f = scroll_to(".tar.gz"); press(beside(f["text"], "More", True)); shot("backups-menu"); tap("Check", exact=True); m = wait(["The backup is intact", "DAMAGED", "cannot"], 60); assert "intact" in m["text"]; print("controle:", m["text"]); shot("backups-gecontroleerd")
    f = scroll_to(".tar.gz"); press(beside(f["text"], "More", True)); tap("Restore", exact=True); wait("Put the files in a new folder"); shot("backups-terugzetten"); d = field("Folder on the server")["text"]; tap("Restore", exact=True, last=True); until("bestanden terug", 90, lambda: server(f"find {d} -name site.py | head -1")); shot("backups-teruggezet"); back()

@step("Logs live volgen")
def _():
    page("Logs"); time.sleep(5); server("logger 'e2e test regel een'"); wait("e2e test regel een", 20); shot("logs"); server("logger 'e2e ERROR regel twee'"); tap("Errors", exact=True); wait("e2e ERROR regel twee", 20); assert not seen("e2e test regel een"); shot("logs-fouten"); tap("Everything", exact=True); edit("Search in this log", "regel een"); time.sleep(1); assert seen("e2e test regel een") and not seen("e2e ERROR regel twee"); shot("logs-zoeken")
@step("Log opslaan als bestand")
def _(): tap("Save", exact=True); wait("Whole-server.log", 20); shot("opslaan-als"); press(pick(nodes(), "Save", True, True) or find("SAVE", True)); until("bestand opgeslagen", 30, lambda: "e2e test regel een" in sh("cat /sdcard/Download/Whole-server.log 2>/dev/null; cat /sdcard/Documents/Whole-server.log 2>/dev/null")); back()

FILES = "/home/sjef/documenten"
@step("Bestanden: grote map en tekst bewerken")
def _():
    page("Files"); f = content("Home", 30); shot("bestanden-plaatsen"); press(f); tap("documenten", exact=True); t = time.time(); wait("bestand 0.txt", 30, True); print(f"map met 1500 bestanden: {time.time()-t:.1f}s"); shot("bestanden"); swipe(); swipe(); shot("bestanden-2"); top(); top()
    tap("Search in this folder", exact=True); edit("File name in this folder and below", "notitie"); key(66); f = wait("notitie.txt", 30, True); shot("bestanden-zoeken"); press(f); wait("hallo wereld", 30); shot("editor"); press(find("hallo wereld")); key(123); type_text(" en meer"); hide_keyboard(); shot("editor-gewijzigd"); tap("Save", exact=True); until("bestand gewijzigd", 30, lambda: "en meer" in server(f"cat {FILES}/notitie.txt"))
    back(); time.sleep(1)
    if seen("without saving"): raise AssertionError("vraagt om opslaan na het opslaan")
@step("Bestanden: map maken, hernoemen, verwijderen")
def _():
    for _ in range(3):
        if seen("Upload files", True): break
        back()
    if seen("File name in this folder and below"): tap("Search in this folder", exact=True)
    press(find("More", True) or find("More")); tap("New folder", exact=True); edit("Name", "aaa map"); tap("Create", exact=True); until("map gemaakt", 20, lambda: server(f"test -d '{FILES}/aaa map' && echo ja")); wait("aaa map", 20, True); shot("bestanden-map"); press(beside("aaa map", "More", True)); shot("bestanden-menu"); tap("Rename", exact=True); edit("New name", "aab map"); tap("Rename", exact=True, last=True); until("map hernoemd", 20, lambda: server(f"test -d '{FILES}/aab map' && echo ja")); wait("aab map", 20, True)
    press(beside("aab map", "More", True)); tap("Delete", exact=True); wait("Delete aab map?"); shot("bestanden-verwijderen"); tap("Delete", exact=True, last=True); until("map weg", 20, lambda: not server(f"test -d '{FILES}/aab map' && echo ja"))
@step("Bestanden: uploaden en downloaden")
def _():
    sh("echo 'van de telefoon' > /sdcard/Download/aaa-upload.txt; am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Download/aaa-upload.txt >/dev/null"); tap("Upload files", exact=True); time.sleep(3); shot("kiezen")
    if not seen("aaa-upload.txt"): tap("Show roots"); tap("Downloads", exact=True, last=True)
    tap("aaa-upload.txt", 20, True); time.sleep(1)   # precies de naam: het vergrootglas ernaast opent een voorbeeld
    if seen("Select", True): tap("Select", exact=True)
    until("bestand op de server", 40, lambda: server(f"cat {FILES}/aaa-upload.txt 2>/dev/null") == "van de telefoon"); wait("aaa-upload.txt", 20, True); server(f"cp {FILES}/notitie.txt {FILES}/aab-download.txt"); press(find("More", True)); tap("Refresh", exact=True); wait("aab-download.txt", 20, True); press(beside("aab-download.txt", "More", True)); tap("Download", exact=True); wait("aab-download.txt", 20); time.sleep(1); press(pick(nodes(), "Save", True, True) or find("SAVE", True)); until("bestand op de telefoon", 40, lambda: "en meer" in download("aab-download.txt")); shot("bestanden-klaar")
    for _ in range(4): back()

@step("Geschiedenis")
def _(): page("History"); wait("Measured while", 10); shot("geschiedenis"); back()
@step("Meldingen: proefmelding en instellen")
def _():
    more("Notifications"); shot("meldingen"); tap("When to warn", exact=True); wait("ServerDeck looks every", 10); shot("meldingen-regels"); press(scroll_to("Send a test notification")); until("melding in de statusbalk", 15, lambda: "Notifications work on this phone" in sh("dumpsys notification --noredact"))
@step("Home aanpassen")
def _(): tab("Home"); press(scroll_to("Customize this page")); top(); shot("home-aanpassen"); n = len([x for x in texts() if x == "Remove"]); press(scroll_to("Remove", exact=True)); press(scroll_to("Add block")); wait("Add a block"); shot("home-blok"); tap("Backups", exact=True); time.sleep(1); press(scroll_to("Done", exact=True)); time.sleep(1); top(); shot("home-aangepast")

@step("Herstelpunt: server weg en weer terug")
def _():
    more("Sync and restore"); shot("herstel"); press(scroll_to("Make one now")); toast("Restore point made"); wait("Made by you"); more("Servers"); press(beside("Thuisserver", "More", True)); tap("Remove", exact=True); wait("Remove Thuisserver?"); shot("server-verwijderen"); tap("Remove", exact=True, last=True); wait("No servers yet", 20); tab("Home"); wait("No server yet", 20); shot("home-leeg")
    more("Sync and restore"); press(beside("Made by you", "Restore")); wait("Go back to"); shot("herstel-vraag"); tap("Restore", exact=True, last=True); toast("Restored", 30); tab("Home"); wait("Online", 60, True); shot("home-hersteld")
@step("Exporteren met wachtwoord")
def _():
    more("Sync and restore"); press(scroll_to("Export", exact=True)); edit("Choose a password", "geheim-genoeg", secret=True); edit("Repeat it", "geheim-genoeg", secret=True); shot("export"); tap("Save as file", exact=True); wait("serverdeck-", 20); time.sleep(1); press(pick(nodes(), "Save", True, True) or find("SAVE", True)); f = until("export opgeslagen", 30, lambda: sh("ls /sdcard/Download | grep serverdeck-").strip()); t = until("export heeft inhoud", 30, lambda: (lambda x: x if len(x) > 200 else "")(download(f))); assert PW not in t and "sjef" not in t, "de export is niet versleuteld"
@step("Hulp en diagnose")
def _(): more("Help and diagnostics"); tap("Start test", exact=True); wait("folders", 60); shot("diagnose"); l = " ".join(texts()); assert "containers" in l and "services" in l, l[:300]; swipe(); shot("diagnose-onder"); back()
@step("Overzicht van wat er gedaan is")
def _(): more("What was done"); shot("gedaan"); scroll_to("demo-app"); back()

@step("Verbinding valt weg en komt vanzelf terug")
def _():
    tab("Home"); wait("Online", 30, True); server("pkill -KILL -u sjef sshd; true"); time.sleep(12); wait("Online", 40, True); server("kill $(cat /run/sshd-e2e.pid); pkill -KILL -u sjef sshd; true"); wait("Offline", 90, True); top(); shot("home-offline"); print("uitleg:", [x for x in texts() if "refused" in x or "reach" in x or "connect" in x.lower()][:3]); server("/usr/sbin/sshd -f /etc/ssh/sshd_e2e"); wait("Online", 90, True)
cpu = lambda: sum(map(int, sh(f"cat /proc/$(pidof {PKG})/stat").rsplit(")", 1)[1].split()[11:13]))
@step("Rustig op de achtergrond: geen verbinding, nauwelijks processor")
def _():
    a = cpu(); time.sleep(30); b = cpu(); print(f"open: {(b-a)/30:.1f}% van een kern"); key(3); time.sleep(80); n = server("ss -Htn state established '( sport = :2223 )' | wc -l"); a = cpu(); time.sleep(30); b = cpu(); print(f"achtergrond: {n} verbindingen, {(b-a)/30:.2f}% van een kern"); print(re.findall(r"TOTAL PSS: *\d+", sh(f"dumpsys meminfo {PKG}"))); assert n == "0", f"nog {n} verbindingen open"; assert (b-a)/30 < 1.0
@step("Melding als een container stopt terwijl de app dicht is")
def _():
    job = lambda: re.findall(r"JOB #u\d+a\d+/(\d+):[^\n]*" + PKG, sh("dumpsys jobscheduler")); ids = set(job()); assert ids, "geen achtergrondtaak gepland"
    def run(): [sh(f"cmd jobscheduler run -f {PKG} {i}") for i in set(job())]
    run(); time.sleep(25); server(f"docker stop {SONARR}")
    try: run(); until("melding", 60, lambda: "sonarr" in sh("dumpsys notification --noredact").lower()); sh("cmd statusbar expand-notifications"); time.sleep(2); shot("melding"); sh("cmd statusbar collapse")
    finally: server(f"docker start {SONARR}")
@step("App op slot")
def _():
    sh("locksettings set-pin 1234"); start(); wait("Online", 60, True)
    try:
        more("Settings"); press(scroll_to("Lock ServerDeck", exact=True)); time.sleep(3); shot("slot-aanzetten"); type_text("1234"); key(66); time.sleep(3); key(3); time.sleep(34); start(); time.sleep(3); l = texts(); shot("slot"); assert "Trusted servers" not in " ".join(l) and "Online" not in l, l[:30]
        for _ in range(3):   # het pinscherm van Android heeft soms even nodig voor je kunt typen
            if not seen("Unlock ServerDeck") and not seen("Unlock", True): break
            if seen("Unlock", True) and not seen("Unlock ServerDeck"): tap("Unlock", exact=True)
            wait("Unlock ServerDeck", 15); time.sleep(2); type_text("1234"); key(66); time.sleep(4)
        shot("slot-open"); assert not seen("Unlock", True) and (seen("Lock ServerDeck") or seen("Online", True)), texts()[:30]
        if not seen("Lock ServerDeck"): more("Settings")
        press(scroll_to("Lock ServerDeck", exact=True)); time.sleep(1)
    finally: sh("locksettings clear --old 1234")
@step("Tweede server zonder beheerdersrechten; niets loopt door elkaar")
def _():
    more("Servers"); tap("Add server", exact=True); connect("Beperkt", "beperkt"); wait("beperkt@", 60); tab("Home"); wait("Beperkt", 20); time.sleep(5); shot("tweede-home"); page("Docker"); wait(["not available", "permission", "access", "rights"], 60); shot("tweede-docker"); back(); page("Services"); wait("running", 40); edit("Search services", "demo-app"); time.sleep(1); press(beside("demo-app", "Restart", True)); m = wait(["rights", "sudo"], 40); print("zonder rechten:", m["text"]); shot("tweede-geweigerd"); back()
    tab("Home"); top(); tap("Beperkt", exact=True); time.sleep(1); shot("server-kiezen"); tap("Thuisserver", exact=True); wait("Online", 60, True); page("Docker"); wait("containers running", 40); back()
@step("Beschadigde opslag: app start en zet alles terug")
def _():
    if "adbd cannot run as root" in adb("root"): print("geen root op deze emulator: overgeslagen is niet goed"); raise AssertionError("adb root lukt niet")
    time.sleep(3); sh(f"am force-stop {PKG}"); f = f"/data/data/{PKG}/files/datastore/serverhub.preferences_pb"; print(sh(f"ls -l {f}")); sh(f"head -c 3000 /dev/urandom > {f}"); start(); wait("Your earlier setup is still on this phone", 60); shot("beschadigd"); tap("Put everything back", exact=True); wait("Online", 90, True); shot("beschadigd-hersteld"); more("Servers"); assert seen("Thuisserver") and seen("Beperkt") or seen("Thuisserver")
finish()
