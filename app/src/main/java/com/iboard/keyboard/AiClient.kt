package com.iboard.keyboard

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** What the ✨ button can do. source: 0 = text in the field (or selection), 1 = copied message (clipboard). */
enum class AiAction(val emoji: String, val label: String, val task: String, val source: Int = 0) {
    FIX("✍️", "تصحيح", "Fix all spelling, grammar and punctuation mistakes. Keep the same language, dialect, meaning and tone."),
    FORMAL("🎩", "رسمي", "Rewrite it in a polite, professional, formal tone."),
    FRIENDLY("😊", "ودّي", "Rewrite it in a warm, friendly, natural tone."),
    SHORT("✂️", "اختصار", "Make it shorter and clearer while keeping the meaning."),
    LONG("➕", "توسيع", "Expand it naturally with a bit more detail."),
    EMOJI("😎", "إيموجي", "Add fitting emojis in natural places without changing the words."),
    TRANSLATE("🌐", "ترجمة", "If the text is Arabic, translate it to natural English. Otherwise translate it to natural Arabic. Return only the translation."),
    IRAQI("🇮🇶", "عراقي", "Rewrite it in natural Iraqi Arabic dialect, the way people in Baghdad text."),
    FUSHA("📜", "فصحى", "Rewrite it in clear, correct Modern Standard Arabic."),
    COMPOSE("✨", "اكتب لي", "The text is a request that describes a message the user wants to send. Write that message, ready to send, in the same language and dialect as the request. Do not explain."),
    REPLY("💬", "رد على المنسوخ", "The text is a message the user just received. Write one natural reply the user could send back, in the same language and dialect.", 1),
    ASK("🤖", "اسأل", "The text is a question. Answer it correctly and briefly, in the same language and dialect.");
}

object AiClient {
    const val GEMINI = "gemini"
    const val CLAUDE = "claude"
    private const val GEMINI_DEFAULT = "gemini-flash-latest"
    private const val CLAUDE_DEFAULT = "claude-haiku-5-5"

    private const val BASE = "You are the writing assistant built into a phone keyboard. " +
        "Reply with ONLY the final text — no quotes, no explanations, no markdown, no preamble. " +
        "Keep the user's language and dialect (Iraqi Arabic stays Iraqi Arabic) unless the task says otherwise. Task: "

    fun defaultModel(provider: String) = if (provider == CLAUDE) CLAUDE_DEFAULT else GEMINI_DEFAULT

    /** Blocking network call – run on a background thread. */
    fun complete(prefs: SharedPreferences, task: String, text: String): String {
        val provider = prefs.getString(Prefs.AI_PROVIDER, GEMINI) ?: GEMINI
        val key = (prefs.getString(Prefs.AI_KEY, "") ?: "").trim()
        if (key.isEmpty()) throw Exception("ما أكو مفتاح")
        val model = (prefs.getString(Prefs.AI_MODEL, "") ?: "").trim().ifEmpty { defaultModel(provider) }
        return if (provider == CLAUDE) claude(key, model, BASE + task, text) else gemini(key, model, BASE + task, text)
    }

    private fun gemini(key: String, model: String, system: String, text: String): String {
        val body = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put(
                "contents", JSONArray().put(
                    JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))
                )
            )
        val res = post(
            "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent",
            mapOf("x-goog-api-key" to key), body
        )
        val parts = res.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            if (p.optBoolean("thought", false)) continue
            sb.append(p.optString("text"))
        }
        return clean(sb.toString())
    }

    private fun claude(key: String, model: String, system: String, text: String): String {
        val body = JSONObject()
            .put("model", model)
            .put("max_tokens", 1024)
            .put("system", system)
            .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", text)))
        val res = post(
            "https://api.anthropic.com/v1/messages",
            mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01"), body
        )
        val content = res.getJSONArray("content")
        val sb = StringBuilder()
        for (i in 0 until content.length()) {
            val c = content.getJSONObject(i)
            if (c.optString("type") == "text") sb.append(c.optString("text"))
        }
        return clean(sb.toString())
    }

    private fun clean(s: String): String {
        var t = s.trim()
        if (t.length > 1 && (t.startsWith("\"") && t.endsWith("\"") || t.startsWith("«") && t.endsWith("»"))) {
            t = t.substring(1, t.length - 1).trim()
        }
        if (t.isEmpty()) throw Exception("الرد فارغ، جرّب مرة ثانية")
        return t
    }

    private fun post(url: String, headers: Map<String, String>, body: JSONObject): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 45000
            c.doOutput = true
            c.setRequestProperty("content-type", "application/json; charset=utf-8")
            for ((k, v) in headers) c.setRequestProperty(k, v)
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val txt = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                val msg = try {
                    JSONObject(txt).optJSONObject("error")?.optString("message")
                } catch (_: Exception) {
                    null
                }
                throw Exception(
                    when (code) {
                        400, 401, 403 -> "المفتاح غلط أو ما مفعّل ($code)"
                        404 -> "اسم الموديل غلط ($code)"
                        429 -> "وصلت الحد المجاني، انتظر دقيقة وجرّب"
                        else -> "خطأ $code"
                    } + (if (!msg.isNullOrBlank()) "\n$msg" else "")
                )
            }
            return JSONObject(txt)
        } finally {
            c.disconnect()
        }
    }
}
