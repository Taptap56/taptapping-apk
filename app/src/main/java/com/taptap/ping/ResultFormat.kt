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

    /** Bare working entries, one per line, fastest first. */
    fun bareWorkingEntries(results: List<CheckResult>): String {
        val ok = results.filter { it.status == CheckStatus.OK }
            .sortedBy { it.msMs ?: Long.MAX_VALUE }
        return ok.joinToString("\n") { it.entry } +
            if (ok.isEmpty()) "" else "\n"
    }

    /** `<entry> <proto>-fail` / `<entry> ping-fail` — kept for parity. */
    fun proxyFailLines(results: List<CheckResult>, proto: String): String {
        val fail = results.filter { it.status == CheckStatus.FAIL }
        return fail.joinToString("\n") { "${it.entry} $proto-fail" } +
            if (fail.isEmpty()) "" else "\n"
    }
}
