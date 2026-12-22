package nl.serverhub.app.diagnostics

/** Centrale plek om fouten vast te leggen; HubApp koppelt hem aan het (blijvende) foutlogboek. */
object ErrorSink {
    @Volatile var sink: ((tag: String, message: String) -> Unit)? = null
    fun log(tag: String, message: String?) { if (!message.isNullOrBlank()) sink?.invoke(tag, message) }
}
