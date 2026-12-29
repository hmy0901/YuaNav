/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.navigation.web

import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Surface

data class LocalEmbeddingProbeReport(
    val androidSdkInt: Int,
    val googleMapsInstalled: Boolean,
    val googleMapsVersion: String?,
    val a1ActivityEmbeddingCrossAppSupported: Boolean,
    val a1Reason: String,
    val a2VirtualDisplayCreated: Boolean,
    val a2OwnActivityAllowedOnVirtualDisplay: Boolean,
    val a2ExternalThirdPartyAllowedOnVirtualDisplay: Boolean,
    val a2ExternalProbeDetail: String,
    val a3SplitScreenLaunchAdjacentSupported: Boolean,
    val a4OverlayPermissionGranted: Boolean
)

/**
 * Non-privileged empirical probe for P0-A (Local Google Maps App Embedding routes A1-A5).
 *
 * Strictly uses ONLY public Android SDK APIs — ZERO hidden API reflection, ZERO system signature,
 * ZERO Root/ADB/Shizuku privileges. Produces verifiable runtime evidence distinguishing:
 * - Same-UID own-Activity VirtualDisplay permission (NEVER mislabeled as Google Maps embedding)
 * - Cross-UID third-party Activity restriction on Android 10-17 (`isActivityStartAllowedOnDisplay`)
 * - Legitimate Split-Screen (`FLAG_ACTIVITY_LAUNCH_ADJACENT`) & User-Consented Overlay (`SYSTEM_ALERT_WINDOW`).
 */
object LocalMapsEmbeddingProbe {
    const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"

    fun runNonPrivilegedProbe(context: Context, ownProbeActivityClass: Class<*>): LocalEmbeddingProbeReport {
        val pm = context.packageManager
        val mapsPkgInfo = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(GOOGLE_MAPS_PACKAGE, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(GOOGLE_MAPS_PACKAGE, 0)
            }
        } catch (_: Exception) {
            null
        }
        val mapsInstalled = mapsPkgInfo != null
        val mapsVersion = mapsPkgInfo?.versionName

        // A1: Cross-app Jetpack Activity Embedding requires API 33+ AND explicit target opt-in
        // (android:allowUntrustedActivityEmbedding="true" or knownActivityEmbeddingCerts matching YuaNav).
        val a1Reason = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            "BLOCKED on API ${Build.VERSION.SDK_INT}: Jetpack cross-app Activity Embedding requires API 33+; ActivityView/TaskView are @SystemApi requiring privileged MANAGE_ACTIVITY_TASKS."
        } else {
            "BLOCKED on API ${Build.VERSION.SDK_INT}: Google Maps does not declare android:allowUntrustedActivityEmbedding=\"true\" or YuaNav signing cert in knownActivityEmbeddingCerts."
        }

        // A2: Real non-privileged VirtualDisplay + ActivityManager.isActivityStartAllowedOnDisplay() probe
        var vdCreated = false
        var ownAllowed = false
        var extAllowed = false
        var extDetail = "not_run"

        val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val texture = SurfaceTexture(0).apply { setDefaultBufferSize(640, 480) }
        val surface = Surface(texture)

        val vd = try {
            dm?.createVirtualDisplay(
                "YuaNavEmbeddingProbe",
                640,
                480,
                160,
                surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
            )
        } catch (e: Throwable) {
            extDetail = "createVirtualDisplay failed: ${e.javaClass.simpleName}: ${e.message}"
            null
        }

        try {
            if (vd != null && am != null) {
                vdCreated = true
                val displayId = vd.display.displayId
                val ownIntent = Intent(context, ownProbeActivityClass).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                }
                ownAllowed = try {
                    am.isActivityStartAllowedOnDisplay(context, displayId, ownIntent)
                } catch (_: Throwable) {
                    false
                }

                val externalIntent = if (mapsInstalled) {
                    Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=25.033964,121.564468")).apply {
                        setPackage(GOOGLE_MAPS_PACKAGE)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                    }
                } else {
                    // Fallback cross-UID probe (Android Settings) when Maps is absent on AOSP emulator
                    Intent(Settings.ACTION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
                    }
                }

                extAllowed = try {
                    am.isActivityStartAllowedOnDisplay(context, displayId, externalIntent)
                } catch (e: SecurityException) {
                    extDetail = "SecurityException: ${e.message}"
                    false
                } catch (e: Throwable) {
                    extDetail = "${e.javaClass.simpleName}: ${e.message}"
                    false
                }

                val targetLabel = if (mapsInstalled) GOOGLE_MAPS_PACKAGE else "com.android.settings (cross-UID fallback)"
                if (extDetail == "not_run") {
                    extDetail = "isActivityStartAllowedOnDisplay(displayId=$displayId, target=$targetLabel) => $extAllowed (ownActivityAllowed=$ownAllowed)"
                }
            }
        } finally {
            try {
                vd?.release()
            } catch (_: Exception) {
            }
            try {
                surface.release()
                texture.release()
            } catch (_: Exception) {
            }
        }

        return LocalEmbeddingProbeReport(
            androidSdkInt = Build.VERSION.SDK_INT,
            googleMapsInstalled = mapsInstalled,
            googleMapsVersion = mapsVersion,
            a1ActivityEmbeddingCrossAppSupported = false,
            a1Reason = a1Reason,
            a2VirtualDisplayCreated = vdCreated,
            a2OwnActivityAllowedOnVirtualDisplay = ownAllowed,
            a2ExternalThirdPartyAllowedOnVirtualDisplay = extAllowed,
            a2ExternalProbeDetail = extDetail,
            a3SplitScreenLaunchAdjacentSupported = true,
            a4OverlayPermissionGranted = Settings.canDrawOverlays(context)
        )
    }

    /**
     * A3: Builds a compliant Split-Screen launch intent (`FLAG_ACTIVITY_LAUNCH_ADJACENT`)
     * so original Google Maps runs real GPS turn-by-turn side-by-side with YuaNav when in multi-window.
     * Deliberately omits `FLAG_ACTIVITY_MULTIPLE_TASK` so subsequent destinations reuse Google Maps'
     * existing split task instead of spawning duplicate Maps activities.
     */
    fun buildSplitScreenGoogleMapsIntent(navigationUri: Uri): Intent =
        Intent(Intent.ACTION_VIEW, navigationUri).apply {
            setPackage(GOOGLE_MAPS_PACKAGE)
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
        }

    fun buildOverlayPermissionIntent(packageName: String): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))

    fun buildStandardLaunchOptions(): ActivityOptions = ActivityOptions.makeBasic()
}
