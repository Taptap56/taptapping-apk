package com.taptap.ping

import android.content.Context
import com.google.gson.Gson
import com.taptap.ping.engine.data.ConfigType
import com.taptap.ping.engine.data.ProfileItem

/**
 * Persistence: template account + settings in SharedPreferences
 * (Gson JSON for the ProfileItem), IP list as a plain-text file
 * (one entry per line) in internal storage.
 *
 * The template's uuid/password are credentials — they are stored
 * locally only, never logged, never sent anywhere.
 */
class Stores(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val filesDir = context.filesDir
    private val gson = Gson()

    // --- template account ---
    fun loadTemplate(): ProfileItem {
        val json = prefs.getString(KEY_TEMPLATE, null)
        if (!json.isNullOrBlank()) {
            runCatching { gson.fromJson(json, ProfileItem::class.java) }.getOrNull()
                ?.let { return it }
        }
        return defaultTemplate()
    }

    fun saveTemplate(item: ProfileItem) {
        prefs.edit().putString(KEY_TEMPLATE, gson.toJson(item)).apply()
    }

    // --- settings ---
    fun loadMode(): CheckMode = CheckMode.fromId(prefs.getString(KEY_MODE, null))
    fun saveMode(mode: CheckMode) {
        prefs.edit().putString(KEY_MODE, mode.id).apply()
    }

    fun loadConcurrency(): Int = prefs.getInt(KEY_CONCURRENCY, 8).coerceIn(1, 16)
    fun saveConcurrency(n: Int) {
        prefs.edit().putInt(KEY_CONCURRENCY, n.coerceIn(1, 16)).apply()
    }

    // --- IP/domain list ---
    fun loadIpList(): List<String> {
        val file = java.io.File(filesDir, IPS_FILE)
        if (!file.exists()) return emptyList()
        return IpList.parse(file.readText()).first
    }

    fun saveIpList(entries: List<String>) {
        java.io.File(filesDir, IPS_FILE).writeText(IpList.toText(entries))
    }

    fun hasIpList(): Boolean = java.io.File(filesDir, IPS_FILE).exists()

    companion object {
        private const val PREFS = "taptapping"
        private const val KEY_TEMPLATE = "template"
        private const val KEY_MODE = "check_mode"
        private const val KEY_CONCURRENCY = "concurrency"
        const val IPS_FILE = "ips.txt"

        /**
         * Default template — Magisk defaults, except sni/host are
         * left blank: the user imports their own link (or fills the
         * account) instead of inheriting another provider's domain.
         */
        fun defaultTemplate(): ProfileItem = ProfileItem(
            remarks = "Taptap edukasi",
            configType = ConfigType.VMESS,
            address = "",
            port = 443,
            uuid = "",
            alterId = 0,
            security = "auto",
            network = "ws",
            host = "",
            path = "/vmess",
            tls = true,
            sni = "",
            fingerprint = "chrome",
        )
    }
}
