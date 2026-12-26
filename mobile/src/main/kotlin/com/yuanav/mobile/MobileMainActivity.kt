/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.mobile

import android.content.Intent
import android.content.pm.PackageManager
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
import com.yuanav.linkresolver.GoogleMapsLinkResolver
import com.yuanav.protocol.SendResult
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.AuthorizedPeerRecord
import com.yuanav.transport.ble.BleCapabilityInspector
import com.yuanav.transport.ble.BleMobileGattClient
import com.yuanav.transport.ble.DiscoveredBleHeadunit
import com.yuanav.transport.lan.LanFallbackInfo
import com.yuanav.transport.lan.LanMobileFallbackClient
import kotlinx.coroutines.launch

/**
 * YuaNav Mobile companion app.
 * - Receives Google Maps ACTION_SEND (text/plain) share text & raw URL.
 * - Transmits the exact raw text & raw URL VERBATIM to an authorized paired headunit.
 * - BLE GATT Central primary (zero HFP/A2DP/AVRCP interference); optional LAN fallback clearly badged.
 */
class MobileMainActivity : AppCompatActivity() {

    private lateinit var etRawShareText: EditText
    private lateinit var tvExtractedUrlPreview: TextView
    private lateinit var rgAuthorizedPeers: RadioGroup
    private lateinit var tvEmptyPeers: TextView
    private lateinit var tvStatusLog: TextView
    private lateinit var btnSendToHeadunit: MaterialButton

    private lateinit var peerStore: AndroidKeystorePeerStore
    private lateinit var bleClient: BleMobileGattClient
    private val linkPreviewHelper = GoogleMapsLinkResolver()
    private val deviceId by lazy { "MOB-${Build.MODEL.replace(" ", "_")}" }
    private val lanClient by lazy { LanMobileFallbackClient(deviceId, Build.MODEL) }

    private var authorizedPeers: List<AuthorizedPeerRecord> = emptyList()
    private var selectedPeerId: String? = null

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

        peerStore = AndroidKeystorePeerStore(this)
        bleClient = BleMobileGattClient(this, deviceId, Build.MODEL, peerStore)

