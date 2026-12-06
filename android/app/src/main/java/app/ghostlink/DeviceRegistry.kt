package app.ghostlink

import android.content.Context
import org.json.JSONObject
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** Registers this installation for dashboard presence only; it grants no remote-control permission. */
object DeviceRegistry {
    fun heartbeat(context: Context, base: String): String {
        val prefs = context.getSharedPreferences("ghostlink", Context.MODE_PRIVATE)
        var id = prefs.getString("device_id", null)
        if (id.isNullOrBlank()) {
            id = UUID.randomUUID().toString()
            prefs.edit().putString("device_id", id).apply()
        }
        val token = prefs.getString("device_token", "") ?: ""
        val path = if (token.isBlank()) "/api/devices/register" else "/api/devices/$id/heartbeat"
        val body = if (token.isBlank()) JSONObject().put("installationId", id).toString() else null
        val conn = (URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection)
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            if (token.isNotBlank()) conn.setRequestProperty("X-Device-Token", token)
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val status = conn.responseCode
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (status !in 200..299) {
                // If the local token was lost or invalidated, register again only on 403.
                if (status == 403 && token.isNotBlank()) {
                    prefs.edit().remove("device_token").apply()
                    return heartbeat(context, base)
                }
                throw IllegalStateException("Device registration failed ($status)")
            }
            val result = JSONObject(text)
            if (result.has("token")) prefs.edit().putString("device_token", result.getString("token")).apply()
            return result.optString("name", "Device registered")
        } finally {
            conn.disconnect()
        }
    }

    fun listDevices(base: String): String {
        val conn = (URL(base.trimEnd('/') + "/api/devices").openConnection() as HttpURLConnection)
        try {
            conn.requestMethod = "GET"
            conn.connectTimeout = 10000
            conn.readTimeout = 10000
            conn.setRequestProperty("Accept", "application/json")
            val status = conn.responseCode
            val text = (if (status in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader()?.use { it.readText() } ?: ""
            if (status !in 200..299) throw IllegalStateException("Device list unavailable ($status)")
            val devices = JSONObject(text).optJSONArray("devices") ?: JSONArray()
            if (devices.length() == 0) return "No registered phones yet. Open GhostLink on another phone."
            return (0 until devices.length()).joinToString("\n") { index ->
                val d = devices.getJSONObject(index)
                val name = d.optString("name", "Device")
                val online = d.optBoolean("online", false)
                val seen = d.optLong("lastSeen", 0L)
                val age = if (seen > 0) ((System.currentTimeMillis() - seen).coerceAtLeast(0) / 1000) else 0
                "$name  •  ${if (online) "ONLINE" else "OFFLINE"}${if (online) "" else "  •  last seen ${age}s ago"}"
            }
        } finally { conn.disconnect() }
    }
}
