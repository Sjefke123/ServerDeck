package nl.serverhub.app.browser

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager
import android.webkit.WebView

/** Diagnose van wachtwoordmanager-autofill (Proton Pass, Bitwarden, Google…) in de ingebouwde browser. */
data class AutofillStatus(val supported: Boolean, val enabledForApp: Boolean, val servicePackage: String?, val webView: String?) {
    val serviceName: String get() = servicePackage?.let { friendly(it) } ?: "geen"
    val isProton: Boolean get() = servicePackage?.contains("proton", true) == true

    fun advice(): String = when {
        !supported -> "Dit toestel ondersteunt geen autofill."
        servicePackage == null || !enabledForApp -> "Er is geen autofill-service actief. Kies hem hieronder (Android-instellingen → Wachtwoorden en autofill → Autofill-service)."
        else -> "Autofill-service actief: $serviceName. Tik in de browser op een inlogveld: de suggestie van je wachtwoordmanager verschijnt boven het toetsenbord of als dropdown. Verschijnt er niets: ontgrendel de wachtwoordmanager eerst, en update 'Android System WebView' in de Play Store."
    }

    companion object {
        private fun friendly(pkg: String) = when {
            pkg.contains("proton", true) -> "Proton Pass"; pkg.contains("bitwarden", true) -> "Bitwarden"
            pkg.contains("google", true) -> "Google"; pkg.contains("keepass", true) -> "KeePass"; else -> pkg
        }

        fun read(ctx: Context): AutofillStatus {
            val am = ctx.getSystemService(AutofillManager::class.java)
            val raw = runCatching { Settings.Secure.getString(ctx.contentResolver, "autofill_service") }.getOrNull()
            val pkg = raw?.substringBefore('/')?.takeIf { it.isNotBlank() }
            val wv = runCatching { WebView.getCurrentWebViewPackage()?.let { "${it.packageName} ${it.versionName}" } }.getOrNull()
            return AutofillStatus(am?.isAutofillSupported == true && Build.VERSION.SDK_INT >= 26, am?.hasEnabledAutofillServices() == true, pkg, wv)
        }
    }
}
