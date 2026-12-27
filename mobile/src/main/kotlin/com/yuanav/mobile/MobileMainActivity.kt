/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.mobile

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.switchmaterial.SwitchMaterial
import com.yuanav.linkresolver.GoogleMapsLinkResolver
import com.yuanav.protocol.BoundedPendingShareQueue
import com.yuanav.protocol.ProtocolCrypto
import com.yuanav.protocol.SendResult
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.BleCapabilityInspector
import com.yuanav.transport.ble.BleMobileGattClient
import com.yuanav.transport.ble.BleSendOutcome
import com.yuanav.transport.ble.DiscoveredBleHeadunit
import com.yuanav.transport.ble.LocalDeviceIdentityStore
import com.yuanav.transport.ble.TrustedPeerRecord
import com.yuanav.transport.lan.LanFallbackInfo
import com.yuanav.transport.lan.LanMobileFallbackClient
import com.yuanav.updater.AppVariantTarget
import com.yuanav.updater.AvailableUpdate
import com.yuanav.updater.GitHubPrivateUpdater
import com.yuanav.updater.KeystorePatStore
import com.yuanav.updater.UpdateChannel
import com.yuanav.updater.UpdateCheckResult
import com.yuanav.updater.UpdateDownloadResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/**
 * YuaNav Mobile companion app (v0.1.0-alpha.2).
 *
 * - Receives Google Maps ACTION_SEND (text/plain) raw text & URL verbatim.
 * - Permanently pairs once via 6-digit SAS + atomic PAIR_COMMIT/ACK; subsequent shares
 *   automatically locate the default headunit across BLE RPA rotations, authenticate silently
 *   with fresh forward-secret SessionKeys, and show success ONLY after encrypted ACK.
 * - Includes bounded, expiring, cancellable pending-share queue & Private GitHub updater.
 */
class MobileMainActivity : AppCompatActivity() {

    private lateinit var etRawShareText: EditText
    private lateinit var tvExtractedUrlPreview: TextView
    private lateinit var rgAuthorizedPeers: RadioGroup
    private lateinit var tvEmptyPeers: TextView
    private lateinit var tvStatusLog: TextView
    private lateinit var tvPendingQueueBanner: TextView
    private lateinit var swAutoSend: SwitchMaterial
    private lateinit var btnSendToHeadunit: MaterialButton
    private lateinit var btnCancelTransfer: MaterialButton
    private lateinit var btnBackToMaps: MaterialButton
    private lateinit var btnRetryQueue: MaterialButton

    private lateinit var identityStore: LocalDeviceIdentityStore
    private lateinit var peerStore: AndroidKeystorePeerStore
    private lateinit var patStore: KeystorePatStore
    private lateinit var bleClient: BleMobileGattClient
    private lateinit var lanClient: LanMobileFallbackClient
    private val linkPreviewHelper = GoogleMapsLinkResolver()
    private val pendingQueue = BoundedPendingShareQueue(maxItems = 5, ttlMs = 10 * 60_000L)
    private val updater = GitHubPrivateUpdater()

    private var trustedPeers: List<TrustedPeerRecord> = emptyList()
    private var selectedPeerIdentityId: String? = null
    private var activeTransferJob: Job? = null
    private var launchedFromShareSheet: Boolean = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val denied = results.filterValues { !it }.keys
        if (denied.isNotEmpty()) {
            setStatus("缺少必要權限：${denied.joinToString()}")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mobile_main)

        identityStore = LocalDeviceIdentityStore(this, "YN-MOB")
        val localId = identityStore.getOrCreateIdentityId()
        peerStore = AndroidKeystorePeerStore(this)
        patStore = KeystorePatStore(this)
        bleClient = BleMobileGattClient(this, localId, Build.MODEL, peerStore)
        lanClient = LanMobileFallbackClient(localId, Build.MODEL)

