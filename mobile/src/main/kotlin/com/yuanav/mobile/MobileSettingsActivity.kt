/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.mobile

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
import com.google.android.material.materialswitch.MaterialSwitch
import com.yuanav.transport.ble.AndroidKeystorePeerStore
import com.yuanav.transport.ble.BleCapabilityInspector
import com.yuanav.transport.ble.LocalDeviceIdentityStore
import com.yuanav.transport.ble.LocalDisplayNameStore
import com.yuanav.protocol.DisplayNameRules
import com.yuanav.ui.AppLanguageOption
import com.yuanav.ui.AppThemeOption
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

/**
 * Grouped Mobile Settings screen (P0-E / P1):
 * - General & Appearance: independent Language (System/zh-TW/zh-CN/en), Theme, Font Scale, Reset
 * - Connection & Transfer: Auto-send toggle, Diagnostics (PII/secret-free)
 * - Updates & About: Private GitHub Updater (Stable/Beta, Keystore PAT, integrity checks, manual fallback)
 */
class MobileSettingsActivity : AppCompatActivity() {

    private lateinit var appearanceStore: YuaNavAppearanceStore
    private lateinit var peerStore: AndroidKeystorePeerStore
    private lateinit var identityStore: LocalDeviceIdentityStore
    private lateinit var displayNameStore: LocalDisplayNameStore
    private lateinit var patStore: KeystorePatStore
    private val updater = GitHubPrivateUpdater()

    private lateinit var tvPrefLanguageValue: TextView
    private lateinit var tvPrefThemeValue: TextView
    private lateinit var tvPrefFontValue: TextView
    private lateinit var swAutoSendSetting: MaterialSwitch

    override fun onCreate(savedInstanceState: Bundle?) {
        appearanceStore = YuaNavAppearanceStore(this)
        appearanceStore.applyThemeAndLocale(applyLocaleNow = false)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mobile_settings)

        peerStore = AndroidKeystorePeerStore(this)
        identityStore = LocalDeviceIdentityStore(this, "YN-MOB")
        displayNameStore = MobileTransferStateHolder.localDisplayNameStore(this)
        patStore = KeystorePatStore(this)

        tvPrefLanguageValue = findViewById(R.id.tvPrefLanguageValue)
        tvPrefThemeValue = findViewById(R.id.tvPrefThemeValue)
        tvPrefFontValue = findViewById(R.id.tvPrefFontValue)
        swAutoSendSetting = findViewById(R.id.swAutoSendSetting)

        findViewById<MaterialButton>(R.id.btnSettingsBack).setOnClickListener { finish() }
        findViewById<View>(R.id.rowLanguage).setOnClickListener { showLanguagePicker() }
        findViewById<View>(R.id.rowTheme).setOnClickListener { showThemePicker() }
        findViewById<View>(R.id.rowFontSize).setOnClickListener { showFontPicker() }
        findViewById<MaterialButton>(R.id.btnResetAppearance).setOnClickListener {
            appearanceStore.resetToDefaults()
            Toast.makeText(this, R.string.msg_defaults_restored, Toast.LENGTH_SHORT).show()
            refreshPreferenceSummaries()
        }

        swAutoSendSetting.isChecked = peerStore.autoSendToDefaultEnabled
        swAutoSendSetting.setOnCheckedChangeListener { _, isChecked ->
            peerStore.autoSendToDefaultEnabled = isChecked
        }
        findViewById<MaterialButton>(R.id.btnDiagnostics).setOnClickListener { showDiagnosticsDialog() }
        findViewById<View>(R.id.rowCheckUpdate).setOnClickListener { showUpdaterDialog() }
        findViewById<View>(R.id.btnEditLocalDisplayName).setOnClickListener { showLocalDisplayNameDialog() }

