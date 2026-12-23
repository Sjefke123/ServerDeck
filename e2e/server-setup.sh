#!/usr/bin/env bash
# Zet op een wegwerp-Linux (CI) een echte testserver klaar: SSH op poort 2223, gebruiker met sudo, systemd-diensten en Docker-apps.
# Nooit op een echte server draaien: het maakt een gebruiker met een bekend wachtwoord aan.
set -euo pipefail
[ "${CI:-}" = true ] || { echo "Alleen bedoeld voor CI."; exit 1; }
PW="${E2E_PASSWORD:?}"
sudo useradd -m -s /bin/bash -G sudo sjef 2>/dev/null || true
echo "sjef:$PW" | sudo chpasswd
command -v sshd >/dev/null || [ -x /usr/sbin/sshd ] || sudo apt-get install -y -q openssh-server >/dev/null
sudo mkdir -p /run/sshd
printf 'Port 2223\nPasswordAuthentication yes\nUsePAM yes\nHostKey /etc/ssh/ssh_host_ed25519_key\nHostKey /etc/ssh/ssh_host_ecdsa_key\nHostKey /etc/ssh/ssh_host_rsa_key\nPidFile /run/sshd-e2e.pid\nSubsystem sftp /usr/lib/openssh/sftp-server\n' | sudo tee /etc/ssh/sshd_e2e >/dev/null
sudo ssh-keygen -A >/dev/null
sudo /usr/sbin/sshd -f /etc/ssh/sshd_e2e
sudo tee /etc/systemd/system/demo-app.service >/dev/null <<'U'
[Unit]
Description=Demo web app
[Service]
ExecStart=/usr/bin/sleep infinity
[Install]
WantedBy=multi-user.target
U
sudo tee /etc/systemd/system/kapot.service >/dev/null <<'U'
[Unit]
Description=Broken demo service
[Service]
ExecStart=/bin/false
U
sudo systemctl daemon-reload; sudo systemctl start demo-app; sudo systemctl start kapot || true
sudo -u sjef mkdir -p /home/sjef/documenten/foto
sudo -u sjef sh -c 'echo "hallo wereld" > ~/documenten/notitie.txt; i=0; while [ $i -lt 1500 ]; do : > "$HOME/documenten/bestand $i.txt"; i=$((i+1)); done'

app() { sudo mkdir -p "/srv/$1"; sudo tee "/srv/$1/compose.yml" >/dev/null; (cd "/srv/$1" && sudo docker compose up -d --quiet-pull 2>&1 | tail -1); }
sudo docker pull -q nginx:alpine >/dev/null
for t in jellyfin/jellyfin:latest lscr.io/linuxserver/sonarr:latest ghcr.io/immich-app/immich-server:release; do sudo docker tag nginx:alpine "$t"; done
app portainer <<'Y'
services: { portainer: { image: "portainer/portainer-ce:latest", ports: ["9000:9000","9443:9443"], volumes: ["/var/run/docker.sock:/var/run/docker.sock"] } }
Y
app monitoring <<'Y'
services: { uptime-kuma: { image: "louislam/uptime-kuma:1", ports: ["3001:3001"] } }
Y
app media <<'Y'
services:
  jellyfin: { image: "jellyfin/jellyfin:latest", pull_policy: never, ports: ["8096:80"] }
  sonarr: { image: "lscr.io/linuxserver/sonarr:latest", pull_policy: never, ports: ["8989:80"] }
Y
app immich <<'Y'
services:
  immich-server: { image: "ghcr.io/immich-app/immich-server:release", pull_policy: never, ports: ["2283:80"] }
  database: { image: "redis:7-alpine" }
Y
sudo docker run -d --name alleen-lokaal -p 127.0.0.1:8085:80 traefik/whoami >/dev/null
sudo docker run -d --name kapotte-poort -p 7777:6379 redis:7-alpine >/dev/null
sudo docker create --name gestopt -p 8999:80 nginx:alpine >/dev/null
sudo docker ps -a --format '{{.Names}}|{{.Status}}|{{.Ports}}'
