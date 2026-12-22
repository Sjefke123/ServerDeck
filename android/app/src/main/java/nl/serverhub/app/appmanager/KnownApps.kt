package nl.serverhub.app.appmanager

import nl.serverhub.app.model.AppCategory

/** Herkent populaire self-hosted apps aan image-/containernaam, voor een nette naam en automatische categorie. */
object KnownApps {
    data class Match(val name: String, val category: AppCategory, val description: String)

    private val table: List<Pair<List<String>, Match>> = listOf(
        listOf("immich") to Match("Immich", AppCategory.PHOTOS, "Photos and videos"),
        listOf("photoprism", "piwigo", "lychee") to Match("", AppCategory.PHOTOS, "Photos and videos"),
        listOf("navidrome", "jellyfin", "plex", "emby", "audiobookshelf", "sonarr", "radarr", "lidarr", "bazarr", "prowlarr", "jellyseerr", "overseerr", "kavita", "calibre", "komga", "airsonic", "funkwhale", "tautulli") to Match("", AppCategory.MEDIA, "Media"),
        listOf("ampinstmgr", "cubecoders", "minecraft", "itzg", "mc-server", "pterodactyl", "pufferpanel", "valheim", "terraria", "factorio", "satisfactory", "palworld", "crafty", "steamcmd", "gameserver", "game-server") to Match("", AppCategory.GAMING, "Game server"),
        listOf("ollama", "open-webui", "openwebui", "comfyui", "stable-diffusion", "localai", "text-generation", "flowise", "langflow", "librechat", "anythingllm", "lobe-chat", "invokeai", "fooocus", "whisper") to Match("", AppCategory.AI, "AI"),
        listOf("n8n", "home-assistant", "homeassistant", "node-red", "nodered", "huginn", "activepieces", "windmill") to Match("", AppCategory.AUTOMATION, "Automation"),
        listOf("code-server", "gitea", "forgejo", "gitlab", "opencode", "jupyter", "drone", "woodpecker", "verdaccio", "registry") to Match("", AppCategory.DEVELOPMENT, "Development"),
        listOf("portainer", "dockge", "cockpit", "yacht", "watchtower", "dozzle", "homarr", "homepage", "heimdall", "dashy", "organizr", "flame") to Match("", AppCategory.SERVER, "Server management"),
        listOf("nextcloud", "filebrowser", "syncthing", "seafile", "owncloud", "samba", "minio", "pydio") to Match("", AppCategory.FILES, "Files"),
        listOf("grafana", "prometheus", "uptime-kuma", "uptimekuma", "netdata", "glances", "zabbix", "loki", "influxdb", "beszel", "scrutiny") to Match("", AppCategory.MONITORING, "Monitoring"),
        listOf("vaultwarden", "bitwarden", "authelia", "authentik", "keycloak", "crowdsec", "fail2ban") to Match("", AppCategory.SECURITY, "Security"),
        listOf("pihole", "pi-hole", "adguard", "wireguard", "wg-easy", "nginx-proxy", "nginxproxymanager", "traefik", "caddy", "tailscale", "headscale", "cloudflared", "unbound") to Match("", AppCategory.NETWORK, "Network"),
        listOf("memos", "trilium", "outline", "bookstack", "paperless", "mealie", "actual", "vikunja", "wallabag", "linkding", "hedgedoc", "joplin", "silverbullet", "tandoor", "firefly", "baserow", "nocodb") to Match("", AppCategory.PRODUCTIVITY, "Productivity"),
    )

    /** @return null als niets herkend wordt. [Match.name] is leeg bij brede categorieën: gebruik dan de eigen naam. */
    fun match(text: String): Match? {
        val l = text.lowercase()
        for ((keys, m) in table) if (keys.any { Regex("(^|[^a-z0-9])" + Regex.escape(it)).containsMatchIn(l) }) return m
        return null
    }
}
