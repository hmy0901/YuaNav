/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.yuanav.backend.OpenHeadunitSettingsContract
import com.yuanav.navigation.NavigationCoordinator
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
 * Responsive Headunit Settings screen (v0.1.0-alpha.5).
 *
 * Groups:
 * - Default Navigation Mode, BLE Auto-Launch, Replacement Confirmation & Arrival Auto-Return (P0-D/E)
 * - Open Headunit Real Settings Integration via official AutomationReceiver ordered broadcast (P0-B/C)
 * - Independent Language, Theme, UI Font Size, Panel Font Size (100/125/150/200%), Split Layout
 * - Paired Phones, LAN Fallback, Environment Matrix, Embedding Probe, Web Backup, Public Updater
 */
class HeadunitSettingsActivity : AppCompatActivity() {

    private lateinit var appearanceStore: YuaNavAppearanceStore
    private lateinit var peerStore: AndroidKeystorePeerStore
    private lateinit var identityStore: LocalDeviceIdentityStore
    private lateinit var patStore: KeystorePatStore
    private val updater = GitHubPrivateUpdater()

    private lateinit var settingsColumnsContainer: LinearLayout
    private lateinit var settingsLeftColumn: LinearLayout
    private lateinit var settingsRightColumn: LinearLayout

    private lateinit var tvHuDefaultNavModeValue: TextView
    private lateinit var tvHuAutoStartBleValue: TextView
    private lateinit var tvHuConfirmReplaceValue: TextView
    private lateinit var tvHuAaPresentationValue: TextView
    private lateinit var tvHuAaFallbackMapsValue: TextView
    private lateinit var tvHuAutoReturnArrivalValue: TextView
    private lateinit var tvHuArrivalDelayValue: TextView
    private lateinit var tvHuAutoReturnCancelValue: TextView

    private lateinit var tvHuLanguageValue: TextView
    private lateinit var tvHuThemeValue: TextView
    private lateinit var tvHuUiFontValue: TextView
    private lateinit var tvHuPanelFontValue: TextView
    private lateinit var tvHuWebZoomValue: TextView
    private lateinit var tvHuSplitValue: TextView

    private lateinit var tvOhuIntegrationStatus: TextView
    private lateinit var btnOhuSync: MaterialButton
    private lateinit var btnOhuConfigure: MaterialButton
    private lateinit var btnOhuNightLive: MaterialButton
    private lateinit var btnOhuOpenApp: MaterialButton

    override fun onCreate(savedInstanceState: Bundle?) {
        appearanceStore = YuaNavAppearanceStore(this)
        appearanceStore.applyThemeAndLocale(applyLocaleNow = false)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_headunit_settings)

        peerStore = AndroidKeystorePeerStore(this)
        identityStore = LocalDeviceIdentityStore(this, "YN-HU")
        patStore = KeystorePatStore(this)

        val root = findViewById<View>(R.id.settingsRootContainer)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        settingsColumnsContainer = findViewById(R.id.settingsColumnsContainer)
        settingsLeftColumn = findViewById(R.id.settingsLeftColumn)
        settingsRightColumn = findViewById(R.id.settingsRightColumn)

        tvHuDefaultNavModeValue = findViewById(R.id.tvHuDefaultNavModeValue)
        tvHuAutoStartBleValue = findViewById(R.id.tvHuAutoStartBleValue)
        tvHuConfirmReplaceValue = findViewById(R.id.tvHuConfirmReplaceValue)
        tvHuAaPresentationValue = findViewById(R.id.tvHuAaPresentationValue)
        tvHuAaFallbackMapsValue = findViewById(R.id.tvHuAaFallbackMapsValue)
        tvHuAutoReturnArrivalValue = findViewById(R.id.tvHuAutoReturnArrivalValue)
        tvHuArrivalDelayValue = findViewById(R.id.tvHuArrivalDelayValue)
        tvHuAutoReturnCancelValue = findViewById(R.id.tvHuAutoReturnCancelValue)

