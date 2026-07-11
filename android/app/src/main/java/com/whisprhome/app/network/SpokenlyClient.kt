package com.whisprhome.app.network

import com.whisprhome.app.data.Prefs
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class SpokenlyClient(private val prefs: Prefs) {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(180, TimeUnit.SECONDS)
        .build()

    fun healthCheck(): HealthResult {
        val base = prefs.serverUrl.trimEnd('/')
        if (base.isBlank()) {
            return HealthResult(ok = false, message = "Server URL is empty")
        }
        val request = Request.Builder()
            .url("$base/health")
            .get()
            .applyAuth()
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    HealthResult(ok = false, message = "HTTP ${response.code}: $body")
                } else {
                    val json = runCatching { JSONObject(body) }.getOrNull()
                    val ready = when {
                        json == null -> false
                        json.has("ready") -> json.optBoolean("ready")
                        json.has("whisper_ready") -> json.optBoolean("whisper_ready")
                        else -> json.optBoolean("spokenly", false)
                    }
                    val version = json?.optString("version").orEmpty()
                    val model = json?.optString("model").orEmpty().ifBlank { "parakeet" }
                    val device = json?.optString("device").orEmpty().ifBlank { "cpu" }
                    val engine = json?.optString("engine").orEmpty()
                    HealthResult(
                        ok = true,
                        message = if (ready) {
                            val label = if (engine.contains("parakeet", ignoreCase = true)) {
                                "Parakeet ready"
                            } else {
                                "STT ready"
                            }
                            "Connected · $label ($model) · bridge $version"
                        } else {
                            val err = json?.optString("error").orEmpty()
                            "Connected, but STT model is not ready" +
                                if (err.isNotBlank()) ": $err" else ""
                        },
                        spokenlyReady = ready,
                    )
                }
            }
        } catch (e: IOException) {
            HealthResult(ok = false, message = e.message ?: "Network error")
        }
    }

    fun transcribe(audioFile: File): String {
        val base = prefs.serverUrl.trimEnd('/')
        if (base.isBlank()) {
            throw IOException("Server URL is empty")
        }
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                audioFile.name,
                audioFile.asRequestBody("audio/mp4".toMediaType()),
            )
            .build()
        val request = Request.Builder()
            .url("$base/inference")
            .post(body)
            .applyAuth()
            .build()

        client.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val detail = runCatching {
                    JSONObject(raw).optString("detail")
                }.getOrNull().orEmpty().ifBlank { raw }
                throw IOException("Transcription failed (${response.code}): $detail")
            }
            val text = parseTranscript(raw)
            if (text.isBlank()) {
                throw IOException("Empty transcript from server")
            }
            return text
        }
    }

    private fun Request.Builder.applyAuth(): Request.Builder {
        val key = prefs.apiKey
        if (key.isNotBlank()) {
            header("Authorization", "Bearer $key")
            header("X-API-Key", key)
        }
        return this
    }

    private fun parseTranscript(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) {
            val json = JSONObject(trimmed)
            val text = json.optString("text")
            if (text.isNotBlank()) return text.trim()
            val nested = json.optJSONObject("data")?.optString("text")
            if (!nested.isNullOrBlank()) return nested.trim()
        }
        return trimmed
    }

    data class HealthResult(
        val ok: Boolean,
        val message: String,
        val spokenlyReady: Boolean = false,
    )
}
