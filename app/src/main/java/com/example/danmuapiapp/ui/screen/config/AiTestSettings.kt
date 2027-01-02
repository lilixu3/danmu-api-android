package com.example.danmuapiapp.ui.screen.config

import org.json.JSONObject

internal data class AiTestSettings(
    val protocols: List<String>,
    val provider: String,
    val baseUrl: String,
    val model: String
) {
    fun payload(key: String): JSONObject = JSONObject().apply {
        put("aiApiKey", key.trim())
        if (protocols.isNotEmpty()) put("aiProvider", provider.trim().ifBlank { "openai" })
        baseUrl.trim().takeIf { it.isNotEmpty() }?.let { put("aiBaseUrl", it) }
        model.trim().takeIf { it.isNotEmpty() }?.let { put("aiModel", it) }
    }
}
