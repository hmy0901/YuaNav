/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.content.Context
import android.os.Build
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque

object NotificationDiagnosticsStore {
    const val MAX_CAPTURE_DURATION_MS = 5 * 60 * 1000L
    const val MAX_EVENTS = 64
    const val MAX_SERIALIZED_BYTES = 32 * 1024
    const val RETENTION_MS = 15 * 60 * 1000L

    private const val MAPS_PACKAGE = "com.google.android.apps.maps"
    private val lock = Any()
    private val events = ArrayDeque<StoredEvent>()
    private var captureStartedAtMs: Long? = null
    private var eventSequence = 0L
    private var mapsCallbackWithoutNavEvidence = 0
    private var listenerConnected = false
    private var permissionGranted = false

    private data class StoredEvent(val atElapsedMs: Long, val value: JSONObject)
    internal data class FieldMetadata(
        val state: String,
        val type: String,
        val lengthBucket: String,
        val hints: Set<String>
    )

    fun isEnabled(): Boolean = synchronized(lock) {
        val started = captureStartedAtMs ?: return@synchronized false
        if (SystemClock.elapsedRealtime() - started >= MAX_CAPTURE_DURATION_MS) {
            captureStartedAtMs = null
            false
        } else true
    }

    fun startCapture(nowElapsedMs: Long = SystemClock.elapsedRealtime()) {
        synchronized(lock) { captureStartedAtMs = nowElapsedMs }
    }

    fun stopCapture() {
        synchronized(lock) { captureStartedAtMs = null }
    }

    fun clearAndStop() {
        synchronized(lock) {
            captureStartedAtMs = null
            events.clear()
            eventSequence = 0L
            mapsCallbackWithoutNavEvidence = 0
        }
    }

    fun getEventCount(): Int = synchronized(lock) {
        pruneLocked(SystemClock.elapsedRealtime())
        events.size
    }

    fun getStatusSummary(): String = synchronized(lock) {
        pruneLocked(SystemClock.elapsedRealtime())
        val enabled = captureStartedAtMs?.let {
            SystemClock.elapsedRealtime() - it < MAX_CAPTURE_DURATION_MS
        } == true
        "capture=${if (enabled) "ON" else "OFF"}; events=${events.size}; listener=${if (listenerConnected) "CONNECTED" else "DISCONNECTED"}; access=${if (permissionGranted) "GRANTED" else "NOT_GRANTED"}"
    }

