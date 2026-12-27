/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.yuanav.navigation.web.LocalMapsEmbeddingProbe
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.BleCapabilityInspector
import com.yuanav.transport.ble.LocalDeviceIdentityStore
import com.yuanav.transport.lan.LanFallbackInfo
import com.yuanav.ui.AppLanguageOption
import com.yuanav.ui.AppThemeOption
import com.yuanav.ui.HeadunitLayoutOption
import com.yuanav.ui.UiFontScaleOption
import com.yuanav.ui.YuaNavAppearanceStore
import com.yuanav.updater.AppVariantTarget
import com.yuanav.updater.AvailableUpdate
import com.yuanav.updater.GitHubPrivateUpdater
import com.yuanav.updater.KeystorePatStore
import com.yuanav.updater.UpdateChannel
import com.yuanav.updater.UpdateCheckResult
import com.yuanav.updater.UpdateDownloadResult
import kotlinx.coroutines.launch
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Clean landscape Headunit Settings screen (v0.1.0-alpha.4).
 *
 * Groups:
 * - Language (independent per-app), Theme, UI Font Size
 * - Guidance Panel Font Size (100/125/150%), WebView HTML textZoom, Split Layout, One-Tap Reset
 * - Paired Phones, LAN Fallback, Car Environment Capability Matrix, Embedding Probe, Experimental Web Backup
 * - Public Anonymous GitHub Release Updater (NO PAT required, safe legacy PAT clear, blocked while navigating)
 */
class HeadunitSettingsActivity : AppCompatActivity() {

    private lateinit var appearanceStore: YuaNavAppearanceStore
    private lateinit var peerStore: AndroidKeystorePeerStore
    private lateinit var identityStore: LocalDeviceIdentityStore
    private lateinit var patStore: KeystorePatStore
    private val updater = GitHubPrivateUpdater()