        bindViews()
        setupListeners()
        refreshPeerList()
        handleShareIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShareIntent(intent)
    }

    override fun onDestroy() {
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
        btnSendToHeadunit = findViewById(R.id.btnSendToHeadunit)
    }

    private fun setupListeners() {
        etRawShareText.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                updateUrlPreview(s?.toString() ?: "")
            }
        })

        btnSendToHeadunit.setOnClickListener { sendCurrentPayloadToSelectedPeer() }
        findViewById<MaterialButton>(R.id.btnScanBle).setOnClickListener { startBleDiscoveryDialog() }
        findViewById<MaterialButton>(R.id.btnPairLan).setOnClickListener { showLanFallbackPairDialog() }
        findViewById<MaterialButton>(R.id.btnRevokePeer).setOnClickListener { revokeSelectedPeer() }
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
            etRawShareText.setText(fullRaw)
            updateUrlPreview(fullRaw)
            setStatus("已接收 Google Maps 原生分享內容（將原樣加密傳送至車機，不在手機端改寫）")
        }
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
        authorizedPeers = peerStore.loadAllPeers()
        rgAuthorizedPeers.removeAllViews()
        tvEmptyPeers.visibility = if (authorizedPeers.isEmpty()) View.VISIBLE else View.GONE

        authorizedPeers.forEachIndexed { index, peer ->
            val rb = RadioButton(this).apply {
                id = View.generateViewId()
                val tag = if (peer.transportHint.startsWith("LAN:")) " [LAN 備援 — 非BLE]" else " [BLE GATT]"
                text = "${peer.displayName}$tag (SAS:${peer.sasCode})"
                setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked) selectedPeerId = peer.peerId
                }
            }
            rgAuthorizedPeers.addView(rb)
            if (index == 0) {
                rb.isChecked = true
                selectedPeerId = peer.peerId
            }
        }
    }

    private fun sendCurrentPayloadToSelectedPeer() {
        val rawText = etRawShareText.text?.toString()?.trim().orEmpty()
        if (rawText.isEmpty()) {
            Toast.makeText(this, "請先從 Google Maps 分享或輸入連結", Toast.LENGTH_SHORT).show()
            return
        }
        val peerId = selectedPeerId
        val peer = authorizedPeers.firstOrNull { it.peerId == peerId }
        if (peer == null) {
            Toast.makeText(this, "請先配對並選擇已授權車機", Toast.LENGTH_SHORT).show()
            return
        }

        val extracted = linkPreviewHelper.extractShareInput(rawText)
        val payload = ShareLinkPayload(
            rawText = rawText,
            rawUrl = extracted.rawUrl,
            sentAtEpochMs = System.currentTimeMillis()
        )

        btnSendToHeadunit.isEnabled = false
        setStatus("加密分片傳送中 -> ${peer.displayName}...")

        lifecycleScope.launch {
            val result = if (peer.transportHint.startsWith("LAN:")) {
                val hostPort = peer.transportHint.removePrefix("LAN:").split(":")
                val host = hostPort[0]
                val port = hostPort.getOrNull(1)?.toIntOrNull() ?: LanFallbackInfo.DEFAULT_PORT
                lanClient.sendShareLinkOverLan(host, port, peer.sessionKeys, payload)
            } else {
                ensureBlePermissions()
                bleClient.sendShareLink(peer.peerId, payload)
            }
            btnSendToHeadunit.isEnabled = true
            when (result) {
                is SendResult.Acked -> setStatus("傳送成功並收到車機加密 ACK（重試次數 ${result.attempts}）")
                is SendResult.TimedOut -> setStatus("傳送逾時（已重試 ${result.attempts} 次），請確認車機已開啟 YuaNav")
                is SendResult.Failed -> setStatus("傳送失敗：${result.reason}")
            }
        }
    }

    private fun startBleDiscoveryDialog() {
        if (!ensureBlePermissions()) return
        val found = LinkedHashMap<String, DiscoveredBleHeadunit>()
        val names = ArrayList<String>()

        setStatus("BLE 掃描 YuaNav 車機中（不影響通話/媒體音訊）...")
        bleClient.startScan(
            onFound = { hu ->
                if (!found.containsKey(hu.address)) {
                    found[hu.address] = hu
                    names.add("${hu.name} (${hu.address}, ${hu.rssi} dBm)")
                }
            },
            onError = { err -> runOnUiThread { setStatus(err) } }
        )

        AlertDialog.Builder(this)
            .setTitle("BLE GATT 車機掃描中")
            .setMessage("請確認車機已開啟 YuaNav 並顯示「BLE GATT 待命」。等待 3 秒後點擊「檢視結果」。")
            .setPositiveButton("檢視掃描結果") { _, _ ->
                bleClient.stopScan()
                if (found.isEmpty()) {
                    setStatus("未掃描到 YuaNav BLE 車機。若車機 MCU 不支援 BLE Peripheral，可改用 LAN 備援。")
                } else {
                    val list = found.values.toList()
                    AlertDialog.Builder(this)
                        .setTitle("選擇要配對的 BLE 車機")
                        .setItems(names.toTypedArray()) { _, idx -> pairOverBle(list[idx]) }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> bleClient.stopScan() }
            .show()
    }

    private fun pairOverBle(target: DiscoveredBleHeadunit) {
        setStatus("正在建立 BLE GATT 連線並進行 ECDH P-256 金鑰協商...")
        lifecycleScope.launch {
            val connected = bleClient.connect(target.address)
            if (!connected) {
                setStatus("無法連線至 ${target.name}")
                return@launch
            }
            val pairing = bleClient.initiatePairing(target.address, target.name)
            if (pairing == null) {
                setStatus("BLE 配對握手逾時")
                return@launch
            }
            val (sasCode, approve) = pairing
            AlertDialog.Builder(this@MobileMainActivity)
                .setTitle("確認 6 位數安全碼 (SAS)")
                .setMessage("請核對車機畫面上的驗證碼是否完全一致：\n\n        $sasCode\n\n確認後金鑰將以 Android Keystore 加密保存。")
                .setPositiveButton("驗證碼一致，完成授權") { _, _ ->
                    approve()
                    refreshPeerList()
                    setStatus("已完成 BLE 加密配對授權：${target.name} (SAS $sasCode)")
                }
                .setNegativeButton(android.R.string.cancel, null)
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
            .setTitle("LAN 備援配對")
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
        setStatus("透過 LAN 備援連線 $host:$port 進行 ECDH 配對...")
        lifecycleScope.launch {
            val res = try {
                lanClient.pairOverLan(host, port)
            } catch (e: Exception) {
                setStatus("LAN 備援配對失敗：${e.message}")
                null
            } ?: return@launch

            val (name, keys) = res
            AlertDialog.Builder(this@MobileMainActivity)
                .setTitle("確認 LAN 備援安全碼 (SAS)")
                .setMessage("${getString(R.string.lan_fallback_badge)}\n\n車機：$name\n請確認車機畫面顯示相同 6 位數安全碼：\n\n        ${keys.sasCode}")
                .setPositiveButton("確認授權") { _, _ ->
                    peerStore.saveAuthorizedPeer(
                        AuthorizedPeerRecord(
                            peerId = deviceId,
                            displayName = name,
                            transportHint = "LAN:$host:$port",
                            sasCode = keys.sasCode,
                            pairedAtEpochMs = System.currentTimeMillis(),
                            sessionKeys = keys
                        )
                    )
                    refreshPeerList()
                    setStatus("已完成 LAN 備援授權：$name (SAS ${keys.sasCode})")
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
    }

    private fun revokeSelectedPeer() {
        val peerId = selectedPeerId ?: return
        peerStore.revokePeer(peerId)
        refreshPeerList()
        setStatus("已撤銷車機授權並清除金鑰")
    }

    private fun ensureBlePermissions(): Boolean {
        val needed = BleCapabilityInspector.requiredPermissionsForCentral()
        val missing = needed.filter {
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
