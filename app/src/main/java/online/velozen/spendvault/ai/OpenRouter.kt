package online.velozen.spendvault.ai

import online.velozen.spendvault.privacy.MaskedPayload
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Pure (Android-free) request/response helpers for the OpenRouter chat-completions API.
 *
 * OpenRouter exposes a single OpenAI-compatible endpoint that fronts 400+ models from many
 * providers; the model is selected purely by the `model` string, which is why the model is a
 * user-changeable setting. Network I/O lives in [OpenRouterClient]; this object only builds the
 * JSON body and extracts the assistant text so both can be unit-tested without a device.
 */
object OpenRouter {

    const val BASE_URL = "https://openrouter.ai/api/v1/chat/completions"

    /** Public catalogue of every model OpenRouter fronts; used to autocomplete the model slug. */
    const val MODELS_URL = "https://openrouter.ai/api/v1/models"

    /**
     * Build the chat-completions request body for [model] with a single user message. Takes only a
     * [MaskedPayload] (PRIV-4): there is no overload for a raw String, so nothing unmasked can be
     * put on the wire.
     */
    fun buildRequestBody(model: String, payload: MaskedPayload): String {
        val message = JSONObject()
            .put("role", "user")
            .put("content", payload.text)
        return JSONObject()
            .put("model", model)
            .put("messages", JSONArray().put(message))
            .toString()
    }

    /**
     * Extract the assistant message content from a chat-completions response body, or null if the
     * payload is an error / malformed / empty. Never throws.
     */
    fun parseContent(responseJson: String?): String? {
        if (responseJson.isNullOrBlank()) return null
        return try {
            val root = JSONObject(responseJson)
            // An error envelope has no usable content.
            if (root.has("error") && !root.has("choices")) return null
            val choices = root.optJSONArray("choices") ?: return null
            if (choices.length() == 0) return null
            val message = choices.getJSONObject(0).optJSONObject("message") ?: return null
            message.optString("content").takeIf { it.isNotBlank() }
        } catch (_: JSONException) {
            null
        }
    }

    /**
     * Extract the model slugs (the `id` field of each entry in `data`) from a `/models` response,
     * sorted for stable autocomplete order. Returns an empty list if the payload is missing /
     * malformed. Never throws.
     */
    fun parseModels(responseJson: String?): List<String> {
        if (responseJson.isNullOrBlank()) return emptyList()
        return try {
            val data = JSONObject(responseJson).optJSONArray("data") ?: return emptyList()
            (0 until data.length())
                .mapNotNull { data.optJSONObject(it)?.optString("id")?.takeIf(String::isNotBlank) }
                .distinct()
                .sorted()
        } catch (_: JSONException) {
            emptyList()
        }
    }
}