    fun recordDisplayState(etaVisible: Boolean, firstArrowVisible: Boolean, messageCode: String) {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (!captureEnabledLocked(now)) return
            appendLocked(now, JSONObject()
                .put("kind", "DISPLAY")
                .put("display", JSONObject()
                    .put("surface", "HEADUNIT")
                    .put("etaVisible", etaVisible)
                    .put("firstArrowVisible", firstArrowVisible)
                    .put("message", safeMessageCode(messageCode))))
        }
    }

    fun buildAnonymousExportJson(context: Context): String = synchronized(lock) {
        permissionGranted = GoogleMapsNotificationCompanionService.isNotificationAccessGranted(context)
        listenerConnected = GoogleMapsNotificationCompanionService.isConnected
        pruneLocked(SystemClock.elapsedRealtime())
        if (!permissionGranted) {
            captureStartedAtMs = null
            events.clear()
            eventSequence = 0L
            mapsCallbackWithoutNavEvidence = 0
        }
        var export = serializeExport(context)
        while (export.toByteArray(Charsets.UTF_8).size > MAX_SERIALIZED_BYTES && events.isNotEmpty()) {
            events.removeFirst()
            export = serializeExport(context)
        }
        export
    }

    internal fun recordListenerState(connected: Boolean, accessGranted: Boolean) {
        synchronized(lock) {
            listenerConnected = connected
            permissionGranted = accessGranted
        }
    }

    internal fun recordMapsCallbackWithoutNavEvidence() {
        synchronized(lock) {
            if (captureEnabledLocked(SystemClock.elapsedRealtime())) {
                mapsCallbackWithoutNavEvidence = (mapsCallbackWithoutNavEvidence + 1).coerceAtMost(999)
            }
        }
    }

    internal fun recordNotification(
        kind: String,
        fieldStatuses: Map<String, FieldMetadata>,
        ruleIds: List<String>,
        parsedHasFirst: Boolean,
        hasEtaTime: Boolean,
        hasExplicitInstruction: Boolean,
        thenDetected: Boolean,
        isOngoing: Boolean,
        category: String?,
        matchesActiveSession: Boolean,
        routeEpochCurrent: Boolean,
        fusionDecision: String
    ) {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (!captureEnabledLocked(now)) return
            val fields = JSONObject()
            fieldStatuses.forEach { (key, metadata) ->
                if (key in ALLOWED_FIELDS && metadata.state in ALLOWED_FIELD_STATES) {
                    fields.put(key, JSONObject()
                        .put("state", metadata.state)
                        .put("type", metadata.type.takeIf { it in ALLOWED_TYPES } ?: "unknown")
                        .put("lengthBucket", metadata.lengthBucket.takeIf { it in ALLOWED_LENGTH_BUCKETS } ?: "unknown")
                        .put("hints", JSONArray(metadata.hints.filter { it in ALLOWED_HINTS }.sorted())))
                }
            }
            val safeRules = ruleIds.filter { it in ALLOWED_RULES }.distinct().take(12)
            appendLocked(now, JSONObject()
                .put("kind", kind.takeIf { it in ALLOWED_KINDS } ?: "POSTED")
                .put("category", category?.uppercase()?.takeIf { it in ALLOWED_CATEGORIES } ?: JSONObject.NULL)
                .put("ongoing", isOngoing)
                .put("fields", fields)
                .put("parse", JSONObject()
                    .put("ruleIds", JSONArray(safeRules))
                    .put("firstPresent", parsedHasFirst)
                    .put("hasEtaTime", hasEtaTime)
                    .put("hasExplicitInstruction", hasExplicitInstruction)
                    .put("thenDetected", thenDetected))
                .put("session", JSONObject()
                    .put("matchesActiveSession", matchesActiveSession)
                    .put("routeEpochRelation", if (routeEpochCurrent) "CURRENT" else "OTHER"))
                .put("fusion", JSONObject()
                    .put("decision", fusionDecision.takeIf { it in ALLOWED_FUSION_DECISIONS } ?: "UNKNOWN")
                    .put("etaPresent", hasEtaTime)
                    .put("firstPresent", parsedHasFirst)))
        }
    }

    private fun captureEnabledLocked(now: Long): Boolean {
        val started = captureStartedAtMs ?: return false
        if (now - started >= MAX_CAPTURE_DURATION_MS) {
            captureStartedAtMs = null
            return false
        }
        return true
    }

    private fun appendLocked(now: Long, event: JSONObject) {
        pruneLocked(now)
        val numbered = JSONObject(event.toString()).put("event", ++eventSequence)
        events.addLast(StoredEvent(now, numbered))
        while (events.size > MAX_EVENTS || serializedEventsSizeLocked() + 512 > MAX_SERIALIZED_BYTES) {
            if (events.isEmpty()) break
            events.removeFirst()
        }
    }

    private fun serializedEventsSizeLocked(): Int =
        events.sumOf { it.value.toString().toByteArray(Charsets.UTF_8).size }

    private fun pruneLocked(now: Long) {
        while (events.isNotEmpty() && now - events.first().atElapsedMs >= RETENTION_MS) {
            events.removeFirst()
        }
    }

    private fun serializeExport(context: Context): String {
        val root = JSONObject()
            .put("schema", 1)
            .put("platform", platformInfo(context))
            .put("listener", JSONObject()
                .put("permissionGranted", permissionGranted)
                .put("connected", listenerConnected)
                .put("mapsCallbackWithoutNavEvidence", mapsCallbackWithoutNavEvidence))
        val array = JSONArray()
        events.forEach { array.put(it.value) }
        root.put("events", array)
        return root.toString()
    }

    private fun platformInfo(context: Context): JSONObject {
        val mapsVersion = try {
            val info = context.packageManager.getPackageInfo(MAPS_PACKAGE, 0)
            info.versionName?.filter { it.isLetterOrDigit() || it in ".-+_" }?.take(48) to
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong())
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            null to null
        }
        return JSONObject()
            .put("androidMajor", Build.VERSION.RELEASE?.substringBefore('.')?.toIntOrNull())
            .put("sdk", Build.VERSION.SDK_INT)
            .put("mapsVersionName", mapsVersion.first ?: JSONObject.NULL)
            .put("mapsVersionCode", mapsVersion.second ?: JSONObject.NULL)
    }

    private fun safeMessageCode(code: String): String = code.takeIf { it in ALLOWED_MESSAGES } ?: "OTHER"

    private val ALLOWED_FIELDS = setOf(
        "android.title", "android.title.big", "android.text", "android.bigText",
        "android.textLines", "android.subText", "android.infoText", "android.summaryText",
        "tickerText", "shortCriticalText"
    )
    private val ALLOWED_FIELD_STATES = setOf("missing", "blank", "wrongType", "present", "failed", "truncated")
    private val ALLOWED_TYPES = setOf("CharSequence", "CharSequence[]", "unknown")
    private val ALLOWED_LENGTH_BUCKETS = setOf("0", "1-16", "17-64", "65-200", "201+", "1-2", "3-4", "5-8", "unknown")
    private val ALLOWED_HINTS = setOf("ETA", "INSTRUCTION", "THEN", "DISTANCE", "DURATION", "ARRIVAL", "REROUTING")
    private val ALLOWED_RULES = setOf(
        "ETA_TIME", "KNOWN_DIRECTION", "TEXT_ONLY_INSTRUCTION", "THEN_STEP",
        "EXPLICIT_ARRIVAL", "REROUTING"
    )
    private val ALLOWED_KINDS = setOf("POSTED", "SCAN", "REMOVED", "DISPLAY")
    private val ALLOWED_CATEGORIES = setOf("NAVIGATION", "STATUS", "PROGRESS", "CALL", "SOCIAL", "OTHER")
    private val ALLOWED_FUSION_DECISIONS = setOf(
        "ACCEPTED", "ACCEPTED_PARTIAL", "REJECTED", "SCANNED", "REMOVED", "UNKNOWN"
    )
    private val ALLOWED_MESSAGES = setOf("TURN_UNAVAILABLE", "REROUTING", "WAITING", "CONFLICT", "NONE")
}
