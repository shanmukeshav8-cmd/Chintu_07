package app.freefall.android

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

enum class Who { YOU, FREEFALL, NOTICE }

data class Line(val who: Who, val text: String)

data class TaskItem(val id: String, val state: String, val title: String, val notes: String)

data class UiState(
    val url: String = "",
    val allowUnencrypted: Boolean = false,
    val connected: Boolean = false,
    val status: String = "Not connected",
    val label: String = "",
    val lines: List<Line> = emptyList(),
    val tasks: List<TaskItem> = emptyList(),
)

class BrainViewModel(app: Application) : AndroidViewModel(app) {

    private val prefs = app.getSharedPreferences("freefall", 0)
    private val _state = MutableStateFlow(
        UiState(
            url = prefs.getString("url", "") ?: "",
            allowUnencrypted = prefs.getBoolean("allow_unencrypted", false),
        )
    )
    val state: StateFlow<UiState> = _state

    private val client = BrainClient { event -> onBrainEvent(event) }

    fun setUrl(url: String) {
        _state.update { it.copy(url = url) }
        prefs.edit().putString("url", url).apply()
    }

    fun setAllowUnencrypted(allow: Boolean) {
        _state.update { it.copy(allowUnencrypted = allow) }
        prefs.edit().putBoolean("allow_unencrypted", allow).apply()
    }

    fun connect() {
        val s = _state.value
        val problem = checkUrl(s.url.trim(), s.allowUnencrypted)
        if (problem != null) {
            notice(problem)
            return
        }
        client.connect(s.url.trim())
    }

    fun disconnect() = client.disconnect()

    fun sendText(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        if (!_state.value.connected) {
            notice("Connect to a brain first.")
            return
        }
        if (client.sendText(t)) {
            addLine(Line(Who.YOU, t))
        } else {
            notice("Could not send. The connection may have dropped.")
        }
    }

    fun notice(text: String) = addLine(Line(Who.NOTICE, text))

    private fun addLine(line: Line) = _state.update { it.copy(lines = it.lines + line) }

    private fun onBrainEvent(e: BrainEvent) {
        when (e) {
            is BrainEvent.Connection -> _state.update {
                it.copy(connected = e.connected, status = e.detail, label = if (e.connected) it.label else "")
            }

            is BrainEvent.Say -> addLine(Line(Who.FREEFALL, e.text))

            is BrainEvent.Label -> _state.update {
                it.copy(label = if (e.detail.isNullOrBlank()) e.label else "${e.label} · ${e.detail}")
            }

            is BrainEvent.Task -> _state.update { s ->
                val item = TaskItem(e.id, e.state, e.title, e.notes)
                val i = s.tasks.indexOfFirst { it.id == e.id }
                s.copy(tasks = if (i >= 0) s.tasks.toMutableList().also { l -> l[i] = item } else s.tasks + item)
            }

            is BrainEvent.Notice -> addLine(Line(Who.NOTICE, e.text))
            is BrainEvent.Failure -> addLine(Line(Who.NOTICE, "Brain error (${e.code}): ${e.message}"))
        }
    }

    override fun onCleared() {
        client.disconnect()
    }

    companion object {
        private val LOCAL_HOSTS = setOf("localhost", "127.0.0.1", "10.0.2.2")

        /** Returns a message when the address should not be used, or null when it is fine. */
        fun checkUrl(url: String, allowUnencrypted: Boolean): String? {
            if (url.isEmpty()) return "Enter the brain address first."
            val uri = Uri.parse(url)
            val host = uri.host ?: return "That address has no host."
            return when (uri.scheme?.lowercase()) {
                "wss" -> null
                "ws" ->
                    if (host in LOCAL_HOSTS || allowUnencrypted) null
                    else "ws:// sends your requests unencrypted. Use wss://, an SSH tunnel, or turn on \"Allow unencrypted\" for a network you trust."
                else -> "The address must start with wss:// or ws://."
            }
        }
    }
}