        tvHuLanguageValue = findViewById(R.id.tvHuLanguageValue)
        tvHuThemeValue = findViewById(R.id.tvHuThemeValue)
        tvHuUiFontValue = findViewById(R.id.tvHuUiFontValue)
        tvHuPanelFontValue = findViewById(R.id.tvHuPanelFontValue)
        tvHuWebZoomValue = findViewById(R.id.tvHuWebZoomValue)
        tvHuSplitValue = findViewById(R.id.tvHuSplitValue)

        tvOhuIntegrationStatus = findViewById(R.id.tvOhuIntegrationStatus)
        btnOhuSync = findViewById(R.id.btnOhuSync)
        btnOhuConfigure = findViewById(R.id.btnOhuConfigure)
        btnOhuNightLive = findViewById(R.id.btnOhuNightLive)
        btnOhuOpenApp = findViewById(R.id.btnOhuOpenApp)

        findViewById<MaterialButton>(R.id.btnHuSettingsBack).setOnClickListener { finish() }

        // Group 1: Automation & Lifecycle
        findViewById<View>(R.id.rowHuDefaultNavMode).setOnClickListener { pickDefaultNavMode() }
        findViewById<View>(R.id.rowHuAutoStartBle).setOnClickListener {
            appearanceStore.autoStartOnBleReceive = !appearanceStore.autoStartOnBleReceive
            refreshSummaries()
        }
        findViewById<View>(R.id.rowHuConfirmReplace).setOnClickListener {
            appearanceStore.confirmReplaceWhileNavigating = !appearanceStore.confirmReplaceWhileNavigating
            refreshSummaries()
        }
        findViewById<View>(R.id.rowHuAaPresentation).setOnClickListener { pickAaPresentation() }
        findViewById<View>(R.id.rowHuAaFallbackMaps).setOnClickListener {
            appearanceStore.fallbackToNativeMapsOnAaFailure = !appearanceStore.fallbackToNativeMapsOnAaFailure
            refreshSummaries()
        }
        findViewById<View>(R.id.rowHuAutoReturnArrival).setOnClickListener {
            appearanceStore.autoReturnHomeOnArrival = !appearanceStore.autoReturnHomeOnArrival
            refreshSummaries()
        }
        findViewById<View>(R.id.rowHuArrivalDelay).setOnClickListener { pickArrivalDelay() }
        findViewById<View>(R.id.rowHuAutoReturnCancel).setOnClickListener {
            appearanceStore.autoReturnHomeOnManualCancel = !appearanceStore.autoReturnHomeOnManualCancel
            refreshSummaries()
        }

        // Group 2 & 3: Appearance & Layout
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