    private lateinit var tvHuLanguageValue: TextView
    private lateinit var tvHuThemeValue: TextView
    private lateinit var tvHuUiFontValue: TextView
    private lateinit var tvHuPanelFontValue: TextView
    private lateinit var tvHuWebZoomValue: TextView
    private lateinit var tvHuSplitValue: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        appearanceStore = YuaNavAppearanceStore(this)
        appearanceStore.applyThemeAndLocale(applyLocaleNow = false)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_headunit_settings)

        peerStore = AndroidKeystorePeerStore(this)
        identityStore = LocalDeviceIdentityStore(this, "YN-HU")
        patStore = KeystorePatStore(this)

        tvHuLanguageValue = findViewById(R.id.tvHuLanguageValue)
        tvHuThemeValue = findViewById(R.id.tvHuThemeValue)
        tvHuUiFontValue = findViewById(R.id.tvHuUiFontValue)
        tvHuPanelFontValue = findViewById(R.id.tvHuPanelFontValue)
        tvHuWebZoomValue = findViewById(R.id.tvHuWebZoomValue)
        tvHuSplitValue = findViewById(R.id.tvHuSplitValue)

        findViewById<MaterialButton>(R.id.btnHuSettingsBack).setOnClickListener { finish() }
        findViewById<View>(R.id.rowHuLanguage).setOnClickListener { pickLanguage() }
        findViewById<View>(R.id.rowHuTheme).setOnClickListener { pickTheme() }
        findViewById<View>(R.id.rowHuUiFont).setOnClickListener { pickUiFont() }
        findViewById<View>(R.id.rowHuPanelFont).setOnClickListener { pickPanelFont() }
        findViewById<View>(R.id.rowHuWebZoom).setOnClickListener { pickWebZoom() }
        findViewById<View>(R.id.rowHuSplitLayout).setOnClickListener { pickSplitLayout() }
        findViewById<MaterialButton>(R.id.btnHuResetDefaults).setOnClickListener {
            appearanceStore.resetToDefaults()
            startService(Intent(this, HeadunitLinkReceiverService::class.java).apply {
                action = HeadunitLinkReceiverService.ACTION_REFRESH_LOCALE
            })
            Toast.makeText(this, R.string.msg_defaults_restored, Toast.LENGTH_SHORT).show()
            refreshSummaries()
        }

        findViewById<MaterialButton>(R.id.btnHuManagePeers).setOnClickListener { showPairedPeersDialog() }
        findViewById<MaterialButton>(R.id.btnHuLanToggle).setOnClickListener { toggleLanFallback() }
        findViewById<MaterialButton>(R.id.btnHuEnvMatrix).setOnClickListener { showEnvironmentMatrixDialog() }
        findViewById<MaterialButton>(R.id.btnHuEmbeddingProbe).setOnClickListener { showEmbeddingProbeDialog() }
        findViewById<MaterialButton>(R.id.btnHuOpenWebBackup).setOnClickListener {
            startActivity(Intent(this, HeadunitMainActivity::class.java).apply {
                action = HeadunitMainActivity.ACTION_OPEN_WEB_PREVIEW
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            })
            finish()
        }
        findViewById<MaterialButton>(R.id.btnHuDiagnostics).setOnClickListener { showDiagnosticsDialog() }
        findViewById<MaterialButton>(R.id.btnHuCheckUpdate).setOnClickListener {
            if (HeadunitSessionStateHolder.displayMode != HeadunitDisplayMode.IDLE_STANDBY) {
                Toast.makeText(this, R.string.msg_update_blocked_nav, Toast.LENGTH_LONG).show()
            } else {
                showUpdaterDialog()
            }
        }

        refreshSummaries()
    }

    private fun refreshSummaries() {
        tvHuLanguageValue.text = when (appearanceStore.language) {
            AppLanguageOption.FOLLOW_SYSTEM -> getString(R.string.lang_system)
            AppLanguageOption.ZH_TW -> getString(R.string.lang_zh_tw)
            AppLanguageOption.ZH_CN -> getString(R.string.lang_zh_cn)
            AppLanguageOption.ENGLISH -> getString(R.string.lang_en)
        }
        tvHuThemeValue.text = when (appearanceStore.theme) {
            AppThemeOption.FOLLOW_SYSTEM -> getString(R.string.theme_system)
            AppThemeOption.LIGHT -> getString(R.string.theme_light)
            AppThemeOption.DARK -> getString(R.string.theme_dark)
        }
        tvHuUiFontValue.text = fontLabel(appearanceStore.uiFontScale)
        tvHuPanelFontValue.text = fontLabel(appearanceStore.headunitPanelFontScale)
        tvHuWebZoomValue.text = "${appearanceStore.webViewTextZoomPercent}%"
        tvHuSplitValue.text = when (appearanceStore.headunitLayout) {
            HeadunitLayoutOption.SPLIT_65_35 -> getString(R.string.layout_65_35)
            HeadunitLayoutOption.SPLIT_60_40 -> getString(R.string.layout_60_40)
            HeadunitLayoutOption.SPLIT_70_30 -> getString(R.string.layout_70_30)
            HeadunitLayoutOption.FULLSCREEN_MAP -> getString(R.string.layout_fullscreen)
        }
    }

    private fun fontLabel(opt: UiFontScaleOption): String = when (opt) {
        UiFontScaleOption.STANDARD -> getString(R.string.font_standard)
        UiFontScaleOption.LARGE -> getString(R.string.font_large)
        UiFontScaleOption.EXTRA_LARGE -> getString(R.string.font_xlarge)
    }

    private fun pickLanguage() {
        val labels = arrayOf(
            getString(R.string.lang_system),
            getString(R.string.lang_zh_tw),
            getString(R.string.lang_zh_cn),
            getString(R.string.lang_en)
        )
        val vals = listOf(
            AppLanguageOption.FOLLOW_SYSTEM,
            AppLanguageOption.ZH_TW,
            AppLanguageOption.ZH_CN,
            AppLanguageOption.ENGLISH
        )
        val idx = vals.indexOf(appearanceStore.language).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_language)
            .setSingleChoiceItems(labels, idx) { d, w ->
                appearanceStore.setAndApplyLanguage(vals[w])
                startService(Intent(this, HeadunitLinkReceiverService::class.java).apply {
                    action = HeadunitLinkReceiverService.ACTION_REFRESH_LOCALE
                })
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickTheme() {
        val labels = arrayOf(
            getString(R.string.theme_system),
            getString(R.string.theme_light),
            getString(R.string.theme_dark)
        )
        val vals = listOf(AppThemeOption.FOLLOW_SYSTEM, AppThemeOption.LIGHT, AppThemeOption.DARK)
        val idx = vals.indexOf(appearanceStore.theme).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_theme)
            .setSingleChoiceItems(labels, idx) { d, w ->
                appearanceStore.setAndApplyTheme(vals[w])
                refreshSummaries()
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickUiFont() {
        val labels = arrayOf(
            getString(R.string.font_standard),
            getString(R.string.font_large),
            getString(R.string.font_xlarge)
        )
        val vals = listOf(UiFontScaleOption.STANDARD, UiFontScaleOption.LARGE, UiFontScaleOption.EXTRA_LARGE)
        val idx = vals.indexOf(appearanceStore.uiFontScale).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_ui_font)
            .setSingleChoiceItems(labels, idx) { d, w ->
                appearanceStore.uiFontScale = vals[w]
                refreshSummaries()
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickPanelFont() {
        val labels = arrayOf(
            getString(R.string.font_standard),
            getString(R.string.font_large),
            getString(R.string.font_xlarge)
        )
        val vals = listOf(UiFontScaleOption.STANDARD, UiFontScaleOption.LARGE, UiFontScaleOption.EXTRA_LARGE)
        val idx = vals.indexOf(appearanceStore.headunitPanelFontScale).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_panel_font)
            .setSingleChoiceItems(labels, idx) { d, w ->
                appearanceStore.headunitPanelFontScale = vals[w]
                refreshSummaries()
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickWebZoom() {
        val labels = arrayOf("100%", "125%", "150%")
        val vals = listOf(100, 125, 150)
        val idx = vals.indexOf(appearanceStore.webViewTextZoomPercent).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_web_zoom)
            .setSingleChoiceItems(labels, idx) { d, w ->
                appearanceStore.webViewTextZoomPercent = vals[w]
                refreshSummaries()
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickSplitLayout() {
        val labels = arrayOf(
            getString(R.string.layout_65_35),
            getString(R.string.layout_60_40),
            getString(R.string.layout_70_30),
            getString(R.string.layout_fullscreen)
        )
        val vals = HeadunitLayoutOption.entries
        val idx = vals.indexOf(appearanceStore.headunitLayout).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_split_layout)
            .setSingleChoiceItems(labels, idx) { d, w ->
                appearanceStore.headunitLayout = vals[w]
                refreshSummaries()
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showPairedPeersDialog() {
        val peers = peerStore.loadAllPeers()
        if (peers.isEmpty()) {
            Toast.makeText(this, R.string.msg_no_paired_phones, Toast.LENGTH_SHORT).show()
            return
        }
        val names = peers.map { "${it.displayName} [${it.transportType}]" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_manage_peers)
            .setItems(names) { _, idx ->
                val target = peers[idx]
                AlertDialog.Builder(this)
                    .setTitle(target.displayName)
                    .setMessage("Revoke permanent trust key for ${target.displayName}?")
                    .setPositiveButton(android.R.string.ok) { _, _ ->
                        peerStore.revokePeer(target.peerIdentityId)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    private fun toggleLanFallback() {
        val next = !HeadunitSessionStateHolder.lanFallbackActive
        HeadunitSessionStateHolder.lanFallbackActive = next
        val action = if (next) {
            HeadunitLinkReceiverService.ACTION_START_LAN_FALLBACK
        } else {
            HeadunitLinkReceiverService.ACTION_STOP_LAN_FALLBACK
        }
        startService(Intent(this, HeadunitLinkReceiverService::class.java).apply { this.action = action })
        val msg = if (next) {
            "LAN Fallback ON (${findLocalIpv4()}:${LanFallbackInfo.DEFAULT_PORT})"
        } else {
            getString(R.string.lan_stopped)
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    private fun showEnvironmentMatrixDialog() {
        val (snap, eval) = HeadunitEnvironmentInspector.inspect(this)
        val reportText = buildString {
            appendLine("Tier: ${eval.tier}")
            appendLine("Recommended Route: ${eval.recommendedRoute}")
            appendLine("Android API: ${snap.androidSdkInt} · ABIs: ${snap.abiList.joinToString()}")
            appendLine("GMS: ${snap.gmsInstalled} (${snap.gmsVersion ?: "N/A"})")
            appendLine("Google Maps: ${snap.mapsInstalled} (${snap.mapsVersion ?: "N/A"})")
            appendLine("Android Auto: ${snap.androidAutoInstalled} (${snap.androidAutoVersion ?: "N/A"})")
            appendLine("Open Headunit (OHU): ${snap.openHeadunitInstalled} (${snap.openHeadunitVersion ?: "N/A"})")
            appendLine("AA Self-Mode Path: ${eval.aaLaunchPath}")
            appendLine("Manual Headunit Server After Reboot: ${eval.requiresManualHeadunitServerAfterReboot}")
            appendLine("WebView: ${snap.webViewPackage ?: "N/A"} ${snap.webViewVersion ?: "N/A"} (${eval.webViewCompatibility})")
            appendLine("HW H.264 Decoders: ${snap.hardwareH264Decoders.ifEmpty { listOf("None") }.joinToString()}")
            appendLine("HW HEVC Decoders: ${snap.hardwareHevcDecoders.ifEmpty { listOf("None") }.joinToString()}")
            if (eval.diagnosticNotes.isNotEmpty()) {
                appendLine()
                eval.diagnosticNotes.forEach { appendLine("• $it") }
            }
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_env_matrix)
            .setMessage(reportText)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showEmbeddingProbeDialog() {
        val r = LocalMapsEmbeddingProbe.runNonPrivilegedProbe(this, HeadunitSettingsActivity::class.java)
        val reportText = buildString {
            appendLine("Android API Level: ${r.androidSdkInt}")
            appendLine("Google Maps Installed: ${r.googleMapsInstalled} (${r.googleMapsVersion ?: "N/A"})")
            appendLine()
            appendLine("A1 (Activity Embedding): ${r.a1Reason}")
            appendLine()
            appendLine("A2 (VirtualDisplay non-privileged):")
            appendLine("  - VirtualDisplay created: ${r.a2VirtualDisplayCreated}")
            appendLine("  - Own YuaNav Activity allowed: ${r.a2OwnActivityAllowedOnVirtualDisplay}")
            appendLine("  - External 3rd-party Activity allowed: ${r.a2ExternalThirdPartyAllowedOnVirtualDisplay}")
            appendLine("  - Detail: ${r.a2ExternalProbeDetail}")
            appendLine()
            appendLine("A3 (Split-Screen LAUNCH_ADJACENT): Supported (${r.a3SplitScreenLaunchAdjacentSupported})")
            appendLine("A4 (Large-Font Overlay SYSTEM_ALERT_WINDOW): Granted=${r.a4OverlayPermissionGranted}")
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_embedding_poc)
            .setMessage(reportText)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showDiagnosticsDialog() {
        val ble = BleCapabilityInspector.inspect(this)
        val msg = buildString {
            appendLine("App: com.yuanav.headunit v0.1.0-alpha.4 (versionCode=4)")
            appendLine("License: AGPL-3.0-only (zero proprietary Google SDKs or private keys)")
            appendLine("Wire Protocol: v2 (Identity Prefix: ${identityStore.getOrCreateIdentityId().take(12)}…)")
            appendLine("BLE Lifecycle State: ${HeadunitLinkReceiverService.currentLifecycleState}")
            appendLine("BLE Audio Touched (HFP/A2DP/AVRCP): ${ble.audioProfilesTouched}")
            appendLine("Paired Phones: ${peerStore.loadAllPeers().size}")
            appendLine("LAN Fallback Active: ${HeadunitSessionStateHolder.lanFallbackActive} (${findLocalIpv4()}:${LanFallbackInfo.DEFAULT_PORT})")
            appendLine("Current Mode: ${HeadunitSessionStateHolder.displayMode}")
            appendLine("Updater Mode: Public Anonymous (Legacy PAT stored: ${patStore.hasToken()})")
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_diagnostics)
            .setMessage(msg)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun showUpdaterDialog() {
        val channelLabel = when (patStore.channel) {
            UpdateChannel.ALPHA -> getString(R.string.updater_channel_alpha)
            UpdateChannel.BETA -> getString(R.string.updater_channel_beta)
            UpdateChannel.STABLE -> getString(R.string.updater_channel_stable)
        }
        val patStatus = if (patStore.hasToken()) {
            getString(R.string.updater_pat_saved)
        } else {
            getString(R.string.updater_pat_empty)
        }
        val items = arrayOf(
            getString(R.string.updater_check_now),
            getString(R.string.updater_switch_channel_fmt, channelLabel),
            getString(R.string.updater_clear_legacy_pat_fmt, patStatus),
            getString(R.string.updater_set_optional_pat_fmt, patStatus),
            getString(R.string.updater_open_manual)
        )
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.updater_title_fmt, "v0.1.0-alpha.4"))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> runUpdateCheck()
                    1 -> {
                        patStore.channel = when (patStore.channel) {
                            UpdateChannel.ALPHA -> UpdateChannel.BETA
                            UpdateChannel.BETA -> UpdateChannel.STABLE
                            UpdateChannel.STABLE -> UpdateChannel.ALPHA
                        }
                        Toast.makeText(this, patStore.channel.name, Toast.LENGTH_SHORT).show()
                    }
                    2 -> {
                        patStore.clearToken()
                        Toast.makeText(this, R.string.msg_pat_cleared, Toast.LENGTH_SHORT).show()
                    }
                    3 -> promptForPat()
                    4 -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GitHubPrivateUpdater.MANUAL_RELEASES_URL)))
                }
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    private fun promptForPat() {
        val input = EditText(this).apply { hint = getString(R.string.updater_pat_hint) }
        AlertDialog.Builder(this)
            .setTitle(R.string.updater_pat_title)
            .setMessage(R.string.updater_pat_desc)
            .setView(input)
            .setPositiveButton(R.string.btn_save_encrypted) { _, _ ->
                patStore.saveToken(input.text.toString())
                Toast.makeText(this, R.string.msg_pat_saved, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun runUpdateCheck() {
        lifecycleScope.launch {
            val result = updater.checkForUpdates(
                bearerToken = patStore.loadToken(),
                currentVersionName = "0.1.0-alpha.4",
                channel = patStore.channel,
                target = AppVariantTarget.HEADUNIT
            )
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> promptInstallUpdate(result.update)
                is UpdateCheckResult.UpToDate ->
                    Toast.makeText(this@HeadunitSettingsActivity, getString(R.string.msg_up_to_date_fmt, result.currentVersion), Toast.LENGTH_LONG).show()
                is UpdateCheckResult.Offline ->
                    Toast.makeText(this@HeadunitSettingsActivity, result.reason, Toast.LENGTH_LONG).show()
                is UpdateCheckResult.AuthRequired -> {
                    AlertDialog.Builder(this@HeadunitSettingsActivity)
                        .setTitle(R.string.updater_auth_title)
                        .setMessage(result.reason)
                        .setPositiveButton(R.string.updater_pat_title) { _, _ -> promptForPat() }
                        .setNeutralButton(R.string.btn_manual_download) { _, _ ->
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(result.manualReleaseUrl)))
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                is UpdateCheckResult.RateLimited ->
                    Toast.makeText(this@HeadunitSettingsActivity, result.reason, Toast.LENGTH_LONG).show()
                is UpdateCheckResult.Error ->
                    Toast.makeText(this@HeadunitSettingsActivity, result.reason, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun promptInstallUpdate(update: AvailableUpdate) {
        val previewBadge = if (update.isPreview) getString(R.string.updater_preview_badge) else ""
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.updater_found_title_fmt, update.tagName))
            .setMessage(getString(R.string.updater_found_desc_fmt, previewBadge, update.title, update.apkAsset.name))
            .setPositiveButton(R.string.btn_download_verify) { _, _ -> downloadAndVerify(update) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun downloadAndVerify(update: AvailableUpdate) {
        lifecycleScope.launch {
            when (
                val res = updater.downloadAndVerifyUpdate(
                    context = this@HeadunitSettingsActivity,
                    bearerToken = patStore.loadToken(),
                    update = update,
                    target = AppVariantTarget.HEADUNIT,
                    onProgress = { _, _ -> }
                )
            ) {
                is UpdateDownloadResult.ReadyToInstall -> {
                    val intent = GitHubPrivateUpdater.buildOfficialInstallIntent(
                        this@HeadunitSettingsActivity,
                        "$packageName.fileprovider",
                        File(res.apkPath)
                    )
                    startActivity(intent)
                }
                is UpdateDownloadResult.Cancelled ->
                    Toast.makeText(this@HeadunitSettingsActivity, res.reason, Toast.LENGTH_SHORT).show()
                is UpdateDownloadResult.Failed -> {
                    AlertDialog.Builder(this@HeadunitSettingsActivity)
                        .setTitle(R.string.updater_blocked_title)
                        .setMessage(res.reason)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
        }
    }

    private fun findLocalIpv4(): String {
        return try {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
                ?.hostAddress ?: "127.0.0.1"
        } catch (_: Exception) {
            "127.0.0.1"
        }
    }
}
