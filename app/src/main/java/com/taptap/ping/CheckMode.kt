package com.taptap.ping

import com.taptap.ping.engine.data.ConfigType
import com.taptap.ping.engine.data.ProfileItem

/**
 * Check modes — same semantics as the TaptapPing Magisk module
 * (v1.6.4, check-proxy.sh). Only `address`, SNI and WS Host change
 * per mode; everything else comes from the template unchanged.
 * v1.0.9: a gRPC template is accepted too — address/port/
 * serviceName/TLS stay from the account, the gRPC authority is
 * replaced by the bug/SNI being checked.
 */
enum class CheckMode(val id: String, val label: String) {
    WS("ws", "WS"),
    ONERING("onering", "Onering"),
    SNI("sni", "SNI");

    companion object {
        fun fromId(id: String?): CheckMode =
            entries.firstOrNull { it.id == id } ?: WS
    }
}

/**
 * The real domain of the template entry — Magisk `REAL`: the
 * `server` field, else `sni`, else `host`.
 */
fun realDomainOf(template: ProfileItem): String =
    template.address.ifBlank { template.sni.ifBlank { template.host } }

/**
 * Validate a template for Onering/SNI mode. Mirrors the Magisk
 * script, which exits 1 unless: TLS=1, net=ws, proto
 * vmess/vless/trojan, REAL non-empty. v1.0.9: net=grpc is also
 * accepted (authority carries the bug/SNI). Returns an error
 * string, or null when the mode can run.
 */
fun modeError(template: ProfileItem, mode: CheckMode): String? {
    if (mode == CheckMode.WS) return null
    val real = realDomainOf(template)
    if (real.isBlank()) return "Domain asli (address/sni/host) kosong — isi akun dulu"
    if (!template.tls) return "Mode ${mode.label} butuh TLS=1 di akun"
    if (template.network.ifBlank { "tcp" }.lowercase() !in setOf("ws", "grpc")) {
        return "Mode ${mode.label} butuh network ws atau grpc di akun"
    }
    if (template.configType !in setOf(ConfigType.VMESS, ConfigType.VLESS, ConfigType.TROJAN)) {
        return "Mode ${mode.label} hanya untuk VMess/VLESS/Trojan"
    }
    return null
}

/**
 * Build the candidate entry for one list item, per mode.
 *
 * - WS: the item IS the address (template `server` ignored).
 * - Onering: the item is the bug domain; address = REAL, SNI = REAL,
 *   bug hidden in TLS ext 0xff00 (engine OneringTls). Fingerprint is
 *   forced to chrome when empty (Magisk parity).
 * - SNI: the item is the SNI; address = REAL; fingerprint as-is.
 *
 * gRPC template (v1.0.9): address/port/serviceName/TLS always stay
 * from the account in SNI/Onering mode (its address is the server
 * IP, not a CDN domain, so REAL substitution would break it);
 * the authority becomes the item. Onering keeps the account SNI
 * and hides the bug in ext 0xff00 as usual. WS mode still swaps
 * the address for the item and keeps the account authority.
 */
fun candidateFor(template: ProfileItem, mode: CheckMode, item: String): ProfileItem {
    val isGrpc = template.network.ifBlank { "tcp" }.lowercase() == "grpc"
    return when (mode) {
        CheckMode.WS -> template.copy(address = item)
        CheckMode.ONERING -> if (isGrpc) {
            template.copy(
                authority = item,
                oneringEnabled = true,
                oneringBug = item,
                fingerprint = template.fingerprint.ifBlank { "chrome" },
            )
        } else {
            val real = realDomainOf(template)
            template.copy(
                address = real,
                sni = real,
                oneringEnabled = true,
                oneringBug = item,
                fingerprint = template.fingerprint.ifBlank { "chrome" },
            )
        }
        CheckMode.SNI -> if (isGrpc) {
            template.copy(sni = item, authority = item)
        } else {
            val real = realDomainOf(template)
            template.copy(address = real, sni = item)
        }
    }
}
