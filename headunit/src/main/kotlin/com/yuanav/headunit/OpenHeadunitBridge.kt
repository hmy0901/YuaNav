/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import com.yuanav.backend.GoogleMapsIntentHandoffProvider
import com.yuanav.backend.HeadunitEnvironmentPolicy
import com.yuanav.backend.OpenHeadunitNavContract
import com.yuanav.linkresolver.ResolvedDestination

/**
 * Route D External Interop Bridge for Local On-Device Android Auto Self-Mode via Open Headunit.
 *
 * Architectural Honesty & Security:
 * - Strictly invokes ONLY Open Headunit's documented public automation receiver & loopback (127.0.0.1)
 *   commands — NEVER exposes Headunit Server to LAN, NEVER embeds Google private keys or proprietary APKs.
 * - Requires user-installed GMS + Google Maps + Android Auto + Open Headunit on the headunit/tablet.
 * - Explicitly distinguishes this Route D Local AA Self-Mode fallback from non-existent standalone AA UI.
 */
object OpenHeadunitBridge {
    private const val TAG = "YuaNavAaBridge"
    const val OPEN_HEADUNIT_GITHUB_URL = "https://github.com/andreknieriem/open-headunit/releases"
    const val ANDROID_AUTO_PLAY_URL = "https://play.google.com/store/apps/details?id=com.google.android.projection.gearhead"
    const val GOOGLE_MAPS_PLAY_URL = "https://play.google.com/store/apps/details?id=com.google.android.apps.maps"

    enum class LaunchOutcome {
        TRIGGERED_AUTOMATION_BROADCAST,
        TRIGGERED_DEEP_LINK,
        NOT_INSTALLED,
        FAILED
    }

    fun startLocalSelfMode(
        context: Context,
        aaLaunchPath: HeadunitEnvironmentPolicy.AaSelfModeLaunchPath
    ): LaunchOutcome {
        val useLoopback5277 = aaLaunchPath == HeadunitEnvironmentPolicy.AaSelfModeLaunchPath.HEADUNIT_SERVER_LOOPBACK_5277
        val broadcast = Intent(
            if (useLoopback5277) OpenHeadunitNavContract.ACTION_CONNECT
            else OpenHeadunitNavContract.ACTION_START_SELF_MODE
        ).apply {
            component = ComponentName(
                OpenHeadunitNavContract.PACKAGE_NAME,
                OpenHeadunitNavContract.AUTOMATION_RECEIVER_CLASS
            )
            if (useLoopback5277) {
                // Strictly loopback 127.0.0.1 — NEVER LAN
                putExtra(OpenHeadunitNavContract.EXTRA_IP, OpenHeadunitNavContract.LOOPBACK_IP)
            }
        }
        return try {
            context.sendBroadcast(broadcast)
            Log.i(TAG, "Sent Open Headunit loopback Self-Mode command (path=$aaLaunchPath)")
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

    fun raiseProjection(context: Context): Boolean {
        val broadcast = Intent(OpenHeadunitNavContract.ACTION_RAISE_PROJECTION).apply {
            component = ComponentName(
                OpenHeadunitNavContract.PACKAGE_NAME,
                OpenHeadunitNavContract.AUTOMATION_RECEIVER_CLASS
            )
        }
        return try {
            context.sendBroadcast(broadcast)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun querySessionState(context: Context) {
        val broadcast = Intent(OpenHeadunitNavContract.ACTION_QUERY_STATE).apply {
            component = ComponentName(
                OpenHeadunitNavContract.PACKAGE_NAME,
                OpenHeadunitNavContract.AUTOMATION_RECEIVER_CLASS
            )
        }
        try {
            context.sendBroadcast(broadcast)
        } catch (_: Exception) {
        }
    }

    fun stopSelfMode(context: Context) {
        val broadcast = Intent(OpenHeadunitNavContract.ACTION_DISCONNECT).apply {
            component = ComponentName(
                OpenHeadunitNavContract.PACKAGE_NAME,
                OpenHeadunitNavContract.AUTOMATION_RECEIVER_CLASS
            )
        }
        try {
            context.sendBroadcast(broadcast)
        } catch (_: Exception) {
        }
    }

    /**
     * Triggers local headunit Google Maps GPS navigation for [destination] (survives phone offline/off)
     * and then requests Open Headunit Self-Mode projection so Maps appears in AA Car UI.
     */
    fun launchLocalDestinationInAaSelfMode(
        context: Context,
        destination: ResolvedDestination?,
        aaLaunchPath: HeadunitEnvironmentPolicy.AaSelfModeLaunchPath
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
        return startLocalSelfMode(context, aaLaunchPath)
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
        onSessionState: (String) -> Unit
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
                        onTelemetry(if (parsed.isStopSignal) null else parsed)
                    }
                    OpenHeadunitNavContract.ACTION_SESSION_STATE -> {
                        val state = intent.getStringExtra(OpenHeadunitNavContract.EXTRA_SESSION_STATE)
                            ?.trim()
                            ?.takeIf { it.isNotEmpty() } ?: "UNKNOWN"
                        onSessionState(state)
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
