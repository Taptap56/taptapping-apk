package com.taptap.ping

/**
 * IP/domain list parsing — same rules as the TaptapPing Magisk
 * module (`loadIPs()` in backend/main.go + `check-proxy.sh`):
 * strip `#…` comments and the `ips:` / `- ` prefixes, drop empty
 * lines, de-duplicate, keep order, store verbatim (never resolved).
 * Accepts IPv4 literals or hostnames.
 */
object IpList {
    private val IPV4 = Regex(
        """^(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\.(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\.(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)\.(25[0-5]|2[0-4][0-9]|[01]?[0-9][0-9]?)$"""
    )
    private val HOSTNAME = Regex(
        """^(?=.{1,253}$)([a-zA-Z0-9]([a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\.)+[a-zA-Z]{2,}$"""
    )

    fun isValid(entry: String): Boolean =
        IPV4.matches(entry) || HOSTNAME.matches(entry)

    /** Parse list text; returns (valid entries in order, invalid lines). */
    fun parse(text: String): Pair<List<String>, List<String>> {
        val valid = ArrayList<String>()
        val invalid = ArrayList<String>()
        val seen = HashSet<String>()
        for (raw in text.lines()) {
            var line = raw.substringBefore("#").trim()
            if (line.isEmpty() || line == "ips:") continue
            if (line.startsWith("- ")) line = line.substring(2).trim()
            if (line.isEmpty()) continue
            if (!isValid(line)) {
                invalid += line
                continue
            }
            if (seen.add(line)) valid += line
        }
        return valid to invalid
    }

    /** One entry per line — the pasteable input form (ips-working.txt). */
    fun toText(entries: List<String>): String =
        entries.joinToString("\n") + if (entries.isEmpty()) "" else "\n"

    /** The Magisk ips.yaml form (`ips:` + `  - <entry>` lines). */
    fun toYaml(entries: List<String>): String = buildString {
        append("# TaptapPing — daftar IP/domain yang mau dicek (satu per baris).\n")
        append("ips:\n")
        for (e in entries) append("  - ").append(e).append("\n")
    }
}
