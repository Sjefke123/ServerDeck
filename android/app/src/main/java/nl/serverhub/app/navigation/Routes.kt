package nl.serverhub.app.navigation

import nl.serverhub.ui.PageId

object Routes {
    const val HOME = "home"; const val APPS = "apps"; const val SERVER = "server"; const val SWITCHER = "switcher"; const val MORE = "more"
    const val BROWSER = "browser"; const val FILES = "files"; const val SSH = "ssh"; const val PAGE = "page/{id}"; const val HISTORY = "history"
    const val CONFIG = "config"; const val NOTIFICATIONS = "notifications"; const val SETTINGS = "settings"; const val DIAGNOSTICS = "diagnostics"; const val PROFILES = "profiles"
    const val PROFILE_EDIT = "profile/{id}"; const val APP_EDIT = "appedit/{id}"; const val WIZARD = "wizard"; const val WELCOME = "welcome"; const val AUDIT = "audit"
    fun profile(id: String) = "profile/$id"; fun appEdit(id: String) = "appedit/$id"
    fun page(p: PageId) = when (p) { PageId.DASH -> HOME; PageId.APPS -> APPS; PageId.FILES -> FILES; PageId.TERMINAL -> SSH; else -> "page/${p.name}" }
}
