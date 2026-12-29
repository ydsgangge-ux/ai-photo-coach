package com.customcamera.app.coach.cloud

import android.util.Base64
import com.customcamera.app.coach.effects.EffectLibrary
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** Calls an OpenAI-compatible chat completions endpoint with a frame and parses coaching JSON. */
object CloudAdvisor {

    /** Blocking; call from a background thread. */
    fun analyze(
        config: CloudConfig,
        jpeg: ByteArray?,
        localContext: String,
        language: String,
    ): Result<SceneAdvice> {
        if (!config.configured) {
            return Result.failure(IOException("Cloud AI is not configured"))
        }
        return runCatching {
            val content = callModel(config, jpeg, localContext, language, maxTokens = 2048, strict = false)
            var advice = content?.let { SceneAdviceParser.parse(it) }
            if (advice == null) {
                // Reasoning-style models sometimes spend the first budget on thinking and stop
                // before the JSON; retry once with more room and an explicit "JSON only" reminder.
                val retry = runCatching {
                    callModel(config, jpeg, localContext, language, maxTokens = 4096, strict = true)
                }.getOrNull()
                advice = retry?.let { SceneAdviceParser.parse(it) }
                if (advice == null) {
                    val shown = (retry?.takeIf { it.isNotBlank() } ?: content.orEmpty())
                        .take(160)
                        .replace('\n', ' ')
                    throw IOException("Could not parse model answer: $shown")
                }
            }
            advice.copy(model = config.model)
        }
    }

    private fun callModel(
        config: CloudConfig,
        jpeg: ByteArray?,
        localContext: String,
        language: String,
        maxTokens: Int,
        strict: Boolean,
    ): String? {
        val url = URL(config.baseUrl.trimEnd('/') + "/chat/completions")
        val connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Authorization", "Bearer ${config.apiKey}")
        }
        val body = requestBody(config, jpeg, localContext, language, maxTokens, strict)
        connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        connection.disconnect()
        if (code !in 200..299) {
            throw IOException("HTTP $code ${response.take(160).replace('\n', ' ')}")
        }
        return extractContent(response)
    }

    private fun requestBody(
        config: CloudConfig,
        jpeg: ByteArray?,
        localContext: String,
        language: String,
        maxTokens: Int,
        strict: Boolean,
    ): String {
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", systemPrompt(language)))
        val user = JSONObject().put("role", "user")
        val text = userPrompt(localContext, language, withImage = config.vision && jpeg != null, strict = strict)
        if (config.vision && jpeg != null) {
            val content = JSONArray()
            content.put(JSONObject().put("type", "text").put("text", text))
            val dataUrl = "data:image/jpeg;base64," + Base64.encodeToString(jpeg, Base64.NO_WRAP)
            content.put(
                JSONObject().put("type", "image_url")
                    .put("image_url", JSONObject().put("url", dataUrl)),
            )
            user.put("content", content)
        } else {
            user.put("content", text)
        }
        messages.put(user)
        return JSONObject()
            .put("model", config.model)
            .put("messages", messages)
            .put("temperature", 0.4)
            .put("max_tokens", maxTokens)
            .toString()
    }

    private fun languageName(language: String): String {
        val tag = if (language.equals("system", ignoreCase = true)) {
            Locale.getDefault().language
        } else {
            language
        }
        return if (tag.startsWith("zh", ignoreCase = true)) "Simplified Chinese" else "English"
    }

    private fun systemPrompt(language: String): String {
        val langName = languageName(language)
        return """
            You are a professional photography coach looking at the user's live camera view.
            Reply with ONE compact JSON object and nothing else (no markdown fences, no prose, no reasoning):
            {"scene":"short scene name",
             "advice":"one concrete, actionable sentence telling the single best change to make right now",
             "why":"short photographic reason",
             "camera_move":"aim_up|aim_down|aim_left|aim_right|lower|higher|step_left|step_right|closer|back|none",
             "ev": number or null,
             "zoom_ratio": number or null,
             "filter":"one id from the look catalog or none",
             "ideas":[{"title":"...","why":"...","look":"look id or none",
                       "steps":[{"do":"specific action","check":"level|left_third|right_third|center|closer|farther|none"}]}]}
            Rules:
            - Output ONLY the JSON object. Do not think step by step and do not explain before or after the JSON.
            - Write ALL user-facing text (scene, advice, why, idea titles, idea why, and every step do) in $langName; do not leave any user-facing field in English when the language is Simplified Chinese.
            - Give exactly 3 different photo ideas the user can shoot right now from this viewpoint; each with 3-4 short concrete steps (move the phone, change angle, reframe, adjust light).
            - Use a non-"none" check only when the phone can verify it: level (horizon), left_third/right_third/center (subject x-position), closer/farther (subject size change).
            - camera_move must be "none" unless moving the whole phone clearly improves the shot; use closer/back for distance changes.
            - ev is the exposure compensation in stops (-3..3) or null; zoom_ratio is an absolute zoom (0.5..10) or null.
            - Look catalog (id (hint)): ${EffectLibrary.promptCatalog()}.
            - Be specific about what you actually see; never invent objects.
        """.trimIndent()
    }

    private fun userPrompt(localContext: String, language: String, withImage: Boolean, strict: Boolean): String {
        val langName = languageName(language)
        val intro = if (withImage) {
            "This is the current camera frame. Coach the shot and suggest 3 ideas."
        } else {
            "Analyze this scene from the on-device description below (no image attached). Coach the shot and suggest 3 ideas."
        }
        val tail = if (strict) " Output ONLY the JSON object now, with no other text." else ""
        return "$intro Reply in $langName.$tail\nOn-device analysis: $localContext"
    }

    /** Pulls choices[0].message.content (or text) out of an OpenAI-compatible response. */
    private fun extractContent(response: String): String? {
        val root = runCatching { JSONObject(response) }.getOrNull() ?: return null
        root.optJSONObject("error")?.let { err ->
            val message = err.optString("message").ifBlank { err.toString() }
            throw IOException(message.take(160))
        }
        val choices = root.optJSONArray("choices") ?: return null
        val first = choices.optJSONObject(0) ?: return null
        val message = first.optJSONObject("message")
        val content = message?.optString("content")?.takeIf { it.isNotBlank() }
            ?: message?.optString("reasoning_content")?.takeIf { it.isNotBlank() }
            ?: first.optString("text").takeIf { it.isNotBlank() }
        return content
    }
}
