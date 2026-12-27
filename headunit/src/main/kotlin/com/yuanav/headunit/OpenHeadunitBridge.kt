/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.yuanav.backend.GoogleMapsIntentHandoffProvider
import com.yuanav.backend.HeadunitEnvironmentPolicy
import com.yuanav.backend.OpenHeadunitNavContract
import com.yuanav.backend.OpenHeadunitSettingsContract
import com.yuanav.linkresolver.ResolvedDestination

/**
 * Route C/D External Interop Bridge for Local On-Device Android Auto Self-Mode via Open Headunit.
 *
 * v0.1.0-alpha.5 upgrades (ADR-012):
 * - Supports `no_ui=true` + `FLAG_ACTIVITY_LAUNCH_ADJACENT` on Open Headunit's exported, resizeable
 *   `AapProjectionActivity` so YuaNav's native large-font panel stays visible side-by-side on
 *   multi-window tablets/headunits instead of Open Headunit taking over full screen.
 * - Integrates Open Headunit's official public `AutomationReceiver` ordered-broadcast APIs
 *   (`ACTION_QUERY_STATE`, `ACTION_GET_SETTINGS`, `ACTION_SET_SETTINGS`, `ACTION_SET_NIGHT_MODE`,
 *   `ACTION_RESTART_AUDIO`) using strictly allowlisted safe keys (ZERO private storage access,
 *   ZERO credential keys, ZERO Google private keys or proprietary APKs).
 */
object OpenHeadunitBridge {
    private const val TAG = "YuaNavAaBridge"
    const val OPEN_HEADUNIT_GITHUB_URL = "https://github.com/andreknieriem/open-headunit/releases"
    const val ANDROID_AUTO_PLAY_URL = "https://play.google.com/store/apps/details?id=com.google.android.projection.gearhead"
    const val GOOGLE_MAPS_PLAY_URL = "https://play.google.com/store/apps/details?id=com.google.android.apps.maps"
    const val PROJECTION_ACTIVITY_CLASS = "com.andrerinas.openheadunit.aap.AapProjectionActivity"

    enum class LaunchOutcome {
        TRIGGERED_AUTOMATION_BROADCAST,
        TRIGGERED_SPLIT_ADJACENT,
        TRIGGERED_DEEP_LINK,
        NOT_INSTALLED,
        FAILED
    }

    private fun automationIntent(action: String): Intent = Intent(action).apply {
        component = ComponentName(
            OpenHeadunitNavContract.PACKAGE_NAME,
            OpenHeadunitNavContract.AUTOMATION_RECEIVER_CLASS
        )
    }