        // Group 4: Open Headunit Real IPC Settings
        btnOhuSync.setOnClickListener { syncOpenHeadunitStateAndSettings() }
        btnOhuConfigure.setOnClickListener { showOpenHeadunitConfigMenu() }
        btnOhuNightLive.setOnClickListener { pickLiveAaNightMode() }
        btnOhuOpenApp.setOnClickListener {
            if (!OpenHeadunitBridge.openOpenHeadunitSettings(this)) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(OpenHeadunitBridge.OPEN_HEADUNIT_GITHUB_URL)))
            }
        }

        // Group 5 & 6: Connection, Diagnostics & Public Updater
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

        applyResponsiveColumns()
        refreshSummaries()
        refreshOhuIntegrationUi()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyResponsiveColumns()
    }

    private fun applyResponsiveColumns() {
        val wide = resources.configuration.screenWidthDp >= 640
        val density = resources.displayMetrics.density
        val gapPx = (10 * density).toInt()
        if (wide) {
            settingsColumnsContainer.orientation = LinearLayout.HORIZONTAL
            settingsLeftColumn.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = gapPx
            }
            settingsRightColumn.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = gapPx
            }
        } else {
            settingsColumnsContainer.orientation = LinearLayout.VERTICAL
            settingsLeftColumn.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            settingsRightColumn.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun refreshSummaries() {
        val defaultMode = NavigationCoordinator.DefaultNavMode.fromName(appearanceStore.defaultNavigationModeName)
        tvHuDefaultNavModeValue.text = when (defaultMode) {
            NavigationCoordinator.DefaultNavMode.AA_SELF_MODE -> getString(R.string.nav_mode_aa)
            NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE -> getString(R.string.nav_mode_maps)
            NavigationCoordinator.DefaultNavMode.ASK_EACH_TIME -> getString(R.string.nav_mode_ask)
        }
        val onText = getString(R.string.toggle_on)
        val offText = getString(R.string.toggle_off)
        tvHuAutoStartBleValue.text = if (appearanceStore.autoStartOnBleReceive) onText else offText
        tvHuConfirmReplaceValue.text = if (appearanceStore.confirmReplaceWhileNavigating) onText else offText
        val pres = NavigationCoordinator.AaLaunchPresentation.fromName(appearanceStore.aaLaunchPresentationName)
        tvHuAaPresentationValue.text = when (pres) {
            NavigationCoordinator.AaLaunchPresentation.SPLIT_SCREEN_ADJACENT -> getString(R.string.aa_pres_split)
            NavigationCoordinator.AaLaunchPresentation.FULLSCREEN_WITH_OVERLAY -> getString(R.string.aa_pres_fullscreen)
        }
        tvHuAaFallbackMapsValue.text = if (appearanceStore.fallbackToNativeMapsOnAaFailure) onText else offText
        tvHuAutoReturnArrivalValue.text = if (appearanceStore.autoReturnHomeOnArrival) onText else offText
        tvHuArrivalDelayValue.text = when (appearanceStore.arrivalReturnDelaySeconds) {
            0 -> getString(R.string.delay_0s)
            5 -> getString(R.string.delay_5s)
            10 -> getString(R.string.delay_10s)
            else -> getString(R.string.delay_3s)
        }
        tvHuAutoReturnCancelValue.text = if (appearanceStore.autoReturnHomeOnManualCancel) onText else offText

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

    private fun refreshOhuIntegrationUi() {
        val (snap, _) = HeadunitEnvironmentInspector.inspect(this)
        HeadunitSessionStateHolder.lastEnvSnapshot = snap
        val installed = snap.openHeadunitInstalled
        btnOhuSync.isEnabled = installed
        btnOhuNightLive.isEnabled = installed

        if (!installed) {
            tvOhuIntegrationStatus.text = getString(R.string.ohu_status_not_installed)
            btnOhuConfigure.isEnabled = false
            return
        }
        val extEnabled = HeadunitSessionStateHolder.ohuExternalConfigEnabled
        val ver = HeadunitSessionStateHolder.lastOhuStateReply?.versionName ?: snap.openHeadunitVersion ?: "OK"
        when (extEnabled) {
            true -> {
                tvOhuIntegrationStatus.text = getString(R.string.ohu_status_ready_fmt, ver)
                btnOhuConfigure.isEnabled = true
            }
            false -> {
                tvOhuIntegrationStatus.text = getString(R.string.ohu_status_ext_disabled)
                btnOhuConfigure.isEnabled = false
            }
            null -> {
                tvOhuIntegrationStatus.text = getString(R.string.env_ohu_ok_fmt, ver)
                btnOhuConfigure.isEnabled = true
            }
        }
    }

    private fun syncOpenHeadunitStateAndSettings() {
        OpenHeadunitBridge.queryLiveState(this) { stateReply ->
            HeadunitSessionStateHolder.lastOhuStateReply = stateReply
            OpenHeadunitBridge.readSettings(this) { settingsReply ->
                HeadunitSessionStateHolder.ohuExternalConfigEnabled = settingsReply.externalConfigEnabled
                if (settingsReply.ok && settingsReply.config != null) {
                    HeadunitSessionStateHolder.lastOhuConfig = settingsReply.config
                }
                refreshOhuIntegrationUi()
                val msg = if (settingsReply.ok && settingsReply.config != null) {
                    val c = settingsReply.config!!
                    "OHU ${stateReply.versionName ?: "OK"}: ${c.resolution.label}, DPI=${c.dpiPixelDensity}, ${c.fpsLimit}fps, ${c.videoCodec.label}, MapsAudioOnly=${c.mapsAudioOnly}"
                } else {
                    settingsReply.error ?: getString(R.string.ohu_status_ext_disabled)
                }
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showOpenHeadunitConfigMenu() {
        val current = HeadunitSessionStateHolder.lastOhuConfig ?: OpenHeadunitSettingsContract.OpenHeadunitConfig()
        val preset = OpenHeadunitSettingsContract.AaDisplayScalePreset.fromName(appearanceStore.aaDisplayScalePresetName)
        val plan = OpenHeadunitSettingsContract.computeDpiScalePlan(current.resolution, preset)

        val items = arrayOf(
            "AA Display Scale Target: ${preset.label} (DPI=${plan.requestedDpi}, canvas ${plan.estimatedCanvasWidthDp}×${plan.estimatedCanvasHeightDp}dp)",
            "AA Negotiated Resolution: ${current.resolution.label}",
            "AA Frame Rate Limit: ${current.fpsLimit} FPS",
            "AA Video Codec: ${current.videoCodec.label}",
            "Maps Audio Only (Preserve Car HFP/A2DP): ${if (current.mapsAudioOnly) "ON" else "OFF"}",
            "AA Fullscreen Mode: ${current.fullscreenMode.label}",
            "Hide AA Status Icons (Clock/Battery/Signal): ${if (current.hideChromeStatusIcons) "ON" else "OFF"}",
            "Right-Hand Drive: ${if (current.rightHandDrive) "ON" else "OFF"}",
            "Apply & Verify in Open Headunit Now"
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.settings_group_ohu_ipc)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> pickAaScalePreset(current)
                    1 -> pickAaResolution(current)
                    2 -> updateLocalDraftConfig(current.copy(fpsLimit = if (current.fpsLimit <= 30) 60 else 30))
                    3 -> {
                        val next = when (current.videoCodec) {
                            OpenHeadunitSettingsContract.AaVideoCodec.AUTO -> OpenHeadunitSettingsContract.AaVideoCodec.H264
                            OpenHeadunitSettingsContract.AaVideoCodec.H264 -> OpenHeadunitSettingsContract.AaVideoCodec.H265
                            OpenHeadunitSettingsContract.AaVideoCodec.H265 -> OpenHeadunitSettingsContract.AaVideoCodec.AUTO
                        }
                        updateLocalDraftConfig(current.copy(videoCodec = next))
                    }
                    4 -> updateLocalDraftConfig(current.copy(mapsAudioOnly = !current.mapsAudioOnly))
                    5 -> {
                        val all = OpenHeadunitSettingsContract.AaFullscreenMode.entries
                        val next = all[(all.indexOf(current.fullscreenMode) + 1) % all.size]
                        updateLocalDraftConfig(current.copy(fullscreenMode = next))
                    }
                    6 -> updateLocalDraftConfig(current.copy(hideChromeStatusIcons = !current.hideChromeStatusIcons))
                    7 -> updateLocalDraftConfig(current.copy(rightHandDrive = !current.rightHandDrive))
                    8 -> applyConfigToOpenHeadunit(current)
                }
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    private fun pickAaScalePreset(current: OpenHeadunitSettingsContract.OpenHeadunitConfig) {
        val presets = OpenHeadunitSettingsContract.AaDisplayScalePreset.entries
        val labels = presets.map { p ->
            val plan = OpenHeadunitSettingsContract.computeDpiScalePlan(current.resolution, p)
            val floorNote = if (plan.requiresFloorOverride) " [Floor Override]" else ""
            "${p.label} — DPI ${plan.requestedDpi} (${plan.estimatedCanvasWidthDp}×${plan.estimatedCanvasHeightDp}dp)$floorNote"
        }.toTypedArray()
        val idx = presets.indexOf(
            OpenHeadunitSettingsContract.AaDisplayScalePreset.fromName(appearanceStore.aaDisplayScalePresetName)
        ).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("AA Display & Road-Label Scale Target")
            .setSingleChoiceItems(labels, idx) { d, w ->
                val chosen = presets[w]
                appearanceStore.aaDisplayScalePresetName = chosen.name
                val plan = OpenHeadunitSettingsContract.computeDpiScalePlan(current.resolution, chosen)
                val updated = current.copy(
                    dpiPixelDensity = plan.requestedDpi,
                    dpiFloorOverride = plan.requiresFloorOverride
                )
                d.dismiss()
                updateLocalDraftConfig(updated)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickAaResolution(current: OpenHeadunitSettingsContract.OpenHeadunitConfig) {
        val all = OpenHeadunitSettingsContract.AaResolution.entries
        val labels = all.map { it.label }.toTypedArray()
        val idx = all.indexOf(current.resolution).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("AA Negotiated Resolution")
            .setSingleChoiceItems(labels, idx) { d, w ->
                val chosenRes = all[w]
                val preset = OpenHeadunitSettingsContract.AaDisplayScalePreset.fromName(appearanceStore.aaDisplayScalePresetName)
                val plan = OpenHeadunitSettingsContract.computeDpiScalePlan(chosenRes, preset)
                d.dismiss()
                updateLocalDraftConfig(
                    current.copy(
                        resolution = chosenRes,
                        dpiPixelDensity = plan.requestedDpi,
                        dpiFloorOverride = plan.requiresFloorOverride
                    )
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun updateLocalDraftConfig(updated: OpenHeadunitSettingsContract.OpenHeadunitConfig) {
        HeadunitSessionStateHolder.lastOhuConfig = updated
        showOpenHeadunitConfigMenu()
    }

    private fun applyConfigToOpenHeadunit(config: OpenHeadunitSettingsContract.OpenHeadunitConfig) {
        OpenHeadunitBridge.applySettings(this, config) { reply ->
            HeadunitSessionStateHolder.ohuExternalConfigEnabled = reply.externalConfigEnabled
            refreshOhuIntegrationUi()
            if (reply.ok) {
                val suffix = if (reply.restartNeeded) getString(R.string.msg_ohu_restart_suffix) else ""
                Toast.makeText(
                    this,
                    getString(R.string.msg_ohu_applied_fmt, reply.importedKeys, suffix),
                    Toast.LENGTH_LONG
                ).show()
            } else {
                AlertDialog.Builder(this)
                    .setTitle(R.string.settings_group_ohu_ipc)
                    .setMessage(reply.error ?: getString(R.string.ohu_status_ext_disabled))
                    .setPositiveButton(R.string.ohu_open_app_btn) { _, _ ->
                        OpenHeadunitBridge.openOpenHeadunitSettings(this)
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }

    private fun pickLiveAaNightMode() {
        val modes = listOf(
            OpenHeadunitSettingsContract.AaNightMode.AUTO,
            OpenHeadunitSettingsContract.AaNightMode.DAY,
            OpenHeadunitSettingsContract.AaNightMode.NIGHT
        )
        val labels = modes.map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.ohu_night_live_btn)
            .setItems(labels) { _, which ->
                val ok = OpenHeadunitBridge.setNightModeLive(this, modes[which])
                Toast.makeText(
                    this,
                    if (ok) "Sent AA Night Mode: ${modes[which].label}" else "Failed to send AA Night Mode",
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickDefaultNavMode() {
        val vals = listOf(
            NavigationCoordinator.DefaultNavMode.AA_SELF_MODE,
            NavigationCoordinator.DefaultNavMode.GOOGLE_MAPS_NATIVE,
            NavigationCoordinator.DefaultNavMode.ASK_EACH_TIME
        )
        val labels = arrayOf(
            getString(R.string.nav_mode_aa),
            getString(R.string.nav_mode_maps),
            getString(R.string.nav_mode_ask)
        )
        val cur = NavigationCoordinator.DefaultNavMode.fromName(appearanceStore.defaultNavigationModeName)
        val idx = vals.indexOf(cur).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_default_nav_mode)
            .setSingleChoiceItems(labels, idx) { d, w ->
                appearanceStore.defaultNavigationModeName = vals[w].name
                refreshSummaries()
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickAaPresentation() {
        val vals = listOf(
            NavigationCoordinator.AaLaunchPresentation.SPLIT_SCREEN_ADJACENT,
            NavigationCoordinator.AaLaunchPresentation.FULLSCREEN_WITH_OVERLAY
        )
        val labels = arrayOf(
            getString(R.string.aa_pres_split),
            getString(R.string.aa_pres_fullscreen)
        )
        val cur = NavigationCoordinator.AaLaunchPresentation.fromName(appearanceStore.aaLaunchPresentationName)
        val idx = vals.indexOf(cur).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_aa_presentation)
            .setSingleChoiceItems(labels, idx) { d, w ->
                appearanceStore.aaLaunchPresentationName = vals[w].name
                refreshSummaries()
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickArrivalDelay() {
        val vals = listOf(0, 3, 5, 10)
        val labels = arrayOf(
            getString(R.string.delay_0s),
            getString(R.string.delay_3s),
            getString(R.string.delay_5s),
            getString(R.string.delay_10s)
        )
        val idx = vals.indexOf(appearanceStore.arrivalReturnDelaySeconds).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_arrival_delay)
            .setSingleChoiceItems(labels, idx) { d, w ->
                appearanceStore.arrivalReturnDelaySeconds = vals[w]
                refreshSummaries()
                d.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun fontLabel(opt: UiFontScaleOption): String = when (opt) {
        UiFontScaleOption.STANDARD -> getString(R.string.font_standard)
        UiFontScaleOption.LARGE -> getString(R.string.font_large)
        UiFontScaleOption.EXTRA_LARGE -> getString(R.string.font_xlarge)
        UiFontScaleOption.SUPER_LARGE -> getString(R.string.font_superlarge)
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
            getString(R.string.font_xlarge),
            getString(R.string.font_superlarge)
        )
        val vals = listOf(
            UiFontScaleOption.STANDARD,
            UiFontScaleOption.LARGE,
            UiFontScaleOption.EXTRA_LARGE,
            UiFontScaleOption.SUPER_LARGE
        )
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
            appendLine("Notification Listener Connected: ${GoogleMapsNotificationCompanionService.isConnected}")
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
        val coordSnap = HeadunitSessionStateHolder.coordinator.snapshot()
        val msg = buildString {
            appendLine("App: com.yuanav.headunit v0.1.0-alpha.5 (versionCode=5)")
            appendLine("License: AGPL-3.0-only (zero proprietary Google SDKs or private keys)")
            appendLine("Wire Protocol: v2 (Identity Prefix: ${identityStore.getOrCreateIdentityId().take(12)}…)")
            appendLine("Coordinator State: ${coordSnap.state} (gen=${coordSnap.sessionGeneration}, provider=${coordSnap.activeProvider})")
            appendLine("Default Nav Mode: ${appearanceStore.defaultNavigationModeName} (AutoStart=${appearanceStore.autoStartOnBleReceive})")
            appendLine("BLE Lifecycle State: ${HeadunitLinkReceiverService.currentLifecycleState}")
            appendLine("BLE Audio Touched (HFP/A2DP/AVRCP): ${ble.audioProfilesTouched}")
            appendLine("Paired Phones: ${peerStore.loadAllPeers().size}")
            appendLine("Overlay Active: ${HeadunitSessionStateHolder.overlayActive} (Last Error: ${HeadunitSessionStateHolder.lastOverlayError ?: "None"})")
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
            .setTitle(getString(R.string.updater_title_fmt, "v0.1.0-alpha.5"))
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
                currentVersionName = "0.1.0-alpha.5",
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
