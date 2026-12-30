/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.mobile

import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.yuanav.linkresolver.GoogleMapsLinkResolver
import com.yuanav.protocol.ProtocolCrypto
import com.yuanav.protocol.SendResult
import com.yuanav.protocol.ShareLinkPayload
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.BleCapabilityInspector
import com.yuanav.transport.ble.BleLinkUiState
import com.yuanav.transport.ble.BleMobileGattClient
import com.yuanav.transport.ble.BleRadioState
import com.yuanav.transport.ble.BleSendOutcome
import com.yuanav.transport.ble.BluetoothRadioLifecycleMonitor
import com.yuanav.transport.ble.DiscoveredBleHeadunit
import com.yuanav.transport.ble.LocalDeviceIdentityStore
import com.yuanav.transport.ble.TrustedPeerRecord
import com.yuanav.transport.lan.LanFallbackInfo
import com.yuanav.transport.lan.LanMobileFallbackClient
import com.yuanav.ui.YuaNavAppearanceStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * YuaNav Mobile companion app (v0.1.0-alpha.3).
 *
 * - Redesigned Material 3 native UI with clear hierarchy and independent per-app language/theme/font.
 * - Observes BluetoothAdapter ACTION_STATE_CHANGED cleanly: tears down stale runtime GATT handles
 *   on radio OFF (preserving Keystore trust), reflects honest Bluetooth state pills, and auto-resumes
 *   non-expired pending queue items once Bluetooth turns back ON.
 * - Lightweight share flow: auto-sends verbatim Google Maps link to default headunit, confirms ONLY
 *   after encrypted ACK, and provides one-tap Return to Google Maps.
 */
class MobileMainActivity : AppCompatActivity() {

    private lateinit var cardShareTransfer: MaterialCardView
    private lateinit var tvStatusLog: TextView
    private lateinit var tvExtractedUrlPreview: TextView
    private lateinit var etRawShareText: EditText
    private lateinit var btnSendToHeadunit: MaterialButton
    private lateinit var btnCancelTransfer: MaterialButton
    private lateinit var btnBackToMaps: MaterialButton

    private lateinit var tvConnectionPill: TextView
    private lateinit var tvDefaultHeadunitName: TextView
    private lateinit var tvDefaultHeadunitSub: TextView
    private lateinit var btnHeroPrimaryAction: MaterialButton

    private lateinit var cardPendingQueue: MaterialCardView
    private lateinit var tvPendingQueueTitle: TextView
    private lateinit var containerPairedList: LinearLayout
    private lateinit var tvRecentStatus: TextView

    private lateinit var appearanceStore: YuaNavAppearanceStore
    private lateinit var identityStore: LocalDeviceIdentityStore
    private lateinit var peerStore: AndroidKeystorePeerStore
    private lateinit var bleClient: BleMobileGattClient
    private lateinit var lanClient: LanMobileFallbackClient
    private lateinit var radioMonitor: BluetoothRadioLifecycleMonitor

    private val linkPreviewHelper = GoogleMapsLinkResolver()
    private val pendingQueue get() = MobileTransferStateHolder.pendingQueue

