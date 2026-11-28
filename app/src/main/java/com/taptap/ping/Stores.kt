package com.taptap.ping

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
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

    // --- account list (v1.0.3: AKUN tab) ---
    /**
     * The account list. First call with no saved list migrates the
     * old single "template" key: if it holds credentials it becomes
     * the first account and is selected. The old key is left
     * untouched afterwards — the list is the source of truth.
     */
    fun loadAccounts(): MutableList<ProfileItem> {
        val json = prefs.getString(KEY_ACCOUNTS, null)
        if (!json.isNullOrBlank()) {
            runCatching {
                gson.fromJson<List<ProfileItem>>(
                    json,
                    object : TypeToken<List<ProfileItem>>() {}.type,
                )
            }.getOrNull()?.let { return it.toMutableList() }
        }
        val seeded = seedFromLegacy(loadTemplate())
        if (seeded.isNotEmpty()) {
            saveAccounts(seeded)
            saveSelectedGuid(seeded.first().guid)
        }
        return seeded.toMutableList()
    }

    fun saveAccounts(accounts: List<ProfileItem>) {
        prefs.edit().putString(KEY_ACCOUNTS, gson.toJson(accounts)).apply()
    }

    fun loadSelectedGuid(): String? = prefs.getString(KEY_SELECTED_ACCOUNT, null)

    fun saveSelectedGuid(guid: String?) {
        prefs.edit().putString(KEY_SELECTED_ACCOUNT, guid).apply()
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
        private const val KEY_ACCOUNTS = "accounts"
        private const val KEY_SELECTED_ACCOUNT = "selected_account"
        private const val KEY_MODE = "check_mode"
        private const val KEY_CONCURRENCY = "concurrency"
        const val IPS_FILE = "ips.txt"

        /**
         * Legacy migration (v1.0.3): the old single template becomes
         * the first account only when it actually holds credentials
         * (uuid/password non-blank); a blank default template seeds
         * nothing, so a fresh install starts with an empty list.
         */
        fun seedFromLegacy(template: ProfileItem): List<ProfileItem> =
            if (template.uuid.isNotBlank() || template.password.isNotBlank()) {
                listOf(template)
            } else {
                emptyList()
            }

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
