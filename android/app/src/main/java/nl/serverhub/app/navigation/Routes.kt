package nl.serverhub.app.navigation

object Routes {
    const val HOME = "home"; const val APPS = "apps"; const val SERVER = "server"; const val SWITCHER = "switcher"; const val MORE = "more"
    const val BROWSER = "browser"; const val AMP = "amp"; const val IMMICH = "immich"; const val N8N = "n8n"
    const val FILES = "files"; const val SSH = "ssh"; const val BACKUP = "backup"; const val NOTIFICATIONS = "notifications"
    const val SETTINGS = "settings"; const val DIAGNOSTICS = "diagnostics"; const val PROFILES = "profiles"
    const val PROFILE_EDIT = "profile/{id}"; const val APP_EDIT = "appedit/{id}"; const val DISCOVER = "discover"
    const val WIZARD = "wizard"; const val WIDGETS = "widgets"; const val AUDIT = "audit"
    fun profile(id: String) = "profile/$id"; fun appEdit(id: String) = "appedit/$id"
}
