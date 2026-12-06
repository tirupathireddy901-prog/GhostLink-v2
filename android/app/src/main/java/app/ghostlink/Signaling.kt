package app.ghostlink

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Talks to server.js: creates / joins a room and passes small setup messages between the two phones. */
class Signaling(private val base: String) {
    var code = ""
        private set
    private var token = ""
    @Volatile private var running = false
    var onMessage: ((JSONObject) -> Unit)? = null
    private val sender = Executors.newSingleThreadExecutor()      // keeps messages in order

    private fun call(method: String, path: String, body: String?, readTimeoutMs: Int = 15000): JSONObject {
        val c = URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 10000
            c.readTimeout = readTimeoutMs
            if (token.isNotEmpty()) c.setRequestProperty("X-Token", token)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = c.responseCode
            val text = (if (status in 200..299) c.inputStream else c.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (status !in 200..299) throw IOException(describe(status, text))
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        } finally {
            c.disconnect()
        }
    }

    private fun describe(status: Int, text: String): String {
        val msg = try { JSONObject(text).optString("error") } catch (_: Exception) { "" }
        return when (status) {
            404 -> "Unknown code - check it and try again"
            409 -> "Someone is already viewing this phone"
            429 -> "Too many wrong codes - wait a few minutes"
            else -> if (msg.isNotEmpty()) msg else "Server error $status"
        }
    }

    fun iceServers(): JSONArray = call("GET", "/ice", null).getJSONArray("iceServers")

    fun createRoom() {
        val r = call("POST", "/room", "{}")
        code = r.getString("code"); token = r.getString("token")
    }

    fun join(roomCode: String) {
        val c = roomCode.trim().uppercase()
        val r = call("POST", "/room/$c/join", "{}")
        code = c; token = r.getString("token")
    }

    fun send(msg: JSONObject) {
        sender.execute { try { call("POST", "/room/$code/send", msg.toString()) } catch (_: Exception) { } }
    }

    fun startPolling() {
        running = true
        Thread {
            while (running) {
                try {
                    val arr = call("GET", "/room/$code/poll?wait=20", null, 30000).getJSONArray("msgs")
                    for (i in 0 until arr.length()) onMessage?.invoke(arr.getJSONObject(i))
                } catch (e: Exception) {
                    if (!running) break
                    try { Thread.sleep(1500) } catch (_: InterruptedException) { break }
                }
            }
        }.start()
    }

    fun close() {
        running = false
        if (code.isNotEmpty()) Thread { try { call("DELETE", "/room/$code", null, 5000) } catch (_: Exception) { } }.start()
    }
}