        bindViews()
        setupListeners()
        refreshPeerList()
        refreshQueueUi()
        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    override fun onDestroy() {
        activeTransferJob?.cancel()
        bleClient.stopScan()
        bleClient.disconnect()
        super.onDestroy()
    }

    private fun bindViews() {
        etRawShareText = findViewById(R.id.etRawShareText)
        tvExtractedUrlPreview = findViewById(R.id.tvExtractedUrlPreview)
        rgAuthorizedPeers = findViewById(R.id.rgAuthorizedPeers)
        tvEmptyPeers = findViewById(R.id.tvEmptyPeers)
        tvStatusLog = findViewById(R.id.tvStatusLog)
        tvPendingQueueBanner = findViewById(R.id.tvPendingQueueBanner)
        swAutoSend = findViewById(R.id.swAutoSend)
        btnSendToHeadunit = findViewById(R.id.btnSendToHeadunit)
        btnCancelTransfer = findViewById(R.id.btnCancelTransfer)
        btnBackToMaps = findViewById(R.id.btnBackToMaps)
        btnRetryQueue = findViewById(R.id.btnRetryQueue)

        swAutoSend.isChecked = peerStore.autoSendToDefaultEnabled
    }

    private fun setupListeners() {
        etRawShareText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateUrlPreview(s?.toString() ?: "")
            }
        })

        swAutoSend.setOnCheckedChangeListener { _, isChecked ->
            peerStore.autoSendToDefaultEnabled = isChecked
        }

        btnSendToHeadunit.setOnClickListener { sendCurrentPayloadToSelectedPeer() }
        btnCancelTransfer.setOnClickListener {
            activeTransferJob?.cancel()
            bleClient.disconnect()
            setTransferUiBusy(false)
            setStatus("已取消傳送")
        }
        btnBackToMaps.setOnClickListener { finish() }
        btnRetryQueue.setOnClickListener { flushPendingQueue() }
        findViewById<MaterialButton>(R.id.btnScanBle).setOnClickListener { startBleDiscoveryDialog() }
        findViewById<MaterialButton>(R.id.btnPairLan).setOnClickListener { showLanFallbackPairDialog() }
        findViewById<MaterialButton>(R.id.btnSetDefault).setOnClickListener { setSelectedAsDefault() }
        findViewById<MaterialButton>(R.id.btnRevokePeer).setOnClickListener { revokeSelectedPeer() }
        findViewById<MaterialButton>(R.id.btnCheckUpdate).setOnClickListener { showUpdaterDialog() }
    }

    private fun handleShareIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            val fullRaw = if (!subject.isNullOrBlank() && !sharedText.contains(subject)) {
                "$subject\n$sharedText"
            } else {
                sharedText
            }
            launchedFromShareSheet = true
            btnBackToMaps.visibility = View.GONE
            etRawShareText.setText(fullRaw)
            updateUrlPreview(fullRaw)

            // P0-B: Automatic verbatim transfer to explicit default headunit if auto-send enabled!
            val defaultPeer = peerStore.getDefaultPeer()
            if (peerStore.autoSendToDefaultEnabled && defaultPeer != null) {
                selectedPeerIdentityId = defaultPeer.peerIdentityId
                val hasPerms = defaultPeer.transportType == "LAN" || hasBlePermissions()
                if (hasPerms) {
                    setStatus("已收到分享，正自動靜默連線預設車機「${defaultPeer.displayName}」...")
                    transmitToPeer(defaultPeer, buildVerbatimPayload(fullRaw))
                } else {
                    setStatus("已收到分享；請先授予藍牙權限以自動傳送至「${defaultPeer.displayName}」")
                    ensureBlePermissions()
                }
            } else if (trustedPeers.isEmpty()) {
                setStatus("已收到原始分享內容；請先配對一台車機（僅首次需核對六位數）")
            } else if (defaultPeer == null && trustedPeers.size > 1) {
                setStatus("已偵測到多台車機且未設預設值；請選擇目標車機並點擊傳送（不靜默猜測）")
            } else {
                setStatus("已收到 Google Maps 原始分享內容（自動傳送已關閉，請點擊傳送）")
            }
        }
    }

    private fun buildVerbatimPayload(rawText: String): ShareLinkPayload {
        val extracted = linkPreviewHelper.extractShareInput(rawText)
        return ShareLinkPayload(
            rawText = rawText,
            rawUrl = extracted.rawUrl,
            sentAtEpochMs = System.currentTimeMillis()
        )
    }

    private fun updateUrlPreview(raw: String) {
        val extracted = linkPreviewHelper.extractShareInput(raw)
        tvExtractedUrlPreview.text = if (extracted.rawUrl != null) {
            "偵測原始連結（原樣傳送）：${extracted.rawUrl}"
        } else if (raw.isBlank()) {
            ""
        } else {
            "未偵測到 https:// 連結（仍可原樣傳送文字由車機處理）"
        }
    }

    private fun refreshPeerList() {
        trustedPeers = peerStore.loadAllPeers()
        rgAuthorizedPeers.removeAllViews()
        tvEmptyPeers.visibility = if (trustedPeers.isEmpty()) View.VISIBLE else View.GONE

        val currentDefault = peerStore.getDefaultPeer()?.peerIdentityId
        trustedPeers.forEachIndexed { index, peer ->
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                val defTag = if (peer.peerIdentityId == currentDefault) " ★預設" else ""
                val modeTag = if (peer.transportType == "LAN") " [LAN 備援 — 非BLE]" else " [BLE GATT v2]"
                text = "${peer.displayName}$defTag$modeTag"
                setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) selectedPeerIdentityId = peer.peerIdentityId
                }
            }
            rgAuthorizedPeers.addView(rb)
            if (peer.peerIdentityId == currentDefault || (currentDefault == null && index == 0)) {
                rb.isChecked = true
                selectedPeerIdentityId = peer.peerIdentityId
            }
        }
    }

    private fun refreshQueueUi() {
        val active = pendingQueue.activeItems()
        if (active.isEmpty()) {
            tvPendingQueueBanner.visibility = View.GONE
            btnRetryQueue.visibility = View.GONE
        } else {
            tvPendingQueueBanner.visibility = View.VISIBLE
            btnRetryQueue.visibility = View.VISIBLE
            tvPendingQueueBanner.text = "待傳佇列：${active.size} 筆目的地（10 分鐘內有效，避免過期誤啟動）"
        }
    }

    private fun sendCurrentPayloadToSelectedPeer() {
        val rawText = etRawShareText.text?.toString()?.trim().orEmpty()
        if (rawText.isEmpty()) {
            Toast.makeText(this, "請先從 Google Maps 分享或輸入連結", Toast.LENGTH_SHORT).show()
            return
        }
        val peer = trustedPeers.firstOrNull { it.peerIdentityId == selectedPeerIdentityId }
        if (peer == null) {
            Toast.makeText(this, "請先配對並選擇已授權車機", Toast.LENGTH_SHORT).show()
            return
        }
        if (peer.transportType == "BLE" && !ensureBlePermissions()) return
        transmitToPeer(peer, buildVerbatimPayload(rawText))
    }

    private fun transmitToPeer(peer: TrustedPeerRecord, payload: ShareLinkPayload, queueIdToRemoveOnSuccess: Long? = null) {
        activeTransferJob?.cancel()
        setTransferUiBusy(true)
        btnBackToMaps.visibility = View.GONE

        activeTransferJob = lifecycleScope.launch {
            val startMs = System.currentTimeMillis()
            if (peer.transportType == "LAN") {
                setStatus("正在透過 LAN 備援（非 BLE）靜默驗證並傳送至 ${peer.displayName}...")
                val hostPort = peer.lastKnownAddress.split(":")
                val host = hostPort[0]
                val port = hostPort.getOrNull(1)?.toIntOrNull() ?: LanFallbackInfo.DEFAULT_PORT
                val res = lanClient.sendShareLinkOverLan(host, port, peer.toCredential(), payload)
                setTransferUiBusy(false)
                when (res) {
                    is SendResult.Acked -> {
                        queueIdToRemoveOnSuccess?.let { pendingQueue.remove(it) }
                        refreshQueueUi()
                        val elapsed = (System.currentTimeMillis() - startMs) / 1000.0
                        setStatus("已送達並收到車機加密 ACK（LAN 備援，%.1f 秒）".format(elapsed))
                        if (launchedFromShareSheet) btnBackToMaps.visibility = View.VISIBLE
                    }
                    else -> {
                        if (queueIdToRemoveOnSuccess == null) pendingQueue.enqueue(peer.peerIdentityId, payload)
                        refreshQueueUi()
                        val msg = if (res is SendResult.Failed) res.reason else "逾時未收到車機加密 ACK"
                        setStatus("LAN 備援傳送失敗（已加入待傳佇列）：$msg")
                    }
                }
                return@launch
            }

            // Primary BLE GATT v2 silent mutual auth + reliable encrypted transfer
            val outcome = bleClient.sendShareLinkToTrustedPeer(peer, payload) { progress ->
                runOnUiThread { setStatus(progress) }
            }
            setTransferUiBusy(false)
            when (outcome) {
                is BleSendOutcome.Delivered -> {
                    queueIdToRemoveOnSuccess?.let { pendingQueue.remove(it) }
                    refreshQueueUi()
                    val sec = outcome.elapsedMs / 1000.0
                    setStatus("傳送成功！已收到車機加密 ACK（%.1f 秒，無須重新配對）".format(sec))
                    if (launchedFromShareSheet) {
                        btnBackToMaps.visibility = View.VISIBLE
                    }
                }
                is BleSendOutcome.RePairRequired -> {
                    setStatus("需重新配對：${outcome.reason}")
                    AlertDialog.Builder(this@MobileMainActivity)
                        .setTitle("車機信任憑證已失效")
                        .setMessage("${outcome.reason}\n\n（常見原因：車機清除 App 資料或手動解除配對。正常重連不會觸發此畫面。）")
                        .setPositiveButton("重新掃描配對") { _, _ -> startBleDiscoveryDialog() }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                is BleSendOutcome.HeadunitUnreachable -> {
                    if (queueIdToRemoveOnSuccess == null) pendingQueue.enqueue(peer.peerIdentityId, payload)
                    refreshQueueUi()
                    setStatus("車機暫時無法連線（已暫存至待傳佇列，10 分鐘後自動過期）：${outcome.reason}")
                }
                is BleSendOutcome.Failed -> {
                    setStatus("傳送失敗：${outcome.reason}")
                }
            }
        }
    }

    private fun flushPendingQueue() {
        val next = pendingQueue.activeItems().firstOrNull() ?: run {
            refreshQueueUi()
            return
        }
        val peer = peerStore.findByIdentityId(next.targetPeerIdentityId)
        if (peer == null) {
            pendingQueue.remove(next.queueId)
            refreshQueueUi()
            setStatus("待傳項目的目標車機已解除配對，已安全移除")
            return
        }
        pendingQueue.markAttempt(next.queueId)
        val refreshedPayload = next.payload.copy(sentAtEpochMs = System.currentTimeMillis())
        transmitToPeer(peer, refreshedPayload, queueIdToRemoveOnSuccess = next.queueId)
    }

    private fun setTransferUiBusy(busy: Boolean) {
        btnSendToHeadunit.isEnabled = !busy
        btnCancelTransfer.visibility = if (busy) View.VISIBLE else View.GONE
    }

    private fun startBleDiscoveryDialog() {
        if (!ensureBlePermissions()) return
        val found = LinkedHashMap<String, DiscoveredBleHeadunit>()
        val names = ArrayList<String>()

        setStatus("BLE 掃描 YuaNav 車機中（首次配對，不影響通話/媒體音訊）...")
        bleClient.startScan(
            onFound = { hu ->
                if (!found.containsKey(hu.address)) {
                    found[hu.address] = hu
                    val hintLabel = hu.identityHintHex?.take(6) ?: hu.address.takeLast(5)
                    names.add("${hu.name} [ID:$hintLabel, ${hu.rssi} dBm]")
                }
            },
            onError = { err -> runOnUiThread { setStatus(err) } }
        )

        AlertDialog.Builder(this)
            .setTitle("BLE GATT 首次配對掃描中")
            .setMessage("請確認車機已開啟 YuaNav 並顯示「BLE v2 待命」。等待 2–3 秒後點擊「檢視結果」。")
            .setPositiveButton("檢視掃描結果") { _, _ ->
                bleClient.stopScan()
                if (found.isEmpty()) {
                    setStatus("未掃描到 YuaNav BLE 車機。若車機 MCU 不支援 BLE Peripheral，可改用 LAN 備援。")
                } else {
                    val list = found.values.toList()
                    AlertDialog.Builder(this)
                        .setTitle("選擇要永久配對的 BLE 車機")
                        .setItems(names.toTypedArray()) { _, idx -> pairOverBle(list[idx]) }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> bleClient.stopScan() }
            .show()
    }

    private fun pairOverBle(target: DiscoveredBleHeadunit) {
        setStatus("連線並進行首次 ECDH P-256 金鑰協商...")
        lifecycleScope.launch {
            val prompt = bleClient.initiateFirstTimePairing(target.address, target.name)
            if (prompt == null) {
                setStatus("BLE 首次配對握手失敗或逾時")
                return@launch
            }
            AlertDialog.Builder(this@MobileMainActivity)
                .setTitle("首次配對：確認 6 位數安全碼 (SAS)")
                .setMessage(
                    "車機：${prompt.headunitDisplayName}\n\n" +
                        "請核對車機畫面顯示相同的 6 位數安全碼：\n\n        ${prompt.sasCode}\n\n" +
                        "完成後長期信任金鑰將以 Android Keystore 加密保存，後續分享免再輸入或確認六位數。"
                )
                .setPositiveButton("驗證碼一致，永久授權") { _, _ ->
                    setStatus("等待車機端確認提交（原子配對提交中）...")
                    lifecycleScope.launch {
                        val committed = prompt.confirmAndCommit()
                        if (committed) {
                            refreshPeerList()
                            setStatus("已完成永久 BLE 配對：${prompt.headunitDisplayName}（之後將自動靜默重連）")
                        } else {
                            setStatus("配對未完成（車機端取消、逾時或驗證碼不符），未保存任何信任紀錄")
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel) { _, _ ->
                    bleClient.disconnect()
                    setStatus("已取消配對")
                }
                .show()
        }
    }

    private fun showLanFallbackPairDialog() {
        if (LanFallbackInfo.requiresLocalNetworkRuntimePermission() &&
            ContextCompat.checkSelfPermission(this, LanFallbackInfo.ANDROID_17_LOCAL_NETWORK_PERMISSION) != PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(arrayOf(LanFallbackInfo.ANDROID_17_LOCAL_NETWORK_PERMISSION))
        }

        val input = EditText(this).apply {
            hint = "車機區域 IP（例如 192.168.1.100）"
        }
        AlertDialog.Builder(this)
            .setTitle("LAN 備援首次配對")
            .setMessage("${getString(R.string.lan_fallback_badge)}\n\n請輸入車機設定畫面顯示的區域 IP：")
            .setView(input)
            .setPositiveButton("開始 ECDH 配對") { _, _ ->
                val host = input.text.toString().trim()
                if (host.isEmpty()) return@setPositiveButton
                pairOverLan(host, LanFallbackInfo.DEFAULT_PORT)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pairOverLan(host: String, port: Int) {
        setStatus("透過 LAN 備援連線 $host:$port 進行首次 ECDH 配對...")
        lifecycleScope.launch {
            val res = try {
                lanClient.startFirstPairOverLan(host, port)
            } catch (e: Exception) {
                setStatus("LAN 備援配對失敗：${e.message}")
                null
            } ?: return@launch

            AlertDialog.Builder(this@MobileMainActivity)
                .setTitle("確認 LAN 備援安全碼 (SAS)")
                .setMessage("${getString(R.string.lan_fallback_badge)}\n\n車機：${res.headunitDisplayName}\n請核對車機顯示相同 6 位數安全碼：\n\n        ${res.sasCode}")
                .setPositiveButton("確認永久授權") { _, _ ->
                    lifecycleScope.launch {
                        val committed = res.confirmAndCommit()
                        if (committed) {
                            val hintHex = ProtocolCrypto.bytesToHex(ProtocolCrypto.computeIdentityHint6(res.headunitIdentityId))
                            peerStore.saveTrustedPeer(
                                TrustedPeerRecord(
                                    peerIdentityId = res.headunitIdentityId,
                                    displayName = res.headunitDisplayName,
                                    transportType = "LAN",
                                    lastKnownAddress = "$host:$port",
                                    identityHintHex = hintHex,
                                    pairedAtEpochMs = System.currentTimeMillis(),
                                    lastConnectedAtEpochMs = System.currentTimeMillis(),
                                    isDefault = peerStore.getDefaultPeer() == null,
                                    masterPairKey = res.masterPairKey
                                )
                            )
                            refreshPeerList()
                            setStatus("已完成 LAN 備援永久授權：${res.headunitDisplayName}")
                        } else {
                            setStatus("LAN 備援配對未完成（車機端未確認）")
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun setSelectedAsDefault() {
        val peerId = selectedPeerIdentityId ?: return
        if (peerStore.setDefaultPeer(peerId)) {
            refreshPeerList()
            setStatus("已更新預設車機（Google Maps 分享時將自動傳送至此車機）")
        }
    }

    private fun revokeSelectedPeer() {
        val peerId = selectedPeerIdentityId ?: return
        bleClient.disconnect()
        peerStore.revokePeer(peerId)
        refreshPeerList()
        setStatus("已解除該車機配對並清除 Android Keystore 金鑰")
    }

    private fun showUpdaterDialog() {
        val channelLabel = if (patStore.channel == UpdateChannel.BETA) "Beta（含 alpha/beta/rc 測試版）" else "Stable（僅正式版）"
        val patStatus = if (patStore.hasToken()) "已設定（Android Keystore 加密保存）" else "未設定（需唯讀 PAT 或改手動下載）"
        val items = arrayOf(
            "立即檢查 Private GitHub 更新",
            "切換更新頻道（目前：$channelLabel）",
            "設定／更新 GitHub 唯讀 PAT（$patStatus）",
            "撤銷並清除已存 GitHub PAT",
            "手動開啟 Private Releases 頁面"
        )
        AlertDialog.Builder(this)
            .setTitle("YuaNav 版本更新 (目前 v0.1.0-alpha.2)")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> runUpdateCheck()
                    1 -> {
                        patStore.channel = if (patStore.channel == UpdateChannel.BETA) UpdateChannel.STABLE else UpdateChannel.BETA
                        Toast.makeText(this, "已切換頻道至 ${patStore.channel.name}", Toast.LENGTH_SHORT).show()
                    }
                    2 -> promptForGitHubPat()
                    3 -> {
                        patStore.clearToken()
                        Toast.makeText(this, "已撤銷並清除本機 GitHub PAT", Toast.LENGTH_SHORT).show()
                    }
                    4 -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GitHubPrivateUpdater.MANUAL_RELEASES_URL)))
                }
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    private fun promptForGitHubPat() {
        val input = EditText(this).apply {
            hint = "github_pat_...（僅需 hmy0901/YuaNav Contents:Read 唯讀權限）"
        }
        AlertDialog.Builder(this)
            .setTitle("設定最小權限唯讀 GitHub PAT")
            .setMessage("PAT 僅保存於本機 Android Keystore，絕不上傳、不寫入日誌，隨時可一鍵撤銷。")
            .setView(input)
            .setPositiveButton("加密保存") { _, _ ->
                patStore.saveToken(input.text.toString())
                Toast.makeText(this, "已以 Android Keystore 加密保存 PAT", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun runUpdateCheck() {
        setStatus("正在透過 GitHub API 檢查 Private 更新（頻道：${patStore.channel.name}）...")
        lifecycleScope.launch {
            val result = updater.checkForUpdates(
                bearerToken = patStore.loadToken(),
                currentVersionName = "0.1.0-alpha.2",
                channel = patStore.channel,
                target = AppVariantTarget.MOBILE
            )
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> promptInstallUpdate(result.update)
                is UpdateCheckResult.UpToDate -> setStatus("目前已是最新版本 (${result.currentVersion})")
                is UpdateCheckResult.AuthRequired -> {
                    setStatus(result.reason)
                    AlertDialog.Builder(this@MobileMainActivity)
                        .setTitle("需要 Private 倉庫存取權限")
                        .setMessage(result.reason)
                        .setPositiveButton("設定唯讀 PAT") { _, _ -> promptForGitHubPat() }
                        .setNeutralButton("手動前往下載") { _, _ ->
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(result.manualReleaseUrl)))
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                is UpdateCheckResult.RateLimited -> setStatus(result.reason)
                is UpdateCheckResult.Error -> setStatus(result.reason)
            }
        }
    }

    private fun promptInstallUpdate(update: AvailableUpdate) {
        val previewWarning = if (update.isPreview) "【測試版預覽 / Prerelease】\n" else ""
        AlertDialog.Builder(this)
            .setTitle("發現新版本 ${update.tagName}")
            .setMessage("$previewWarning${update.title}\n檔案：${update.apkAsset.name}\n\n下載後將自動驗證 SHA-256、套件名稱、版本號與簽章憑證相容性，由您確認後透過 Android 官方安裝器安裝。")
            .setPositiveButton("下載並驗證") { _, _ -> downloadAndVerify(update) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun downloadAndVerify(update: AvailableUpdate) {
        val token = patStore.loadToken() ?: return
        lifecycleScope.launch {
            setStatus("正在下載 ${update.apkAsset.name} 並核對 SHA-256 與簽章...")
            when (
                val res = updater.downloadAndVerifyUpdate(
                    context = this@MobileMainActivity,
                    bearerToken = token,
                    update = update,
                    target = AppVariantTarget.MOBILE,
                    onProgress = { dl, total ->
                        val pct = if (total > 0) (dl * 100 / total) else 0
                        runOnUiThread { setStatus("下載更新中：$pct% ($dl bytes)") }
                    }
                )
            ) {
                is UpdateDownloadResult.ReadyToInstall -> {
                    setStatus("驗證通過！SHA-256 與簽章相容，正在開啟官方安裝確認畫面...")
                    val intent = GitHubPrivateUpdater.buildOfficialInstallIntent(
                        this@MobileMainActivity,
                        "$packageName.fileprovider",
                        File(res.apkPath)
                    )
                    startActivity(intent)
                }
                is UpdateDownloadResult.Cancelled -> setStatus(res.reason)
                is UpdateDownloadResult.Failed -> {
                    setStatus("更新遭安全攔截：${res.reason}")
                    AlertDialog.Builder(this@MobileMainActivity)
                        .setTitle("更新驗證未通過")
                        .setMessage(res.reason)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
        }
    }

    private fun hasBlePermissions(): Boolean =
        BleCapabilityInspector.requiredPermissionsForCentral().all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

    private fun ensureBlePermissions(): Boolean {
        val missing = BleCapabilityInspector.requiredPermissionsForCentral().filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) return true
        permissionLauncher.launch(missing.toTypedArray())
        return false
    }

    private fun setStatus(msg: String) {
        tvStatusLog.text = msg
    }
}
