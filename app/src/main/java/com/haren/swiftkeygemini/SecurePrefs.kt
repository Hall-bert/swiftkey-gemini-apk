package com.haren.swiftkeygemini

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

class SecurePrefs(context: Context) {
    private val fallbackPrefs = context.getSharedPreferences("gemini_fallback_prefs", Context.MODE_PRIVATE)

    private val prefs by lazy {
        runCatching {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "gemini_secure_prefs",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        }.getOrElse { fallbackPrefs }
    }

    var apiKey: String
        get() = prefs.getString("api_key", "").orEmpty()
        set(value) = prefs.edit().putString("api_key", value.trim()).apply()

    var model: String
        get() = prefs.getString("model", "gemini-3.1-flash-lite").orEmpty().ifBlank { "gemini-3.1-flash-lite" }
        set(value) = prefs.edit().putString("model", value.trim().lowercase().removePrefix("models/").ifBlank { "gemini-3.1-flash-lite" }).apply()
}
