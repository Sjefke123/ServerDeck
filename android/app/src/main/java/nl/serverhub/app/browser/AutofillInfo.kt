package nl.serverhub.app.browser

import android.content.Context
import android.os.Build
import android.provider.Settings
import android.view.autofill.AutofillManager
import android.webkit.WebView

/** Diagnose van wachtwoordmanager-autofill (Proton Pass, Bitwarden, Google…) in de ingebouwde browser. */
data class AutofillStatus(val supported: Boolean, val enabledForApp: Boolean, val servicePackage: String?, val webView: String?) {
    val serviceName: String get() = servicePackage?.let { friendly(it) } ?: "none"
    val isProton: Boolean get() = servicePackage?.contains("proton", true) == true

    fun advice(): String = when {
        !supported -> "This device does not support autofill."
        servicePackage == null || !enabledForApp -> "No autofill service is active. Choose one below (Android settings → Passwords and autofill → Autofill service)."
        else -> "Autofill service active: $serviceName. Tap a login field in the browser: your password manager's suggestion appears above the keyboard or as a dropdown. If nothing appears: unlock the password manager first, and update 'Android System WebView' in the Play Store."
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
