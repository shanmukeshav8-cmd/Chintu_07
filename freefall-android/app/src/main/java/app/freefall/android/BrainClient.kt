package app.freefall.android

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/** What the brain told us, in a form the UI can show. */
sealed interface BrainEvent {
    data class Connection(val connected: Boolean, val detail: String) : BrainEvent
    data class Say(val text: String) : BrainEvent
    data class Task(val id: String, val state: String, val title: String, val notes: String) : BrainEvent
    data class Label(val label: String, val detail: String?) : BrainEvent
    data class Notice(val text: String) : BrainEvent
    data class Failure(val code: String, val message: String) : BrainEvent
}

/**
 * Minimal client for the Freefall brain wire protocol v1 (protocol/freefall-protocol.v1.json).
 *
 * This client runs in Guide mode only: it never acts on the phone. Every acting command the brain
 * sends is answered with a refusal, every confirmation request is denied, and accessibility
 * queries get an empty answer. Screen frames and audio are not sent yet.
 */
class BrainClient(private val onEvent: (BrainEvent) -> Unit) {

    private val http = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var session: String? = null
    private val startNanos = System.nanoTime()

    private fun now(): Double = (System.nanoTime() - startNanos) / 1_000_000_000.0

    private fun envelope(type: String, data: JSONObject): String =
        JSONObject().apply {
            put("type", type)
            put("id", UUID.randomUUID().toString())
            put("session", session ?: JSONObject.NULL)
            put("ts", now())
            put("data", data)
        }.toString()

    private fun send(type: String, data: JSONObject): Boolean =
        socket?.send(envelope(type, data)) ?: false

    fun connect(url: String) {
        disconnect()
        session = null
        val request = try {
            Request.Builder().url(url).build()
        } catch (e: IllegalArgumentException) {
            onEvent(BrainEvent.Connection(false, "Not a valid address"))
            return
        }
        onEvent(BrainEvent.Connection(false, "Connecting…"))
        socket = http.newWebSocket(request, listener)
    }

    fun disconnect() {
        socket?.close(1000, "bye")
        socket = null
    }

    fun sendText(text: String): Boolean =
        send("input.text.append", JSONObject().put("text", text))

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            val data = JSONObject()
                .put("client", "freefall-android/0.1.0")
                .put("modes", JSONArray().put("guide"))
                .put("mode", "guide")
                .put("input_backend", "none")
                .put("target_app", JSONObject.NULL)
                .put("capabilities", JSONArray())
                .put("drive_consent", false)
                .put("capture", "screen")
                .put("confirmations", false)
            webSocket.send(envelope("session.create", data))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            try {
                handle(JSONObject(text))
            } catch (e: Exception) {
                onEvent(BrainEvent.Notice("Could not read a message from the brain: ${e.message}"))
            }
        }

        // Voice output from the brain arrives as binary media frames; not played yet.
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = Unit

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            if (socket === webSocket) socket = null
            onEvent(BrainEvent.Connection(false, "Disconnected"))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            if (socket === webSocket) socket = null
            onEvent(BrainEvent.Connection(false, "Connection failed: ${t.message ?: "unknown error"}"))
        }
    }

    private fun handle(msg: JSONObject) {
        val data = msg.optJSONObject("data") ?: JSONObject()
        when (msg.optString("type")) {
            "session.created" -> {
                session = data.optString("session").ifEmpty { null }
                val brain = data.optString("brain")
                onEvent(BrainEvent.Connection(true, "Connected to brain $brain (guide mode)"))
            }

            "say" -> onEvent(BrainEvent.Say(data.optString("text")))

            "computer.label.updated" -> onEvent(
                BrainEvent.Label(data.optString("label"), data.optString("detail").ifEmpty { null })
            )

            "task.updated" -> {
                val notes = when (val n = data.opt("notes")) {
                    is JSONArray -> (0 until n.length()).joinToString("\n") { n.optString(it) }
                    is String -> n
                    else -> ""
                }
                onEvent(
                    BrainEvent.Task(
                        id = data.opt("task_id")?.toString() ?: "?",
                        state = data.optString("state"),
                        title = data.optString("title"),
                        notes = notes,
                    )
                )
            }

            // Guide mode never acts: refuse every command the brain sends.
            "computer.commands" -> {
                val cmds = data.optJSONArray("cmds") ?: JSONArray()
                val results = JSONArray()
                for (i in 0 until cmds.length()) {
                    val id = cmds.getJSONObject(i).optString("cmd_id")
                    results.put(
                        JSONObject()
                            .put("cmd_id", id)
                            .put("ok", false)
                            .put("at", now())
                            .put("error", "bad_command")
                    )
                }
                if (results.length() > 0) {
                    send("computer.command.results", JSONObject().put("results", results))
                }
            }

            // No UI for confirmations in guide mode: deny.
            "confirm.request" -> send(
                "confirm.reply",
                JSONObject().put("confirm_id", data.optString("confirm_id")).put("approved", false)
            )

            // We expose nothing from other apps.
            "ax.query" -> send(
                "ax.result",
                JSONObject()
                    .put("query_id", data.optString("query_id"))
                    .put("app", JSONObject.NULL)
                    .put("elements", JSONArray())
            )

            "error" -> onEvent(BrainEvent.Failure(data.optString("code"), data.optString("message")))

            else -> Unit // ink.draw, clock.report, live.*, computer.safety.*: not used here
        }
    }
}
