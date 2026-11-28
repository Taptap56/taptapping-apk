package com.taptap.ping

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.taptap.ping.engine.core.LinkParser
import com.taptap.ping.engine.data.ConfigType
import com.taptap.ping.engine.data.ProfileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * TaptapPing APK v1.0.1 — standalone IP/domain checker.
 *
 * Checks each list entry as a proxy address using the TaptapNG
 * in-app engine (probe dial, no primer, no Magisk, no core).
 * Results are copyable: whole working list, bare entries, or one
 * tap per item.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var stores: Stores
    private lateinit var runner: CheckRunner
    private lateinit var adapter: ItemAdapter

    private var template: ProfileItem = Stores.defaultTemplate()
    private var mode: CheckMode = CheckMode.WS
    private var entries: List<String> = emptyList()

    private lateinit var tvAccount: TextView
    private lateinit var tvListInfo: TextView
    private lateinit var tvProgress: TextView
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private lateinit var btnCopyOk: Button
    private lateinit var btnCopyBare: Button
    private lateinit var btnModeWs: Button
    private lateinit var btnModeOnering: Button
    private lateinit var btnModeSni: Button
    private lateinit var spConcurrency: Spinner

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        stores = Stores(this)
        runner = CheckRunner(lifecycleScope)

        template = stores.loadTemplate()
        mode = stores.loadMode()
        entries = stores.loadIpList()
        if (entries.isEmpty() && !stores.hasIpList()) {
            // First run: bundle the 249-IP Cloudflare list.
            entries = loadAssetList("ips-default.txt")
            stores.saveIpList(entries)
        }

        tvAccount = findViewById(R.id.tvAccount)
        tvListInfo = findViewById(R.id.tvListInfo)
        tvProgress = findViewById(R.id.tvProgress)
        btnStart = findViewById(R.id.btnStart)
        btnStop = findViewById(R.id.btnStop)
        btnCopyOk = findViewById(R.id.btnCopyOk)
        btnCopyBare = findViewById(R.id.btnCopyBare)
        btnModeWs = findViewById(R.id.btnModeWs)
        btnModeOnering = findViewById(R.id.btnModeOnering)
        btnModeSni = findViewById(R.id.btnModeSni)
        spConcurrency = findViewById(R.id.spConcurrency)

        val rv = findViewById<RecyclerView>(R.id.rvItems)
        rv.layoutManager = LinearLayoutManager(this)
        adapter = ItemAdapter(emptyList()) { result ->
            copyText(result.entry, "Disalin: ${result.entry}")
        }
        rv.adapter = adapter

        val concAdapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item,
            listOf(1, 2, 4, 8, 16),
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        spConcurrency.adapter = concAdapter
        spConcurrency.setSelection(
            listOf(1, 2, 4, 8, 16).indexOf(stores.loadConcurrency()).coerceAtLeast(0)
        )
        spConcurrency.onItemSelectedListener = object : SimpleItemSelectedListener() {
            override fun onSelected(position: Int) {
                stores.saveConcurrency(listOf(1, 2, 4, 8, 16)[position])
            }
        }

        findViewById<Button>(R.id.btnAccount).setOnClickListener { showAccountDialog() }
        findViewById<Button>(R.id.btnImport).setOnClickListener { showImportDialog() }
        // v1.0.1: the same actions in the fixed bottom row, so Import
        // link is always reachable without scrolling.
        findViewById<Button>(R.id.btnAccountBottom).setOnClickListener { showAccountDialog() }
        findViewById<Button>(R.id.btnImportBottom).setOnClickListener { showImportDialog() }
        findViewById<Button>(R.id.btnEditList).setOnClickListener { showEditListDialog() }
        findViewById<Button>(R.id.btnLoadDefault).setOnClickListener {
            confirmLoad("Muat daftar bawaan 249 IP Cloudflare? Daftar sekarang diganti.") {
                entries = loadAssetList("ips-default.txt")
                stores.saveIpList(entries)
                refreshList()
                toast("Daftar 249 IP dimuat")
            }
        }
        findViewById<Button>(R.id.btnLoadBugs).setOnClickListener {
            confirmLoad("Muat daftar 16 bug domain? Daftar sekarang diganti (pakai mode Onering/SNI).") {
                entries = loadAssetList("bugs-16.txt")
                stores.saveIpList(entries)
                refreshList()
                toast("Daftar 16 bug dimuat — pakai mode Onering/SNI")
            }
        }
        btnModeWs.setOnClickListener { setMode(CheckMode.WS) }
        btnModeOnering.setOnClickListener { setMode(CheckMode.ONERING) }
        btnModeSni.setOnClickListener { setMode(CheckMode.SNI) }

        btnStart.setOnClickListener { startCheck() }
        btnStop.setOnClickListener { stopCheck() }
        btnCopyOk.setOnClickListener {
            val proto = protoLabel(template)
            val text = ResultFormat.proxyOkLines(runner.results, proto)
            if (text.isBlank()) toast("Belum ada yang jalan") else copyText(text, "Hasil jalan disalin")
        }
        btnCopyBare.setOnClickListener {
            val text = ResultFormat.yamlWorkingEntries(runner.results)
            if (text.isBlank()) toast("Belum ada yang jalan") else copyText(text, "IP jalan disalin (format ips.yaml)")
        }

        refreshAccount()
        refreshModeButtons()
        refreshList()
    }

    // --- list / progress ---

    private fun refreshList() {
        tvListInfo.text = "Daftar: ${entries.size}"
        adapter.setItems(entries.map { CheckResult(it) })
        updateProgress()
    }

    private fun updateProgress() {
        val done = runner.results.count { it.status == CheckStatus.OK || it.status == CheckStatus.FAIL }
        val ok = runner.results.count { it.status == CheckStatus.OK }
        tvProgress.text = "$done/${runner.results.size} · $ok jalan"
    }

    private fun refreshAccount() {
        val hasCreds = when (template.configType) {
            ConfigType.VMESS, ConfigType.VLESS -> template.uuid.isNotBlank()
            ConfigType.TROJAN, ConfigType.SHADOWSOCKS -> template.password.isNotBlank()
            else -> false
        }
        val label = if (hasCreds) {
            "Akun: ${protoLabel(template)} ${template.address.ifBlank { template.sni.ifBlank { template.host } }}:${template.port} · ${template.network} ${if (template.tls) "TLS" else ""}"
        } else {
            "Akun: belum diisi — Import link dulu"
        }
        tvAccount.text = label
    }

    private fun protoLabel(item: ProfileItem): String = when (item.configType) {
        ConfigType.VMESS -> "vmess"
        ConfigType.VLESS -> "vless"
        ConfigType.TROJAN -> "trojan"
        ConfigType.SHADOWSOCKS -> "ss"
        else -> "vmess"
    }

    // --- modes ---

    private fun setMode(m: CheckMode) {
        if (runner.running) {
            toast("Berhentikan cek dulu")
            return
        }
        mode = m
        stores.saveMode(m)
        refreshModeButtons()
    }

    private fun refreshModeButtons() {
        val sel = ColorStateList.valueOf(Color.parseColor("#0F766E"))
        val unsel = ColorStateList.valueOf(Color.parseColor("#9E9E9E"))
        btnModeWs.backgroundTintList = if (mode == CheckMode.WS) sel else unsel
        btnModeOnering.backgroundTintList = if (mode == CheckMode.ONERING) sel else unsel
        btnModeSni.backgroundTintList = if (mode == CheckMode.SNI) sel else unsel
    }

    // --- check ---

    private fun startCheck() {
        if (runner.running) return
        if (entries.isEmpty()) {
            toast("Daftar kosong — isi dulu")
            return
        }
        val credErr = when (template.configType) {
            ConfigType.VMESS, ConfigType.VLESS ->
                if (template.uuid.isBlank()) "UUID akun kosong — Import link dulu" else null
            ConfigType.TROJAN, ConfigType.SHADOWSOCKS ->
                if (template.password.isBlank()) "Password akun kosong — Import link dulu" else null
            else -> "Protokol akun belum didukung"
        }
        if (credErr != null) {
            toast(credErr)
            return
        }
        modeError(template, mode)?.let {
            toast(it)
            return
        }
        btnStart.isEnabled = false
        btnStop.isEnabled = true
        adapter.setItems(entries.map { CheckResult(it) })
        updateProgress()
        // Direct-dial gate (off the main thread — the cellular request
        // waits up to 8 s). If a VPN is active and no physical network
        // can be bound, do NOT start: the check would run through the
        // tunnel and every IP would look "working".
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { NetworkBypass.install(this@MainActivity) }
            if (!ok) {
                btnStart.isEnabled = true
                btnStop.isEnabled = false
                toast("VPN aktif (TB/TC) dan bypass gagal — matikan TB/TC dulu, lalu cek lagi")
                return@launch
            }
            runner.start(
                items = entries,
                template = template,
                mode = mode,
                concurrency = stores.loadConcurrency(),
                onItemUpdate = { result ->
                    adapter.update(result)
                    updateProgress()
                },
                onFinished = {
                    NetworkBypass.uninstall()
                    btnStart.isEnabled = true
                    btnStop.isEnabled = false
                    saveResultFiles()
                    updateProgress()
                    val okCount = runner.results.count { it.status == CheckStatus.OK }
                    toast("Selesai: $okCount/${entries.size} jalan")
                },
            )
        }
    }

    private fun stopCheck() {
        lifecycleScope.launch {
            runner.awaitStop()
            NetworkBypass.uninstall()
            btnStart.isEnabled = true
            btnStop.isEnabled = false
            saveResultFiles()
            updateProgress()
            toast("Cek dihentikan")
        }
    }

    override fun onDestroy() {
        NetworkBypass.uninstall()
        super.onDestroy()
    }

    private fun saveResultFiles() {
        val proto = protoLabel(template)
        File(filesDir, "proxy-ok.txt")
            .writeText(ResultFormat.proxyOkLines(runner.results, proto))
        File(filesDir, "proxy-fail.txt")
            .writeText(ResultFormat.proxyFailLines(runner.results, proto))
    }

    // --- dialogs ---

    private fun showImportDialog() {
        val et = EditText(this).apply {
            hint = "Tempel link vmess:// / vless:// / trojan:// / ss://"
            minLines = 3
        }
        AlertDialog.Builder(this)
            .setTitle("Import link")
            .setView(et)
            .setPositiveButton("Import") { _, _ ->
                val text = et.text.toString().trim()
                val item = LinkParser.parse(text)
                    ?: LinkParser.parseBatch(text).firstOrNull()
                if (item == null) {
                    toast("Link tidak dikenali")
                    return@setPositiveButton
                }
                // The link's address is the REAL domain; the test
                // address always comes from Daftar IP (Magisk parity).
                template = item.copy(
                    remarks = item.remarks.ifBlank { "Taptap edukasi" },
                )
                stores.saveTemplate(template)
                refreshAccount()
                toast("Akun diimpor: ${template.remarks}")
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showEditListDialog() {
        val et = EditText(this).apply {
            setText(IpList.toText(entries))
            minLines = 10
        }
        AlertDialog.Builder(this)
            .setTitle("Daftar IP/domain (satu per baris)")
            .setView(et)
            .setPositiveButton("Simpan") { _, _ ->
                val (valid, invalid) = IpList.parse(et.text.toString())
                if (invalid.isNotEmpty()) {
                    toast("${invalid.size} baris tidak valid, dilewati")
                }
                entries = valid
                stores.saveIpList(entries)
                refreshList()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showAccountDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_account, null)
        val spProto = view.findViewById<Spinner>(R.id.spProto)
        val spNetwork = view.findViewById<Spinner>(R.id.spNetwork)
        val etAddress = view.findViewById<EditText>(R.id.etAddress)
        val etPort = view.findViewById<EditText>(R.id.etPort)
        val etSecret = view.findViewById<EditText>(R.id.etSecret)
        val etMethod = view.findViewById<EditText>(R.id.etMethod)
        val etHost = view.findViewById<EditText>(R.id.etHost)
        val etPath = view.findViewById<EditText>(R.id.etPath)
        val etSni = view.findViewById<EditText>(R.id.etSni)
        val cbTls = view.findViewById<CheckBox>(R.id.cbTls)

        val protos = listOf("vmess", "vless", "trojan", "ss")
        spProto.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, protos)
            .apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val nets = listOf("tcp", "ws", "httpupgrade")
        spNetwork.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, nets)
            .apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        spProto.setSelection(protos.indexOf(protoLabel(template)).coerceAtLeast(0))
        spNetwork.setSelection(nets.indexOf(template.network.ifBlank { "ws" }).coerceAtLeast(0))
        etAddress.setText(template.address)
        etPort.setText(template.port.toString())
        etSecret.setText(
            if (template.configType == ConfigType.VMESS || template.configType == ConfigType.VLESS) template.uuid
            else template.password
        )
        etMethod.setText(template.method)
        etHost.setText(template.host)
        etPath.setText(template.path)
        etSni.setText(template.sni)
        cbTls.isChecked = template.tls

        AlertDialog.Builder(this)
            .setTitle("Edit akun")
            .setView(view)
            .setPositiveButton("Simpan") { _, _ ->
                val proto = when (protos[spProto.selectedItemPosition]) {
                    "vless" -> ConfigType.VLESS
                    "trojan" -> ConfigType.TROJAN
                    "ss" -> ConfigType.SHADOWSOCKS
                    else -> ConfigType.VMESS
                }
                val secret = etSecret.text.toString()
                template = template.copy(
                    configType = proto,
                    address = etAddress.text.toString().trim(),
                    port = etPort.text.toString().toIntOrNull() ?: 443,
                    uuid = if (proto == ConfigType.VMESS || proto == ConfigType.VLESS) secret else "",
                    password = if (proto == ConfigType.TROJAN || proto == ConfigType.SHADOWSOCKS) secret else "",
                    method = etMethod.text.toString().trim(),
                    network = nets[spNetwork.selectedItemPosition],
                    host = etHost.text.toString().trim(),
                    path = etPath.text.toString().trim().ifBlank { "/vmess" },
                    sni = etSni.text.toString().trim(),
                    tls = cbTls.isChecked,
                )
                stores.saveTemplate(template)
                refreshAccount()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmLoad(msg: String, onYes: () -> Unit) {
        AlertDialog.Builder(this)
            .setMessage(msg)
            .setPositiveButton("Ya") { _, _ -> onYes() }
            .setNegativeButton("Batal", null)
            .show()
    }

    // --- helpers ---

    private fun loadAssetList(name: String): List<String> {
        val text = runCatching {
            assets.open(name).bufferedReader().readText()
        }.getOrElse { "" }
        return IpList.parse(text).first
    }

    private fun copyText(text: String, msg: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("taptapping", text))
        toast(msg)
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    // --- adapter ---

    private class ItemAdapter(
        private var items: List<CheckResult>,
        private val onTap: (CheckResult) -> Unit,
    ) : RecyclerView.Adapter<ItemAdapter.VH>() {

        class VH(view: View) : RecyclerView.ViewHolder(view) {
            val tvEntry: TextView = view.findViewById(R.id.tvEntry)
            val tvResult: TextView = view.findViewById(R.id.tvResult)
        }

        fun setItems(newItems: List<CheckResult>) {
            items = newItems
            notifyDataSetChanged()
        }

        fun update(result: CheckResult) {
            val idx = items.indexOfFirst { it.entry == result.entry }
            if (idx >= 0) {
                items = items.toMutableList().also { it[idx] = result }
                notifyItemChanged(idx)
            }
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_check, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val r = items[position]
            holder.tvEntry.text = r.entry
            when (r.status) {
                CheckStatus.PENDING -> {
                    holder.tvResult.text = "—"
                    holder.tvResult.setTextColor(Color.GRAY)
                }
                CheckStatus.RUNNING -> {
                    holder.tvResult.text = "cek…"
                    holder.tvResult.setTextColor(Color.parseColor("#1565C0"))
                }
                CheckStatus.OK -> {
                    holder.tvResult.text = if (r.transportOnly) {
                        "${r.msMs}ms (transport)"
                    } else {
                        "${r.msMs}ms"
                    }
                    holder.tvResult.setTextColor(Color.parseColor("#2E7D32"))
                }
                CheckStatus.FAIL -> {
                    holder.tvResult.text = r.stage ?: "gagal"
                    holder.tvResult.setTextColor(Color.parseColor("#C62828"))
                }
            }
            holder.itemView.setOnClickListener { onTap(r) }
        }

        override fun getItemCount(): Int = items.size
    }

    private abstract class SimpleItemSelectedListener :
        android.widget.AdapterView.OnItemSelectedListener {
        override fun onItemSelected(
            parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long,
        ) = onSelected(position)

        override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
        abstract fun onSelected(position: Int)
    }
}