    private var trustedPeers: List<TrustedPeerRecord> = emptyList()
    private var selectedPeerIdentityId: String? = null
    private var activeTransferJob: Job? = null
    private var radioRecoveryFlushJob: Job? = null
    private var launchedFromShareSheet: Boolean = false
    private var currentUiState: BleLinkUiState = BleLinkUiState.READY_STANDBY

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val denied = results.filterValues { !it }.keys
        if (denied.isNotEmpty()) {
            showTransferStatus(getString(R.string.msg_missing_perms_fmt, denied.joinToString()))
        }
        refreshHeroAndPills()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        appearanceStore = YuaNavAppearanceStore(this)
        appearanceStore.applyThemeAndLocale(applyLocaleNow = false)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mobile_main)

        identityStore = LocalDeviceIdentityStore(this, "YN-MOB")
        identityStore.getOrCreateIdentityId()
        peerStore = AndroidKeystorePeerStore(this)
        bleClient = MobileTransferStateHolder.bleClient(this)
        lanClient = MobileTransferStateHolder.lanClient(this)

        bindViews()
        setupListeners()
        applyUiFontScale()

        radioMonitor = BluetoothRadioLifecycleMonitor(this) { radioState ->
            runOnUiThread { onBluetoothRadioStateChanged(radioState) }
        }
        radioMonitor.register()

        refreshPeerList()
        refreshQueueUi()
        refreshRecentDeliveryUi()
        handleShareIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        applyUiFontScale()
        refreshPeerList()
        refreshQueueUi()
        refreshRecentDeliveryUi()
        refreshHeroAndPills()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShareIntent(intent)
    }

    override fun onDestroy() {
        radioRecoveryFlushJob?.cancel()
        activeTransferJob?.cancel()
        try {
            radioMonitor.unregister()
        } catch (_: Exception) {
        }
        bleClient.stopScan()
        super.onDestroy()
    }

    private fun bindViews() {
        cardShareTransfer = findViewById(R.id.cardShareTransfer)
        tvStatusLog = findViewById(R.id.tvStatusLog)
        tvExtractedUrlPreview = findViewById(R.id.tvExtractedUrlPreview)
        etRawShareText = findViewById(R.id.etRawShareText)
        btnSendToHeadunit = findViewById(R.id.btnSendToHeadunit)
        btnCancelTransfer = findViewById(R.id.btnCancelTransfer)
        btnBackToMaps = findViewById(R.id.btnBackToMaps)

        tvConnectionPill = findViewById(R.id.tvConnectionPill)
        tvDefaultHeadunitName = findViewById(R.id.tvDefaultHeadunitName)
        tvDefaultHeadunitSub = findViewById(R.id.tvDefaultHeadunitSub)
        btnHeroPrimaryAction = findViewById(R.id.btnHeroPrimaryAction)

        cardPendingQueue = findViewById(R.id.cardPendingQueue)
        tvPendingQueueTitle = findViewById(R.id.tvPendingQueueTitle)
        containerPairedList = findViewById(R.id.containerPairedList)
        tvRecentStatus = findViewById(R.id.tvRecentStatus)
    }

    private fun setupListeners() {
        findViewById<MaterialButton>(R.id.btnOpenSettings).setOnClickListener {
            startActivity(Intent(this, MobileSettingsActivity::class.java))
        }
        btnHeroPrimaryAction.setOnClickListener {
            if (!hasBlePermissions()) {
                ensureBlePermissions()
            } else {
                startBleDiscoveryDialog()
            }
        }
        findViewById<MaterialButton>(R.id.btnAddDevice).setOnClickListener {
            showAddDeviceMethodDialog()
        }
        findViewById<MaterialButton>(R.id.btnManualPasteLink).setOnClickListener {
            showManualLinkDialog()
        }
        btnSendToHeadunit.setOnClickListener { sendCurrentPayloadToSelectedPeer() }
        btnCancelTransfer.setOnClickListener {
            activeTransferJob?.cancel()
            bleClient.disconnect()
            setTransferUiBusy(false)
            showTransferStatus(getString(R.string.msg_transfer_cancelled))
            refreshHeroAndPills()
        }
        btnBackToMaps.setOnClickListener { finish() }
        findViewById<MaterialButton>(R.id.btnRetryQueue).setOnClickListener { flushPendingQueue() }
        findViewById<MaterialButton>(R.id.btnClearQueue).setOnClickListener {
            pendingQueue.clear()
            refreshQueueUi()
            refreshHeroAndPills()
        }
    }

    private fun applyUiFontScale() {
        val m = appearanceStore.uiFontScale.multiplier
        findViewById<TextView>(R.id.tvBrandTitle).setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f * m)
        findViewById<TextView>(R.id.tvBrandSubtitle).setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f * m)
        tvDefaultHeadunitName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f * m)
        tvDefaultHeadunitSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f * m)
        tvStatusLog.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f * m)
        tvRecentStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f * m)
    }

    private fun onBluetoothRadioStateChanged(radioState: BleRadioState) {
        val prev = MobileTransferStateHolder.lastRadioState
        MobileTransferStateHolder.lastRadioState = radioState
        when (radioState) {
            BleRadioState.TURNING_OFF, BleRadioState.OFF -> {
                radioRecoveryFlushJob?.cancel()
                bleClient.onBluetoothRadioOff()
                currentUiState = BleLinkUiState.RADIO_OFF
                refreshHeroAndPills()
            }
            BleRadioState.TURNING_ON -> {
                currentUiState = BleLinkUiState.RECOVERING
                refreshHeroAndPills()
            }
            BleRadioState.ON -> {
                currentUiState = BleLinkUiState.READY_STANDBY
                refreshHeroAndPills()
                // Auto-resume non-expired pending queue once BT HAL stabilizes after OFF -> ON
                if (prev != BleRadioState.ON && pendingQueue.activeItems().isNotEmpty()) {
                    radioRecoveryFlushJob?.cancel()
                    radioRecoveryFlushJob = lifecycleScope.launch {
                        currentUiState = BleLinkUiState.RECOVERING
                        refreshHeroAndPills()
                        delay(1_200L)
                        if (bleClient.isBluetoothEnabled() && pendingQueue.activeItems().isNotEmpty()) {
                            showTransferStatus(getString(R.string.msg_bt_recovered_flushing))
                            flushPendingQueue()
                        } else {
                            currentUiState = BleLinkUiState.READY_STANDBY
                            refreshHeroAndPills()
                        }
                    }
                }
            }
            BleRadioState.UNAVAILABLE -> {
                currentUiState = BleLinkUiState.ERROR
                refreshHeroAndPills()
            }
        }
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
            cardShareTransfer.visibility = View.VISIBLE
            btnBackToMaps.visibility = View.GONE
            etRawShareText.setText(fullRaw)
            updateUrlPreview(fullRaw)

            val defaultPeer = peerStore.getDefaultPeer()
            if (peerStore.autoSendToDefaultEnabled && defaultPeer != null) {
                selectedPeerIdentityId = defaultPeer.peerIdentityId
                val hasPerms = defaultPeer.transportType == "LAN" || hasBlePermissions()
                if (hasPerms) {
                    btnSendToHeadunit.visibility = View.GONE
                    showTransferStatus(getString(R.string.msg_auto_sending_fmt, defaultPeer.displayName))
                    transmitToPeer(defaultPeer, buildVerbatimPayload(fullRaw))
                } else {
                    btnSendToHeadunit.visibility = View.VISIBLE
                    showTransferStatus(getString(R.string.pill_perm_needed))
                    ensureBlePermissions()
                }
            } else if (trustedPeers.isEmpty()) {
                btnSendToHeadunit.visibility = View.GONE
                showTransferStatus(getString(R.string.msg_share_need_pair))
            } else if (defaultPeer == null && trustedPeers.size > 1) {
                btnSendToHeadunit.visibility = View.VISIBLE
                showTransferStatus(getString(R.string.msg_share_choose_device))
            } else {
                btnSendToHeadunit.visibility = View.VISIBLE
                showTransferStatus(getString(R.string.msg_share_auto_off))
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
        tvExtractedUrlPreview.text = when {
            extracted.rawUrl != null -> getString(R.string.msg_url_detected_fmt, extracted.rawUrl)
            raw.isBlank() -> ""
            else -> getString(R.string.msg_url_text_only)
        }
    }

    private fun refreshPeerList() {
        trustedPeers = peerStore.loadAllPeers()
        containerPairedList.removeAllViews()

        val currentDefault = peerStore.getDefaultPeer()?.peerIdentityId
        if (selectedPeerIdentityId == null || trustedPeers.none { it.peerIdentityId == selectedPeerIdentityId }) {
            selectedPeerIdentityId = currentDefault ?: trustedPeers.firstOrNull()?.peerIdentityId
        }

        val inflater = LayoutInflater.from(this)
        val scale = appearanceStore.uiFontScale.multiplier
        val nameCounts = trustedPeers.groupingBy { it.displayName }.eachCount()
        trustedPeers.forEach { peer ->
            val row = inflater.inflate(R.layout.item_paired_headunit, containerPairedList, false)
            val tvName = row.findViewById<TextView>(R.id.tvPeerName)
            val tvDef = row.findViewById<TextView>(R.id.tvPeerDefaultBadge)
            val tvMeta = row.findViewById<TextView>(R.id.tvPeerMeta)
            val btnAction = row.findViewById<MaterialButton>(R.id.btnPeerAction)

            val isDefault = peer.peerIdentityId == currentDefault
            tvName.text = if ((nameCounts[peer.displayName] ?: 0) > 1) {
                getString(R.string.peer_same_name_fmt, peer.displayName, peer.identityHintHex.take(6))
            } else {
                peer.displayName
            }
            tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * scale)
            tvDef.visibility = if (isDefault) View.VISIBLE else View.GONE
            tvMeta.text = if (peer.transportType == "LAN") getString(R.string.badge_lan) else getString(R.string.badge_ble)

            btnAction.text = if (isDefault) getString(R.string.action_unpair) else getString(R.string.action_set_default)
            btnAction.setOnClickListener {
                if (isDefault) {
                    confirmRevokePeer(peer)
                } else {
                    peerStore.setDefaultPeer(peer.peerIdentityId)
                    selectedPeerIdentityId = peer.peerIdentityId
                    refreshPeerList()
                    Toast.makeText(this, R.string.msg_default_updated, Toast.LENGTH_SHORT).show()
                }
            }
            row.setOnClickListener {
                selectedPeerIdentityId = peer.peerIdentityId
                showPeerOptionsDialog(peer, isDefault)
            }
            containerPairedList.addView(row)
        }
        refreshHeroAndPills()
    }

    private fun showPeerOptionsDialog(peer: TrustedPeerRecord, isDefault: Boolean) {
        val options = mutableListOf<String>()
        if (!isDefault) options.add(getString(R.string.action_set_default))
        if (!etRawShareText.text.isNullOrBlank()) options.add(getString(R.string.action_send_to_this))
        options.add(getString(R.string.action_unpair))

        AlertDialog.Builder(this)
            .setTitle(peer.displayName)
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    getString(R.string.action_set_default) -> {
                        peerStore.setDefaultPeer(peer.peerIdentityId)
                        selectedPeerIdentityId = peer.peerIdentityId
                        refreshPeerList()
                        Toast.makeText(this, R.string.msg_default_updated, Toast.LENGTH_SHORT).show()
                    }
                    getString(R.string.action_send_to_this) -> {
                        selectedPeerIdentityId = peer.peerIdentityId
                        sendCurrentPayloadToSelectedPeer()
                    }
                    getString(R.string.action_unpair) -> confirmRevokePeer(peer)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmRevokePeer(peer: TrustedPeerRecord) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.action_unpair))
            .setMessage(peer.displayName)
            .setPositiveButton(R.string.action_unpair) { _, _ ->
                bleClient.disconnect()
                peerStore.revokePeer(peer.peerIdentityId)
                refreshPeerList()
                Toast.makeText(this, R.string.msg_unpaired_done, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun refreshHeroAndPills() {
        val defaultPeer = peerStore.getDefaultPeer() ?: trustedPeers.firstOrNull()
        val radioState = MobileTransferStateHolder.lastRadioState

        if (defaultPeer == null) {
            tvDefaultHeadunitName.text = getString(R.string.no_default_headunit_title)
            tvDefaultHeadunitSub.text = getString(R.string.no_default_headunit_desc)
            btnHeroPrimaryAction.visibility = View.VISIBLE
            btnHeroPrimaryAction.text = if (hasBlePermissions()) {
                getString(R.string.btn_pair_ble_primary)
            } else {
                getString(R.string.btn_grant_ble_permission)
            }
        } else {
            tvDefaultHeadunitName.text = defaultPeer.displayName
            tvDefaultHeadunitSub.text = if (defaultPeer.transportType == "LAN") {
                getString(R.string.badge_lan)
            } else {
                getString(R.string.badge_ble)
            }
            btnHeroPrimaryAction.visibility = if (defaultPeer.transportType == "BLE" && !hasBlePermissions()) {
                btnHeroPrimaryAction.text = getString(R.string.btn_grant_ble_permission)
                View.VISIBLE
            } else {
                View.GONE
            }
        }

        // Honest status pill reflecting actual radio + transfer state (NEVER mislabel paired as connected when BT off)
        val (pillText, bgColorRes, fgColorRes) = when {
            radioState == BleRadioState.OFF || radioState == BleRadioState.TURNING_OFF ->
                Triple(getString(R.string.pill_bt_off), com.yuanav.ui.R.color.yn_status_err_bg, com.yuanav.ui.R.color.yn_status_err_fg)
            radioState == BleRadioState.TURNING_ON || currentUiState == BleLinkUiState.RECOVERING ->
                Triple(getString(R.string.pill_bt_recovering), com.yuanav.ui.R.color.yn_status_warn_bg, com.yuanav.ui.R.color.yn_status_warn_fg)
            !hasBlePermissions() && (defaultPeer == null || defaultPeer.transportType == "BLE") ->
                Triple(getString(R.string.pill_perm_needed), com.yuanav.ui.R.color.yn_status_warn_bg, com.yuanav.ui.R.color.yn_status_warn_fg)
            currentUiState == BleLinkUiState.SENDING ->
                Triple(getString(R.string.pill_sending), com.yuanav.ui.R.color.yn_primary_container, com.yuanav.ui.R.color.yn_on_primary_container)
            currentUiState == BleLinkUiState.CONNECTING ->
                Triple(getString(R.string.pill_connecting), com.yuanav.ui.R.color.yn_primary_container, com.yuanav.ui.R.color.yn_on_primary_container)
            currentUiState == BleLinkUiState.DELIVERED ->
                Triple(getString(R.string.pill_delivered), com.yuanav.ui.R.color.yn_status_ok_bg, com.yuanav.ui.R.color.yn_status_ok_fg)
            pendingQueue.activeItems().isNotEmpty() ->
                Triple(getString(R.string.pill_pending), com.yuanav.ui.R.color.yn_status_warn_bg, com.yuanav.ui.R.color.yn_status_warn_fg)
            defaultPeer != null ->
                Triple(getString(R.string.pill_paired_ready), com.yuanav.ui.R.color.yn_status_ok_bg, com.yuanav.ui.R.color.yn_status_ok_fg)
            else ->
                Triple(getString(R.string.pill_unpaired), com.yuanav.ui.R.color.yn_status_neutral_bg, com.yuanav.ui.R.color.yn_status_neutral_fg)
        }
        tvConnectionPill.text = pillText
        tvConnectionPill.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, bgColorRes))
        tvConnectionPill.setTextColor(ContextCompat.getColor(this, fgColorRes))
    }

    private fun refreshQueueUi() {
        val active = pendingQueue.activeItems()
        if (active.isEmpty()) {
            cardPendingQueue.visibility = View.GONE
        } else {
            cardPendingQueue.visibility = View.VISIBLE
            tvPendingQueueTitle.text = getString(R.string.queue_title_fmt, active.size)
        }
    }

    private fun refreshRecentDeliveryUi() {
        tvRecentStatus.text = MobileTransferStateHolder.recentDeliverySummary
            ?: getString(R.string.recent_delivery_none)
    }

    private fun showManualLinkDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.hint_raw_share)
            setText(etRawShareText.text?.toString().orEmpty())
            minLines = 2
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.manual_link_dialog_title)
            .setView(input)
            .setPositiveButton(R.string.btn_send_selected) { _, _ ->
                val raw = input.text?.toString()?.trim().orEmpty()
                if (raw.isNotEmpty()) {
                    etRawShareText.setText(raw)
                    updateUrlPreview(raw)
                    sendCurrentPayloadToSelectedPeer()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun sendCurrentPayloadToSelectedPeer() {
        val rawText = etRawShareText.text?.toString()?.trim().orEmpty()
        if (rawText.isEmpty()) {
            showManualLinkDialog()
            return
        }
        val peer = trustedPeers.firstOrNull { it.peerIdentityId == selectedPeerIdentityId }
            ?: peerStore.getDefaultPeer()
        if (peer == null) {
            showAddDeviceMethodDialog()
            return
        }
        if (peer.transportType == "BLE" && !ensureBlePermissions()) return
        transmitToPeer(peer, buildVerbatimPayload(rawText))
    }

    private fun transmitToPeer(
        peer: TrustedPeerRecord,
        payload: ShareLinkPayload,
        queueIdToRemoveOnSuccess: Long? = null
    ) {
        activeTransferJob?.cancel()
        cardShareTransfer.visibility = View.VISIBLE
        setTransferUiBusy(true)
        btnBackToMaps.visibility = View.GONE
        currentUiState = BleLinkUiState.SENDING
        refreshHeroAndPills()

        activeTransferJob = lifecycleScope.launch {
            val startMs = System.currentTimeMillis()
            if (peer.transportType == "LAN") {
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
                        val msg = getString(R.string.msg_delivered_lan_fmt, elapsed)
                        MobileTransferStateHolder.recentDeliverySummary =
                            getString(R.string.recent_delivery_ok_fmt, peer.displayName, elapsed)
                        currentUiState = BleLinkUiState.DELIVERED
                        showTransferStatus(msg)
                        refreshRecentDeliveryUi()
                        refreshHeroAndPills()
                        if (launchedFromShareSheet) btnBackToMaps.visibility = View.VISIBLE
                    }
                    else -> {
                        if (queueIdToRemoveOnSuccess == null) pendingQueue.enqueue(peer.peerIdentityId, payload)
                        refreshQueueUi()
                        currentUiState = BleLinkUiState.PENDING_QUEUE
                        val err = if (res is SendResult.Failed) res.reason else "ACK timeout"
                        showTransferStatus(getString(R.string.msg_unreachable_queued_fmt, err))
                        refreshHeroAndPills()
                    }
                }
                return@launch
            }

            val outcome = bleClient.sendShareLinkToTrustedPeer(peer, payload) { progress ->
                runOnUiThread {
                    currentUiState = BleLinkUiState.CONNECTING
                    showTransferStatus(progress)
                    refreshHeroAndPills()
                }
            }
            setTransferUiBusy(false)
            when (outcome) {
                is BleSendOutcome.Delivered -> {
                    queueIdToRemoveOnSuccess?.let { pendingQueue.remove(it) }
                    refreshQueueUi()
                    val sec = outcome.elapsedMs / 1000.0
                    MobileTransferStateHolder.recentDeliverySummary =
                        getString(R.string.recent_delivery_ok_fmt, peer.displayName, sec)
                    currentUiState = BleLinkUiState.DELIVERED
                    showTransferStatus(getString(R.string.msg_delivered_fmt, sec))
                    refreshRecentDeliveryUi()
                    refreshHeroAndPills()
                    if (launchedFromShareSheet) btnBackToMaps.visibility = View.VISIBLE
                }
                is BleSendOutcome.BluetoothOff -> {
                    if (queueIdToRemoveOnSuccess == null) pendingQueue.enqueue(peer.peerIdentityId, payload)
                    refreshQueueUi()
                    currentUiState = BleLinkUiState.RADIO_OFF
                    showTransferStatus(getString(R.string.msg_bt_off_queued))
                    refreshHeroAndPills()
                }
                is BleSendOutcome.RePairRequired -> {
                    currentUiState = BleLinkUiState.ERROR
                    showTransferStatus(outcome.reason)
                    refreshHeroAndPills()
                    AlertDialog.Builder(this@MobileMainActivity)
                        .setTitle(R.string.msg_repair_title)
                        .setMessage(getString(R.string.msg_repair_body_fmt, outcome.reason))
                        .setPositiveButton(R.string.btn_repair_now) { _, _ -> startBleDiscoveryDialog() }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                is BleSendOutcome.HeadunitUnreachable -> {
                    if (queueIdToRemoveOnSuccess == null) pendingQueue.enqueue(peer.peerIdentityId, payload)
                    refreshQueueUi()
                    currentUiState = BleLinkUiState.PENDING_QUEUE
                    showTransferStatus(getString(R.string.msg_unreachable_queued_fmt, outcome.reason))
                    refreshHeroAndPills()
                }
                is BleSendOutcome.Failed -> {
                    currentUiState = BleLinkUiState.ERROR
                    showTransferStatus(getString(R.string.msg_send_failed_fmt, outcome.reason))
                    refreshHeroAndPills()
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

    private fun showAddDeviceMethodDialog() {
        val items = arrayOf(
            getString(R.string.pair_method_ble),
            getString(R.string.pair_method_lan)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.pair_method_title)
            .setItems(items) { _, which ->
                if (which == 0) startBleDiscoveryDialog() else showLanFallbackPairDialog()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun startBleDiscoveryDialog() {
        if (!ensureBlePermissions()) return
        val found = LinkedHashMap<String, DiscoveredBleHeadunit>()
        val names = ArrayList<String>()

        bleClient.startScan(
            onFound = { hu ->
                if (!found.containsKey(hu.address)) {
                    found[hu.address] = hu
                    val hintLabel = hu.identityHintHex?.take(6) ?: hu.address.takeLast(5)
                    names.add("${getString(R.string.unverified_hint_fmt, hu.name)} [ID:$hintLabel, ${hu.rssi} dBm]")
                }
            },
            onError = { err -> runOnUiThread { showTransferStatus(err) } }
        )

        AlertDialog.Builder(this)
            .setTitle(R.string.ble_scan_title)
            .setMessage(R.string.ble_scan_body)
            .setPositiveButton(R.string.btn_view_scan_results) { _, _ ->
                bleClient.stopScan()
                if (found.isEmpty()) {
                    showTransferStatus(getString(R.string.ble_scan_empty))
                } else {
                    val list = found.values.toList()
                    AlertDialog.Builder(this)
                        .setTitle(R.string.ble_pick_device_title)
                        .setItems(names.toTypedArray()) { _, idx -> pairOverBle(list[idx]) }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
            }
            .setNegativeButton(android.R.string.cancel) { _, _ -> bleClient.stopScan() }
            .show()
    }

    private fun pairOverBle(target: DiscoveredBleHeadunit) {
        showTransferStatus(getString(R.string.pill_connecting))
        lifecycleScope.launch {
            val prompt = bleClient.initiateFirstTimePairing(target.address, target.name)
            if (prompt == null) {
                showTransferStatus(getString(R.string.msg_pair_aborted))
                return@launch
            }
            AlertDialog.Builder(this@MobileMainActivity)
                .setTitle(R.string.sas_title)
                .setMessage(getString(R.string.sas_body_fmt, prompt.headunitDisplayName, prompt.sasCode))
                .setPositiveButton(R.string.btn_sas_confirm) { _, _ ->
                    lifecycleScope.launch {
                        val committed = prompt.confirmAndCommit()
                        if (committed) {
                            refreshPeerList()
                            showTransferStatus(getString(R.string.msg_pair_committed_fmt, prompt.headunitDisplayName))
                        } else {
                            showTransferStatus(getString(R.string.msg_pair_aborted))
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel) { _, _ ->
                    bleClient.disconnect()
                    showTransferStatus(getString(R.string.msg_pair_aborted))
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
            hint = getString(R.string.lan_pair_hint)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.lan_pair_title)
            .setMessage(getString(R.string.lan_fallback_badge))
            .setView(input)
            .setPositiveButton(R.string.btn_start_pair) { _, _ ->
                val host = input.text.toString().trim()
                if (host.isNotEmpty()) pairOverLan(host, LanFallbackInfo.DEFAULT_PORT)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pairOverLan(host: String, port: Int) {
        showTransferStatus(getString(R.string.pill_connecting))
        lifecycleScope.launch {
            val res = try {
                lanClient.startFirstPairOverLan(host, port)
            } catch (e: Exception) {
                showTransferStatus(getString(R.string.msg_send_failed_fmt, e.message ?: "LAN"))
                null
            } ?: return@launch

            AlertDialog.Builder(this@MobileMainActivity)
                .setTitle(R.string.sas_title)
                .setMessage(
                    "${getString(R.string.lan_fallback_badge)}\n\n" +
                        getString(R.string.sas_body_fmt, res.headunitDisplayName, res.sasCode)
                )
                .setPositiveButton(R.string.btn_sas_confirm) { _, _ ->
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
                            showTransferStatus(getString(R.string.msg_pair_committed_fmt, res.headunitDisplayName))
                        } else {
                            showTransferStatus(getString(R.string.msg_pair_aborted))
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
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

    private fun showTransferStatus(msg: String) {
        cardShareTransfer.visibility = View.VISIBLE
        tvStatusLog.text = msg
    }
}
