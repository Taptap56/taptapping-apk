package com.taptap.ping

import com.taptap.ping.engine.core.ServerTester
import com.taptap.ping.engine.core.proto.DialWatchdog
import com.taptap.ping.engine.core.proto.ProbeBody
import com.taptap.ping.engine.core.proto.ProxyClientFactory
import com.taptap.ping.engine.core.proto.Transport
import com.taptap.ping.engine.data.ConfigType
import com.taptap.ping.engine.data.ProfileItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import android.os.SystemClock

enum class CheckStatus { PENDING, RUNNING, OK, FAIL }

/** One list item and its check result. */
data class CheckResult(
    val entry: String,
    var status: CheckStatus = CheckStatus.PENDING,
    /** Latency in ms (dial start → probe response header verified). */
    var msMs: Long? = null,
    /** Failure stage, e.g. "TLS gagal" — empty when OK. */
    var stage: String? = null,
    /**
     * Trojan/SS have no response handshake: "OK" only means the
     * transport is up and the header was written — the password is
     * NOT verified. VMess/VLESS OK is a full authenticated
     * handshake (the probe response header verified).
     */
    var transportOnly: Boolean = false,
)

/**
 * Bulk checker. For each list item it dials the template entry with
 * the item substituted per [CheckMode] (see [candidateFor]) and runs
 * the probe dial — [ProbeBody] first, then the protocol response
 * header (the same probe path as TaptapNG's `probeDial`). NO primer
 * is ever invoked, so a green result is honest.
 *
 * Concurrency is bounded by a semaphore (default 8, setting 1..16).
 * Each dial is bounded by a [DialWatchdog] (10 s) on top of the
 * engine's own per-stage timeouts (TCP 10 s, handshake 10 s).
 */
class CheckRunner(
    private val scope: CoroutineScope,
) {
    var results: List<CheckResult> = emptyList()
        private set

    private var job: Job? = null
    val running: Boolean get() = job?.isActive == true

    fun start(
        context: android.content.Context,
        items: List<String>,
        template: ProfileItem,
        mode: CheckMode,
        concurrency: Int,
        timeoutMs: Int = 10_000,
        onItemUpdate: (CheckResult) -> Unit,
        onFinished: () -> Unit,
    ) {
        stop()
        val list = items.map { CheckResult(it) }
        results = list
        job = scope.launch {
            NetworkBypass.install(context)
            try {
                val sem = Semaphore(concurrency.coerceIn(1, 16))
            val jobs = list.map { result ->
                async(Dispatchers.IO) {
                    sem.withPermit {
                        if (!isActive) return@async
                        result.status = CheckStatus.RUNNING
                        withContext(Dispatchers.Main) { onItemUpdate(result) }
                        val candidate = candidateFor(template, mode, result.entry)
                        val probe = probeOnce(candidate, timeoutMs)
                        result.status = if (probe.ok) CheckStatus.OK else CheckStatus.FAIL
                        result.msMs = probe.msMs
                        result.stage = probe.stage
                        result.transportOnly = probe.transportOnly
                        withContext(Dispatchers.Main) { onItemUpdate(result) }
                    }
                }
            }
            jobs.joinAll()
            withContext(Dispatchers.Main) { onFinished() }
            } finally {
                NetworkBypass.uninstall()
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    suspend fun awaitStop() {
        job?.cancelAndJoin()
        job = null
    }

    /** One probe dial. Returns Ok only when the probe completes. */
    fun probeOnce(item: ProfileItem, timeoutMs: Int = 10_000): ProbeOutcome {
        val start = SystemClock.elapsedRealtime()
        val watchdog = DialWatchdog(timeoutMs.toLong())
        Transport.setThreadWatchdog(watchdog)
        try {
            watchdog.start()
            val client = ProxyClientFactory.create(item)
            try {
                // Probe dial: header + probe body, then the response
                // header is read eagerly (VMess/VLESS). A returned
                // stream is proof of auth — unlike the relay dial,
                // whose header is read lazily.
                val stream = client.dial(item.address, item.port, ProbeBody.forEntry(item))
                try {
                    stream.close()
                } catch (_: Exception) {
                }
                val ms = SystemClock.elapsedRealtime() - start
                val transportOnly = item.configType == ConfigType.TROJAN ||
                    item.configType == ConfigType.SHADOWSOCKS
                return ProbeOutcome(ok = true, msMs = ms, transportOnly = transportOnly)
            } finally {
                runCatching { client.close() }
            }
        } catch (e: Exception) {
            val failure = Transport.preferWatchdogFailure(e)
            return ProbeOutcome(ok = false, stage = ServerTester.stageOf(failure))
        } finally {
            watchdog.stop()
            Transport.setThreadWatchdog(null)
        }
    }

    data class ProbeOutcome(
        val ok: Boolean,
        val msMs: Long? = null,
        val stage: String? = null,
        val transportOnly: Boolean = false,
    )
}