        refreshPreferenceSummaries()
    }

    private fun refreshPreferenceSummaries() {
        tvPrefLanguageValue.text = when (appearanceStore.language) {
            AppLanguageOption.FOLLOW_SYSTEM -> getString(R.string.lang_system)
            AppLanguageOption.ZH_TW -> getString(R.string.lang_zh_tw)
            AppLanguageOption.ZH_CN -> getString(R.string.lang_zh_cn)
            AppLanguageOption.ENGLISH -> getString(R.string.lang_en)
        }
        tvPrefThemeValue.text = when (appearanceStore.theme) {
            AppThemeOption.FOLLOW_SYSTEM -> getString(R.string.theme_system)
            AppThemeOption.LIGHT -> getString(R.string.theme_light)
            AppThemeOption.DARK -> getString(R.string.theme_dark)
        }
        tvPrefFontValue.text = when (appearanceStore.uiFontScale) {
            UiFontScaleOption.STANDARD -> getString(R.string.font_standard)
            UiFontScaleOption.LARGE -> getString(R.string.font_large)
            UiFontScaleOption.EXTRA_LARGE, UiFontScaleOption.SUPER_LARGE -> getString(R.string.font_xlarge)
        }
        findViewById<TextView>(R.id.tvLocalDisplayNameValue).text = displayNameStore.profile().displayName
    }

    private fun showLocalDisplayNameDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.hint_local_display_name)
            setText(displayNameStore.profile().displayName)
            setSelection(text.length)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.pref_local_display_name)
            .setView(input)
            .setPositiveButton(android.R.string.ok, null)
            .setNeutralButton(R.string.action_reset_local_display_name) { _, _ ->
                try {
                    displayNameStore.rename("")
                    MobileTransferStateHolder.notifyLocalDisplayNameChanged(this)
                    refreshPreferenceSummaries()
                } catch (_: Exception) {
                    Toast.makeText(this, R.string.error_invalid_local_display_name, Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                try {
                    DisplayNameRules.normalizeAndValidate(input.text.toString())
                    displayNameStore.rename(input.text.toString())
                    MobileTransferStateHolder.notifyLocalDisplayNameChanged(this)
                    refreshPreferenceSummaries()
                    dialog.dismiss()
                } catch (_: Exception) {
                    input.error = getString(R.string.error_invalid_local_display_name)
                }
            }
        }
        dialog.show()
    }

    private fun showLanguagePicker() {
        val options = arrayOf(
            getString(R.string.lang_system),
            getString(R.string.lang_zh_tw),
            getString(R.string.lang_zh_cn),
            getString(R.string.lang_en)
        )
        val values = listOf(
            AppLanguageOption.FOLLOW_SYSTEM,
            AppLanguageOption.ZH_TW,
            AppLanguageOption.ZH_CN,
            AppLanguageOption.ENGLISH
        )
        val checked = values.indexOf(appearanceStore.language).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_language)
            .setSingleChoiceItems(options, checked) { dialog, which ->
                appearanceStore.setAndApplyLanguage(values[which])
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showThemePicker() {
        val options = arrayOf(
            getString(R.string.theme_system),
            getString(R.string.theme_light),
            getString(R.string.theme_dark)
        )
        val values = listOf(AppThemeOption.FOLLOW_SYSTEM, AppThemeOption.LIGHT, AppThemeOption.DARK)
        val checked = values.indexOf(appearanceStore.theme).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_theme)
            .setSingleChoiceItems(options, checked) { dialog, which ->
                appearanceStore.setAndApplyTheme(values[which])
                refreshPreferenceSummaries()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showFontPicker() {
        val options = arrayOf(
            getString(R.string.font_standard),
            getString(R.string.font_large),
            getString(R.string.font_xlarge)
        )
        val values = listOf(UiFontScaleOption.STANDARD, UiFontScaleOption.LARGE, UiFontScaleOption.EXTRA_LARGE)
        val checked = values.indexOf(appearanceStore.uiFontScale).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_font_size)
            .setSingleChoiceItems(options, checked) { dialog, which ->
                appearanceStore.uiFontScale = values[which]
                refreshPreferenceSummaries()
                dialog.dismiss()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showDiagnosticsDialog() {
        val bleReport = BleCapabilityInspector.inspect(this)
        val idPrefix = identityStore.getOrCreateIdentityId().take(12)
        val peerCount = peerStore.loadAllPeers().size
        val summary = buildString {
            appendLine("App: com.yuanav.mobile v0.1.0-alpha.8 (versionCode=8)")
            appendLine("Wire Protocol: v2 (Permanent Identity + Silent Forward-Secret Auth)")
            appendLine("Local Identity Prefix: $idPrefix…")
            appendLine("Bluetooth Radio: ${MobileTransferStateHolder.lastRadioState.name}")
            appendLine("BLE Audio Profiles Touched (HFP/A2DP/AVRCP): ${bleReport.audioProfilesTouched}")
            appendLine("Paired Headunits: $peerCount")
            appendLine("Pending Queue Active: ${MobileTransferStateHolder.pendingQueue.activeItems().size}")
            appendLine("Updater Mode: Public Anonymous (Legacy PAT stored: ${patStore.hasToken()})")
            appendLine("Note: No URLs, coordinates, session keys, or PATs are ever logged here.")
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.pref_diagnostics)
            .setMessage(summary)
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
            getString(R.string.updater_set_pat_fmt, patStatus),
            getString(R.string.updater_open_manual)
        )
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.updater_title_fmt, "v0.1.0-alpha.8"))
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
                    3 -> promptForGitHubPat()
                    4 -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GitHubPrivateUpdater.MANUAL_RELEASES_URL)))
                }
            }
            .setNegativeButton(android.R.string.ok, null)
            .show()
    }

    private fun promptForGitHubPat() {
        val input = EditText(this).apply {
            hint = getString(R.string.updater_pat_hint)
        }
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
                bearerToken = patStore.loadActiveTokenOrNull(),
                currentVersionName = "0.1.0-alpha.8",
                channel = patStore.channel,
                target = AppVariantTarget.MOBILE
            )
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> promptInstallUpdate(result.update)
                is UpdateCheckResult.UpToDate ->
                    Toast.makeText(this@MobileSettingsActivity, getString(R.string.msg_up_to_date_fmt, result.currentVersion), Toast.LENGTH_LONG).show()
                is UpdateCheckResult.Offline ->
                    Toast.makeText(this@MobileSettingsActivity, result.reason, Toast.LENGTH_LONG).show()
                is UpdateCheckResult.AuthRequired -> {
                    AlertDialog.Builder(this@MobileSettingsActivity)
                        .setTitle(R.string.updater_auth_title)
                        .setMessage(result.reason)
                        .setPositiveButton(R.string.updater_clear_pat) { _, _ ->
                            patStore.clearToken()
                            Toast.makeText(this@MobileSettingsActivity, R.string.msg_pat_cleared, Toast.LENGTH_SHORT).show()
                        }
                        .setNeutralButton(R.string.btn_manual_download) { _, _ ->
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(result.manualReleaseUrl)))
                        }
                        .setNegativeButton(android.R.string.cancel, null)
                        .show()
                }
                is UpdateCheckResult.RateLimited ->
                    Toast.makeText(this@MobileSettingsActivity, result.reason, Toast.LENGTH_LONG).show()
                is UpdateCheckResult.Error ->
                    Toast.makeText(this@MobileSettingsActivity, result.reason, Toast.LENGTH_LONG).show()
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
                    context = this@MobileSettingsActivity,
                    bearerToken = patStore.loadActiveTokenOrNull(),
                    update = update,
                    target = AppVariantTarget.MOBILE,
                    onProgress = { _, _ -> }
                )
            ) {
                is UpdateDownloadResult.ReadyToInstall -> {
                    val intent = GitHubPrivateUpdater.buildOfficialInstallIntent(
                        this@MobileSettingsActivity,
                        "$packageName.fileprovider",
                        File(res.apkPath)
                    )
                    startActivity(intent)
                }
                is UpdateDownloadResult.Cancelled ->
                    Toast.makeText(this@MobileSettingsActivity, res.reason, Toast.LENGTH_SHORT).show()
                is UpdateDownloadResult.Failed -> {
                    AlertDialog.Builder(this@MobileSettingsActivity)
                        .setTitle(R.string.updater_blocked_title)
                        .setMessage(res.reason)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
        }
    }
}
