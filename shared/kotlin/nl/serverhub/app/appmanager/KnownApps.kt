package nl.serverhub.app.appmanager

import nl.serverhub.app.model.AppCategory

/** Herkent populaire self-hosted apps aan image-, container- of procesnaam: nette naam, categorie, omschrijving en merklogo. */
object KnownApps {
    /** [brand] = sleutel in brands.txt (leeg = geen logo bekend). [web] = false: database of hulpdienst zonder eigen website. */
    data class Match(val name: String, val category: AppCategory, val description: String, val brand: String = "", val web: Boolean = true)

    /** trefwoorden | naam | categorie | omschrijving | merk | noweb. De eerste treffer wint, dus specifiek vóór algemeen. */
    private const val TABLE = """
immich-machine-learning,immich_machine_learning|Immich machine learning|PHOTOS|Helper of Immich|immich|noweb
immich|Immich|PHOTOS|Photos and videos|immich
photoprism|PhotoPrism|PHOTOS|Photos and videos|
piwigo|Piwigo|PHOTOS|Photo gallery|piwigo
lychee|Lychee|PHOTOS|Photo gallery|
librephotos|LibrePhotos|PHOTOS|Photos and videos|
damselfly|Damselfly|PHOTOS|Photo management|
jellyfin|Jellyfin|MEDIA|Movies, series and music|jellyfin
jellyseerr|Jellyseerr|MEDIA|Request movies and series|jellyseerr
overseerr|Overseerr|MEDIA|Request movies and series|overseerr
plex,pms-docker|Plex|MEDIA|Movies, series and music|plex
tautulli|Tautulli|MEDIA|Plex statistics|
emby|Emby|MEDIA|Movies, series and music|emby
kodi|Kodi|MEDIA|Media center|kodi
navidrome|Navidrome|MEDIA|Music streaming|
airsonic|Airsonic|MEDIA|Music streaming|
funkwhale|Funkwhale|MEDIA|Music streaming|funkwhale
audiobookshelf|Audiobookshelf|MEDIA|Audiobooks and podcasts|audiobookshelf
kavita|Kavita|MEDIA|Books and comics|
komga|Komga|MEDIA|Comics and manga|
calibre-web,calibreweb|Calibre-Web|MEDIA|E-books|calibreweb
calibre|Calibre|MEDIA|E-books|calibreweb
sonarr|Sonarr|MEDIA|Series|sonarr
radarr|Radarr|MEDIA|Movies|radarr
lidarr|Lidarr|MEDIA|Music|
readarr|Readarr|MEDIA|Books|
bazarr|Bazarr|MEDIA|Subtitles|
prowlarr|Prowlarr|MEDIA|Indexers|
jackett|Jackett|MEDIA|Indexers|
flaresolverr|FlareSolverr|MEDIA|Helper service|
qbittorrent|qBittorrent|MEDIA|Downloads|qbittorrent
transmission|Transmission|MEDIA|Downloads|transmission
deluge|Deluge|MEDIA|Downloads|deluge
sabnzbd|SABnzbd|MEDIA|Downloads|
nzbget|NZBGet|MEDIA|Downloads|
metube|MeTube|MEDIA|Video downloads|
tubearchivist|Tube Archivist|MEDIA|YouTube archive|
invidious|Invidious|MEDIA|YouTube front-end|invidious
peertube|PeerTube|MEDIA|Video platform|peertube
owncast|Owncast|MEDIA|Live streaming|
stash|Stash|MEDIA|Media library|
tdarr|Tdarr|MEDIA|Transcoding|
ampinstmgr,cubecoders,amp_linux,amp-|AMP|GAMING|Game server panel|
minecraft,itzg,mc-server|Minecraft|GAMING|Game server|minecraft
crafty|Crafty Controller|GAMING|Minecraft panel|
pterodactyl|Pterodactyl|GAMING|Game server panel|pterodactyl
pelican|Pelican|GAMING|Game server panel|
pufferpanel|PufferPanel|GAMING|Game server panel|
steamcmd,gameserver,valheim,terraria,factorio,satisfactory,palworld,rust-server,csgo,cs2|Game server|GAMING|Game server|steam|noname
romm|RomM|GAMING|ROM library|
open-webui,openwebui|Open WebUI|AI|Chat with local AI|openwebui
ollama|Ollama|AI|Local AI models|ollama
comfyui|ComfyUI|AI|AI images|
stable-diffusion,automatic1111|Stable Diffusion|AI|AI images|
invokeai|InvokeAI|AI|AI images|
fooocus|Fooocus|AI|AI images|
localai|LocalAI|AI|Local AI|
text-generation|Text Generation|AI|Local AI|
flowise|Flowise|AI|AI workflows|
langflow|Langflow|AI|AI workflows|langflow
librechat|LibreChat|AI|AI chat|
anythingllm|AnythingLLM|AI|AI chat with documents|
lobe-chat,lobechat|LobeChat|AI|AI chat|lobehub
opencode|OpenCode|AI|AI coding agent|opencode
frigate|Frigate|AI|Camera recorder|frigate
home-assistant,homeassistant|Home Assistant|AUTOMATION|Smart home|homeassistant
n8n|n8n|AUTOMATION|Workflow automation|n8n
node-red,nodered|Node-RED|AUTOMATION|Flow automation|nodered
esphome|ESPHome|AUTOMATION|Smart devices|esphome
zigbee2mqtt|Zigbee2MQTT|AUTOMATION|Zigbee devices|zigbee2mqtt
zwave-js|Z-Wave JS|AUTOMATION|Z-Wave devices|
domoticz|Domoticz|AUTOMATION|Smart home|domoticz
openhab|openHAB|AUTOMATION|Smart home|openhab
homebridge|Homebridge|AUTOMATION|Smart home|homebridge
huginn|Huginn|AUTOMATION|Agents|
activepieces|Activepieces|AUTOMATION|Workflow automation|
windmill|Windmill|AUTOMATION|Scripts and workflows|windmill
kestra|Kestra|AUTOMATION|Workflow automation|kestra
airflow|Airflow|AUTOMATION|Workflow automation|apacheairflow
changedetection|changedetection.io|AUTOMATION|Website changes|changedetection
octoprint|OctoPrint|AUTOMATION|3D printing|octoprint
code-server,openvscode|VS Code|DEVELOPMENT|Editor in the browser|codeserver
gitea|Gitea|DEVELOPMENT|Git repositories|gitea
forgejo|Forgejo|DEVELOPMENT|Git repositories|forgejo
gitlab|GitLab|DEVELOPMENT|Git repositories|gitlab
jupyter|Jupyter|DEVELOPMENT|Notebooks|jupyter
jenkins|Jenkins|DEVELOPMENT|Build automation|jenkins
drone|Drone|DEVELOPMENT|Build automation|drone
woodpecker|Woodpecker|DEVELOPMENT|Build automation|woodpeckerci
verdaccio|Verdaccio|DEVELOPMENT|npm registry|verdaccio
sonarqube|SonarQube|DEVELOPMENT|Code quality|sonarqubeserver
adminer|Adminer|DEVELOPMENT|Database management|adminer
phpmyadmin|phpMyAdmin|DEVELOPMENT|Database management|phpmyadmin
pgadmin|pgAdmin|DEVELOPMENT|Database management|
it-tools|IT Tools|DEVELOPMENT|Handy tools|
hoppscotch|Hoppscotch|DEVELOPMENT|API testing|hoppscotch
coolify|Coolify|DEVELOPMENT|Deployments|coolify
registry|Docker Registry|DEVELOPMENT|Container images|docker
portainer/agent,portainer_agent|Portainer agent|SERVER|Helper of Portainer|portainer|noweb
portainer|Portainer|SERVER|Docker management|portainer
dockge|Dockge|SERVER|Docker Compose management|
komodo|Komodo|SERVER|Docker management|
yacht|Yacht|SERVER|Docker management|
pveproxy,proxmox|Proxmox VE|SERVER|Virtual machines and containers|proxmox
cockpit|Cockpit|SERVER|Server management|cockpit
webmin,miniserv|Webmin|SERVER|Server management|webmin
openmediavault|openmediavault|SERVER|NAS|openmediavault
truenas|TrueNAS|SERVER|NAS|truenas
casaos|CasaOS|SERVER|Home server|casaos
watchtower|Watchtower|SERVER|Automatic container updates||noweb
dozzle|Dozzle|SERVER|Container logs|
homarr|Homarr|SERVER|Start page|homarr
gethomepage,homepage|Homepage|SERVER|Start page|homepage
heimdall|Heimdall|SERVER|Start page|
dashy|Dashy|SERVER|Start page|
organizr|Organizr|SERVER|Start page|
flame|Flame|SERVER|Start page|
homer|Homer|SERVER|Start page|
glance|Glance|SERVER|Start page|
guacamole|Guacamole|SERVER|Remote desktop|apacheguacamole
rustdesk|RustDesk|SERVER|Remote desktop|rustdesk
nextcloud|Nextcloud|FILES|Files, calendar and contacts|nextcloud
owncloud|ownCloud|FILES|Files|owncloud
seafile|Seafile|FILES|Files|seafile
syncthing|Syncthing|FILES|File sync|syncthing
filebrowser|File Browser|FILES|Files|
pydio|Pydio|FILES|Files|
minio|MinIO|FILES|Object storage|minio
samba,smbd|Samba|FILES|Network share||noweb
duplicati|Duplicati|FILES|Backups|duplicati
kopia|Kopia|FILES|Backups|
borg|Borg|FILES|Backups|
urbackup|UrBackup|FILES|Backups|
grafana|Grafana|MONITORING|Dashboards|grafana
prometheus|Prometheus|MONITORING|Metrics|prometheus
uptime-kuma,uptimekuma,uptime_kuma|Uptime Kuma|MONITORING|Uptime monitoring|uptimekuma
netdata|Netdata|MONITORING|Live monitoring|netdata
glances|Glances|MONITORING|System monitor|
zabbix|Zabbix|MONITORING|Monitoring|
influxdb|InfluxDB|MONITORING|Time series database|influxdb
loki|Loki|MONITORING|Logs||noweb
beszel|Beszel|MONITORING|Server monitoring|
scrutiny|Scrutiny|MONITORING|Disk health|
speedtest|Speedtest Tracker|MONITORING|Internet speed|speedtest
cadvisor|cAdvisor|MONITORING|Container metrics|
healthchecks|Healthchecks|MONITORING|Cron monitoring|
gatus|Gatus|MONITORING|Uptime monitoring|
vaultwarden|Vaultwarden|SECURITY|Password manager|vaultwarden
bitwarden|Bitwarden|SECURITY|Password manager|bitwarden
passbolt|Passbolt|SECURITY|Password manager|passbolt
authelia|Authelia|SECURITY|Single sign-on|authelia
authentik|authentik|SECURITY|Single sign-on|authentik
keycloak|Keycloak|SECURITY|Single sign-on|keycloak
crowdsec|CrowdSec|SECURITY|Intrusion prevention||noweb
fail2ban|Fail2ban|SECURITY|Intrusion prevention||noweb
pihole,pi-hole|Pi-hole|NETWORK|Ad blocker and DNS|pihole
adguard|AdGuard Home|NETWORK|Ad blocker and DNS|adguard
technitium|Technitium DNS|NETWORK|DNS server|
wg-easy|WireGuard Easy|NETWORK|VPN|wireguard
wireguard|WireGuard|NETWORK|VPN|wireguard|noweb
headscale|Headscale|NETWORK|VPN control server|headscale
tailscale|Tailscale|NETWORK|VPN|tailscale|noweb
nginx-proxy-manager,nginxproxymanager|Nginx Proxy Manager|NETWORK|Reverse proxy|nginxproxymanager
whoami|Whoami|DEVELOPMENT|Test page|
traefik|Traefik|NETWORK|Reverse proxy|traefikproxy
caddy|Caddy|NETWORK|Web server|caddy
cloudflared|Cloudflare Tunnel|NETWORK|Tunnel|cloudflare|noweb
unbound|Unbound|NETWORK|DNS server||noweb
unifi|UniFi|NETWORK|Network management|ubiquiti
omada|Omada|NETWORK|Network management|tplink
opnsense|OPNsense|NETWORK|Firewall|opnsense
librespeed|LibreSpeed|NETWORK|Speed test|
memos|Memos|PRODUCTIVITY|Notes|
trilium|Trilium|PRODUCTIVITY|Notes|trilium
joplin|Joplin|PRODUCTIVITY|Notes|joplin
silverbullet|SilverBullet|PRODUCTIVITY|Notes|
outline|Outline|PRODUCTIVITY|Wiki|outline
bookstack|BookStack|PRODUCTIVITY|Wiki|bookstack
wikijs,wiki.js,requarks|Wiki.js|PRODUCTIVITY|Wiki|wikidotjs
hedgedoc|HedgeDoc|PRODUCTIVITY|Documents together|
paperless|Paperless-ngx|PRODUCTIVITY|Documents|paperlessngx
stirling|Stirling PDF|PRODUCTIVITY|PDF tools|
mealie|Mealie|PRODUCTIVITY|Recipes|mealie
tandoor|Tandoor|PRODUCTIVITY|Recipes|
grocy|Grocy|PRODUCTIVITY|Household|grocy
actual|Actual Budget|PRODUCTIVITY|Budget|actualbudget
firefly|Firefly III|PRODUCTIVITY|Finances|fireflyiii
vikunja|Vikunja|PRODUCTIVITY|Tasks|vikunja
planka|Planka|PRODUCTIVITY|Task board|
wekan|Wekan|PRODUCTIVITY|Task board|wekan
kanboard|Kanboard|PRODUCTIVITY|Task board|
wallabag|wallabag|PRODUCTIVITY|Read later|wallabag
linkding|linkding|PRODUCTIVITY|Bookmarks|
linkwarden|Linkwarden|PRODUCTIVITY|Bookmarks|
freshrss|FreshRSS|PRODUCTIVITY|News feeds|freshrss
miniflux|Miniflux|PRODUCTIVITY|News feeds|
searxng,searx|SearXNG|PRODUCTIVITY|Private search|searxng
excalidraw|Excalidraw|PRODUCTIVITY|Drawing|excalidraw
baserow|Baserow|PRODUCTIVITY|Databases|baserow
nocodb|NocoDB|PRODUCTIVITY|Databases|
wordpress|WordPress|PRODUCTIVITY|Website|wordpress
ghost|Ghost|PRODUCTIVITY|Website|ghost
mattermost|Mattermost|PRODUCTIVITY|Team chat|mattermost
rocket.chat,rocketchat|Rocket.Chat|PRODUCTIVITY|Team chat|rocketdotchat
synapse,matrixdotorg|Matrix|PRODUCTIVITY|Chat server|matrix
jitsi|Jitsi|PRODUCTIVITY|Video calls|jitsi
ntfy|ntfy|PRODUCTIVITY|Notifications|ntfy
gotify|Gotify|PRODUCTIVITY|Notifications|
umami|Umami|PRODUCTIVITY|Website statistics|umami
plausible|Plausible|PRODUCTIVITY|Website statistics|plausibleanalytics
matomo|Matomo|PRODUCTIVITY|Website statistics|matomo
postgres,pgvector,pgvecto,timescale|PostgreSQL|OTHER|Database|postgresql|noweb
mariadb|MariaDB|OTHER|Database|mariadb|noweb
mysql|MySQL|OTHER|Database|mysql|noweb
mongo|MongoDB|OTHER|Database|mongodb|noweb
valkey|Valkey|OTHER|Cache||noweb
redis|Redis|OTHER|Cache|redis|noweb
memcached|Memcached|OTHER|Cache||noweb
rabbitmq|RabbitMQ|OTHER|Message queue|rabbitmq
mosquitto|Mosquitto|OTHER|MQTT broker|eclipsemosquitto|noweb
elasticsearch|Elasticsearch|OTHER|Search engine|elasticsearch|noweb
meilisearch|Meilisearch|OTHER|Search engine|meilisearch|noweb
sshd,openssh|SSH|OTHER|Remote login||noweb
nginx|nginx|OTHER|Web server|nginx|noname
httpd,apache2|Apache|OTHER|Web server|apache|noname
"""
    private data class Row(val keys: List<Regex>, val match: Match)
    private val table: List<Row> by lazy {
        TABLE.trim().lines().map { line ->
            val f = line.split('|'); val flags = f.drop(5)
            Row(f[0].split(',').map { Regex("(^|[^a-z0-9])" + Regex.escape(it)) },
                Match(if ("noname" in flags) "" else f[1], AppCategory.valueOf(f[2]), f[3], f.getOrElse(4) { "" }, "noweb" !in flags))
        }
    }