    fun startLocalSelfMode(
        context: Context,
        aaLaunchPath: HeadunitEnvironmentPolicy.AaSelfModeLaunchPath,
        noUi: Boolean = false
    ): LaunchOutcome {
        val useLoopback5277 = aaLaunchPath == HeadunitEnvironmentPolicy.AaSelfModeLaunchPath.HEADUNIT_SERVER_LOOPBACK_5277
        val broadcast = automationIntent(
            if (useLoopback5277) OpenHeadunitNavContract.ACTION_CONNECT
            else OpenHeadunitNavContract.ACTION_START_SELF_MODE
        ).apply {
            if (useLoopback5277) {
                // Strictly loopback 127.0.0.1 — NEVER LAN
                putExtra(OpenHeadunitNavContract.EXTRA_IP, OpenHeadunitNavContract.LOOPBACK_IP)
            }
            if (noUi) {
                putExtra(OpenHeadunitNavContract.EXTRA_NO_UI, true)
            }
        }
        return try {
            context.sendBroadcast(broadcast)
            Log.i(TAG, "Sent Open Headunit loopback Self-Mode command (path=$aaLaunchPath, noUi=$noUi)")
            LaunchOutcome.TRIGGERED_AUTOMATION_BROADCAST
        } catch (e: Exception) {
            Log.w(TAG, "Automation broadcast failed, trying deep link: ${e.message}")
            val uri = Uri.parse(
                if (useLoopback5277) OpenHeadunitNavContract.DEEP_LINK_LOOPBACK_CONNECT
                else OpenHeadunitNavContract.DEEP_LINK_SELF_MODE
            )
            val deepLink = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage(OpenHeadunitNavContract.PACKAGE_NAME)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(deepLink)
                LaunchOutcome.TRIGGERED_DEEP_LINK
            } catch (_: Exception) {
                LaunchOutcome.FAILED
            }
        }
    }

    /**
     * Launches Open Headunit's exported, resizeable `AapProjectionActivity` in adjacent split-screen
     * so YuaNav's native large-font panel remains simultaneously visible on multi-window devices.
     */
    fun launchProjectionAdjacentSplit(context: Context): Boolean {
        val intent = Intent().apply {
            component = ComponentName(OpenHeadunitNavContract.PACKAGE_NAME, PROJECTION_ACTIVITY_CLASS)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Adjacent AapProjectionActivity launch failed: ${e.message}")
            false
        }
    }

    fun raiseProjection(context: Context): Boolean {
        return try {
            context.sendBroadcast(automationIntent(OpenHeadunitNavContract.ACTION_RAISE_PROJECTION))
            true
        } catch (_: Exception) {
            false
        }
    }

    fun querySessionState(context: Context) {
        try {
            context.sendBroadcast(automationIntent(OpenHeadunitNavContract.ACTION_QUERY_STATE))
        } catch (_: Exception) {
        }
    }

    fun stopSelfMode(context: Context) {
        try {
            context.sendBroadcast(automationIntent(OpenHeadunitNavContract.ACTION_DISCONNECT))
        } catch (_: Exception) {
        }
    }

    fun setNightModeLive(context: Context, mode: OpenHeadunitSettingsContract.AaNightMode): Boolean {
        return try {
            context.sendBroadcast(
                automationIntent(OpenHeadunitSettingsContract.ACTION_SET_NIGHT_MODE).apply {
                    putExtra(OpenHeadunitSettingsContract.EXTRA_STATE, mode.liveStateString)
                }
            )
            true
        } catch (_: Exception) {
            false
        }
    }

    fun restartAudioPipeline(context: Context): Boolean {
        return try {
            context.sendBroadcast(automationIntent(OpenHeadunitSettingsContract.ACTION_RESTART_AUDIO))
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Queries live Open Headunit build/connection state via official ordered broadcast.
     */
    fun queryLiveState(
        context: Context,
        onResult: (OpenHeadunitSettingsContract.QueryStateReply) -> Unit
    ) {
        val handler = Handler(Looper.getMainLooper())
        try {
            context.sendOrderedBroadcast(
                automationIntent(OpenHeadunitNavContract.ACTION_QUERY_STATE),
                null,
                object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        val reply = OpenHeadunitSettingsContract.parseQueryStateReply(resultData)
                        handler.post { onResult(reply) }
                    }
                },
                handler,
                Activity.RESULT_OK,
                null,
                null
            )
        } catch (e: Exception) {
            handler.post {
                onResult(
                    OpenHeadunitSettingsContract.QueryStateReply(
                        false, null, null, null, null, false, null, e.message ?: "Send failed"
                    )
                )
            }
        }
    }

    /**
     * Reads Open Headunit's current allowlisted settings via official `ACTION_GET_SETTINGS` ordered broadcast.
     * Requires user opt-in "Allow external configuration" in Open Headunit Settings; cleanly reports
     * `externalConfigEnabled=false` if disabled.
     */
    fun readSettings(
        context: Context,
        onResult: (OpenHeadunitSettingsContract.GetSettingsReply) -> Unit
    ) {
        val handler = Handler(Looper.getMainLooper())
        try {
            context.sendOrderedBroadcast(
                automationIntent(OpenHeadunitSettingsContract.ACTION_GET_SETTINGS),
                null,
                object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, intent: Intent?) {
                        val reply = OpenHeadunitSettingsContract.parseGetSettingsReply(resultData)
                        handler.post { onResult(reply) }
                    }
                },
                handler,
                Activity.RESULT_OK,
                null,
                null
            )
        } catch (e: Exception) {
            handler.post {
                onResult(
                    OpenHeadunitSettingsContract.GetSettingsReply(
                        false, false, null, e.message ?: "Read settings failed"
                    )
                )
            }
        }
    }

    /**
     * Applies strictly allowlisted safe driving settings via Open Headunit's official `ACTION_SET_SETTINGS`.
     */
    fun applySettings(
        context: Context,
        config: OpenHeadunitSettingsContract.OpenHeadunitConfig,
        onResult: (OpenHeadunitSettingsContract.SetSettingsReply) -> Unit
    ) {
        val handler = Handler(Looper.getMainLooper())
        val json = OpenHeadunitSettingsContract.buildSetSettingsJson(config)
        if (!OpenHeadunitSettingsContract.isPayloadStrictlyAllowlisted(json)) {
            handler.post {
                onResult(
                    OpenHeadunitSettingsContract.SetSettingsReply(
                        false, false, 0, 0, false, "Blocked non-allowlisted setting key"
                    )
                )
            }
            return
        }
        try {
            val intent = automationIntent(OpenHeadunitSettingsContract.ACTION_SET_SETTINGS).apply {
                putExtra(OpenHeadunitSettingsContract.EXTRA_JSON, json)
            }
            context.sendOrderedBroadcast(
                intent,
                null,
                object : BroadcastReceiver() {
                    override fun onReceive(ctx: Context?, i: Intent?) {
                        val reply = OpenHeadunitSettingsContract.parseSetSettingsReply(resultData)
                        handler.post { onResult(reply) }
                    }
                },
                handler,
                Activity.RESULT_OK,
                null,
                null
            )
        } catch (e: Exception) {
            handler.post {
                onResult(
                    OpenHeadunitSettingsContract.SetSettingsReply(
                        false, false, 0, 0, false, e.message ?: "Apply settings failed"
                    )
                )
            }
        }
    }

    /**
     * Triggers local headunit Google Maps GPS navigation for [destination] (survives phone offline/off)
     * and starts Open Headunit Self-Mode. When [preferAdjacentSplit] is true, passes `no_ui=true` and
     * launches `AapProjectionActivity` in adjacent split-screen so YuaNav stays visible simultaneously.
     */
    fun launchLocalDestinationInAaSelfMode(
        context: Context,
        destination: ResolvedDestination?,
        aaLaunchPath: HeadunitEnvironmentPolicy.AaSelfModeLaunchPath,
        preferAdjacentSplit: Boolean = true
    ): LaunchOutcome {
        if (destination != null) {
            val navUri = Uri.parse(GoogleMapsIntentHandoffProvider.buildNavigationUri(destination))
            val mapsIntent = Intent(Intent.ACTION_VIEW, navUri).apply {
                setPackage(GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(mapsIntent)
            } catch (e: Exception) {
                Log.w(TAG, "Local Google Maps launch failed before Self-Mode: ${e.message}")
            }
        }
        val outcome = startLocalSelfMode(context, aaLaunchPath, noUi = preferAdjacentSplit)
        if (preferAdjacentSplit && outcome == LaunchOutcome.TRIGGERED_AUTOMATION_BROADCAST) {
            if (launchProjectionAdjacentSplit(context)) {
                return LaunchOutcome.TRIGGERED_SPLIT_ADJACENT
            }
        }
        return outcome
    }

    fun openOpenHeadunitSettings(context: Context): Boolean {
        val direct = Intent().apply {
            component = ComponentName(
                OpenHeadunitNavContract.PACKAGE_NAME,
                "com.andrerinas.openheadunit.main.SettingsActivity"
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(direct)
            true
        } catch (_: Exception) {
            val launcher = context.packageManager.getLaunchIntentForPackage(OpenHeadunitNavContract.PACKAGE_NAME)
                ?.apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            try {
                if (launcher != null) {
                    context.startActivity(launcher)
                    true
                } else false
            } catch (_: Exception) {
                false
            }
        }
    }

    fun openAndroidAutoSettings(context: Context): Boolean {
        val direct = Intent().apply {
            setClassName(
                HeadunitEnvironmentPolicy.PKG_ANDROID_AUTO,
                "com.google.android.projection.gearhead.companion.settings.DefaultSettingsActivity"
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(direct)
            true
        } catch (_: Exception) {
            val fallback = Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${HeadunitEnvironmentPolicy.PKG_ANDROID_AUTO}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(fallback)
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    fun registerTelemetryReceiver(
        context: Context,
        onTelemetry: (OpenHeadunitNavContract.StructuredAaTelemetry?) -> Unit,
        onSessionState: (OpenHeadunitNavContract.SessionStatePayload) -> Unit
    ): BroadcastReceiver {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent == null) return
                when (intent.action) {
                    OpenHeadunitNavContract.ACTION_NAVIGATION_UPDATE -> {
                        val parsed = OpenHeadunitNavContract.parsePayload(
                            distanceMetersRaw = intent.getIntExtra(OpenHeadunitNavContract.EXTRA_DISTANCE_METERS, -1),
                            timeSecondsRaw = intent.getIntExtra(OpenHeadunitNavContract.EXTRA_TIME_SECONDS, -1),
                            roadRaw = intent.getStringExtra(OpenHeadunitNavContract.EXTRA_ROAD),
                            currentRoadRaw = intent.getStringExtra(OpenHeadunitNavContract.EXTRA_CURRENT_ROAD),
                            destinationRaw = intent.getStringExtra(OpenHeadunitNavContract.EXTRA_DESTINATION),
                            nextEventTypeRaw = intent.getIntExtra(OpenHeadunitNavContract.EXTRA_NEXT_EVENT_TYPE, 0),
                            actionTextRaw = intent.getStringExtra(OpenHeadunitNavContract.EXTRA_ACTION_TEXT),
                            turnSideRaw = intent.getIntExtra(OpenHeadunitNavContract.EXTRA_TURN_SIDE, OpenHeadunitNavContract.TURN_SIDE_UNSPECIFIED),
                            turnNumberRaw = intent.getIntExtra(OpenHeadunitNavContract.EXTRA_TURN_NUMBER, -1),
                            turnAngleRaw = intent.getIntExtra(OpenHeadunitNavContract.EXTRA_TURN_ANGLE, -1),
                            totalDistanceMetersRaw = intent.getIntExtra(OpenHeadunitNavContract.EXTRA_TOTAL_DISTANCE_METERS, -1),
                            totalTimeSecondsRaw = intent.getLongExtra(OpenHeadunitNavContract.EXTRA_TOTAL_TIME_SECONDS, -1L),
                            estimatedArrivalRaw = intent.getStringExtra(OpenHeadunitNavContract.EXTRA_ESTIMATED_ARRIVAL),
                            receivedAtEpochMs = System.currentTimeMillis()
                        )
                        onTelemetry(parsed)
                    }
                    OpenHeadunitNavContract.ACTION_SESSION_STATE -> {
                        val payload = OpenHeadunitNavContract.parseSessionState(
                            stateRaw = intent.getStringExtra(OpenHeadunitNavContract.EXTRA_SESSION_STATE),
                            transportRaw = intent.getStringExtra(OpenHeadunitNavContract.EXTRA_SESSION_TRANSPORT),
                            reasonRaw = intent.getStringExtra(OpenHeadunitNavContract.EXTRA_SESSION_REASON),
                            uptimeMsRaw = intent.getLongExtra(OpenHeadunitNavContract.EXTRA_SESSION_UPTIME_MS, 0L)
                        )
                        onSessionState(payload)
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(OpenHeadunitNavContract.ACTION_NAVIGATION_UPDATE)
            addAction(OpenHeadunitNavContract.ACTION_SESSION_STATE)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
        return receiver
    }
}
