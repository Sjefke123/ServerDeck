package nl.serverhub.app.files

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nl.serverhub.ui.Toasts
import nl.serverhub.ui.friendly

/** Op- en downloads. Ze horen bij de app en niet bij een scherm: naar een ander scherm gaan breekt ze niet af. */
class Transfers(private val scope: CoroutineScope) {
    class Item(val name: String, val total: Long, val upload: Boolean) { var done by mutableLongStateOf(0L); internal var job: Job? = null; fun cancel() { job?.cancel() } }
    val items = mutableStateListOf<Item>()
    val busy: Boolean get() = items.isNotEmpty()

    fun start(name: String, total: Long, upload: Boolean, toasts: Toasts, done: String, after: () -> Unit = {}, block: suspend (Item) -> Unit) {
        val item = Item(name, total, upload); items.add(item)
        item.job = scope.launch(Dispatchers.Main) {
            try { block(item); toasts.show(done) } catch (e: CancellationException) { toasts.show("$name: stopped") } catch (e: Exception) { nl.serverhub.app.diagnostics.ErrorSink.log("transfer", friendly(e)); toasts.show("$name: ${friendly(e)}", true) }
            finally { items.remove(item); after() }
        }
    }
}