    /** @return null als niets herkend wordt. [Match.name] is leeg bij algemene software (zoals nginx): gebruik dan de eigen naam. */
    fun match(text: String): Match? { val l = text.lowercase().replace(REGISTRY, ""); return table.firstOrNull { row -> row.keys.any { it.containsMatchIn(l) } }?.match }

    /** Het adres van een eigen register zegt niets over de app: "registry.lan:5000/iets" -> "iets". */
    private val REGISTRY = Regex("^(localhost|[a-z0-9-]+(\\.[a-z0-9-]+)+)(:\\d+)?/")
    private val byName: Map<String, Match> by lazy { table.map { it.match }.filter { it.name.isNotBlank() }.associateBy { it.name.lowercase() } }
    /** Herkent een app aan de titel van zijn website, bv. "Home Assistant". */
    fun fromTitle(title: String): Match? = byName[title.trim().lowercase()] ?: match(title.replace(' ', '-')) ?: match(title)

    /** "my-cool_app" -> "My cool app"; namen met eigen hoofdletters blijven zoals ze zijn. */
    fun pretty(raw: String): String {
        val s = raw.trim().replace(Regex("[-_]+"), " ").replace(Regex("\\s+"), " ").trim()
        return if (s.isEmpty() || s.any { it.isUpperCase() }) s else s.replaceFirstChar { it.uppercase() }
    }

    /** Naam voor een container: herkende app, anders de Compose-dienst, anders de containernaam (zonder project en volgnummer). */
    fun containerName(name: String, image: String, project: String, service: String): String {
        (match(image) ?: match(name))?.name?.takeIf { it.isNotBlank() }?.let { return it }
        if (service.isNotBlank()) return pretty(service)
        return pretty(name.removePrefix("$project-").removePrefix("${project}_").replace(Regex("[-_]\\d+$"), "")).ifBlank { name }
    }
}
