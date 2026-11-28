package com.taptap.ping

/**
 * Result text formats — same as the TaptapPing Magisk module
 * (proxy-ok.txt / proxy-fail.txt). The working list is sorted
 * fastest-first; the bare form is the pasteable input form.
 */
object ResultFormat {
    /** `<entry> <ms>ms <proto>` — one line per working entry, fastest first. */
    fun proxyOkLines(results: List<CheckResult>, proto: String): String {
        val ok = results.filter { it.status == CheckStatus.OK }
            .sortedBy { it.msMs ?: Long.MAX_VALUE }
        return ok.joinToString("\n") { "${it.entry} ${it.msMs}ms $proto" } +
            if (ok.isEmpty()) "" else "\n"
    }

    /**
     * ips.yaml form — paste directly into ips.yaml (or back into the
     * list editor, which accepts the same format). Fastest first.
     */
    fun yamlWorkingEntries(results: List<CheckResult>): String {
        val ok = results.filter { it.status == CheckStatus.OK }
            .sortedBy { it.msMs ?: Long.MAX_VALUE }
        if (ok.isEmpty()) return ""
        return buildString {
            append("# TaptapPing — IP/domain yang jalan (hasil cek).\n")
            append("ips:\n")
            for (r in ok) append("  - ").append(r.entry).append("\n")
        }
    }

    /** `<entry> <proto>-fail` / `<entry> ping-fail` — kept for parity. */
    fun proxyFailLines(results: List<CheckResult>, proto: String): String {
        val fail = results.filter { it.status == CheckStatus.FAIL }
        return fail.joinToString("\n") { "${it.entry} $proto-fail" } +
            if (fail.isEmpty()) "" else "\n"
    }
}
