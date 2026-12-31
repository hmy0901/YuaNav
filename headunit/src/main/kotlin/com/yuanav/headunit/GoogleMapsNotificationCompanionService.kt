/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.headunit

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.os.Build
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.os.UserHandle
import com.yuanav.backend.GoogleMapsIntentHandoffProvider
import com.yuanav.backend.GoogleMapsNotificationParser
import com.yuanav.navigation.GuidanceObservation
import com.yuanav.navigation.GuidanceSourceKind
import java.security.MessageDigest
import java.util.LinkedHashMap

class GoogleMapsNotificationCompanionService : NotificationListenerService() {

    data class TrackedNotificationMeta(
        val key: String,
        val userHash: Int,
        val postTime: Long,
        val sessionId: String,
        val coordinatorGeneration: Long,
        val telemetryEpoch: Long
    )

    private data class AcceptedNavigation(
        val sessionId: String,
        val telemetryEpoch: Long,
        val routeEpoch: Long,
        val observedAtMs: Long
    )
    private data class NotificationIdentity(val key: String, val user: UserHandle?)
    private data class NotificationVersion(
        val identity: NotificationIdentity,
        val postTime: Long,
        val normalizedContentHash: String
    )

    companion object {
        private const val VERSION_INDEX_LIMIT = 64
        private const val VERSION_INDEX_TTL_MS = 10 * 60 * 1000L
        private const val MAX_EXTRA_LINES = 8
        private const val MAX_FIELD_CHARS = 200

        private val listenerLock = Any()
        private var listenerOwner: Any? = null
        private val versionIndex = LinkedHashMap<NotificationVersion, Long>(VERSION_INDEX_LIMIT, 0.75f, true)
        private val acceptedNavigationByKey = LinkedHashMap<NotificationIdentity, AcceptedNavigation>(VERSION_INDEX_LIMIT, 0.75f, true)
        private var nextLiveSequence = 0L

        @Volatile
        private var trackedUser: UserHandle? = null

        @Volatile
        var isConnected: Boolean = false

        @Volatile
        var activeNavNotificationKey: String? = null

        @Volatile
        var trackedNotification: TrackedNotificationMeta? = null

        @Volatile
        var lastRemovalReason: Int? = null

        @Volatile
        var onCompanionGuidanceWithSession: ((GuidanceSessionToken, GoogleMapsNotificationParser.ParsedNotificationGuidance?, Boolean) -> Unit)? = null

        @Volatile
        var onNavNotificationRemovedWithSession: ((Long, Int) -> Unit)? = null

        @Volatile
        var onCompanionGuidance: ((GoogleMapsNotificationParser.ParsedNotificationGuidance?) -> Unit)? = null

        @Volatile
        var onNavNotificationRemoved: (() -> Unit)? = null

        fun setListeners(
            owner: Any,
            onGuidance: (GuidanceSessionToken, GoogleMapsNotificationParser.ParsedNotificationGuidance?, Boolean) -> Unit,
            onRemoved: (Long, Int) -> Unit
        ) {
            synchronized(listenerLock) {
                listenerOwner = owner
                onCompanionGuidanceWithSession = onGuidance
                onNavNotificationRemovedWithSession = onRemoved
            }

        }

        fun clearListeners(owner: Any) {
            synchronized(listenerLock) {
                if (listenerOwner === owner) {
                    listenerOwner = null
                    onCompanionGuidanceWithSession = null
                    onNavNotificationRemovedWithSession = null
                }
            }
        }

        fun isNotificationAccessGranted(context: android.content.Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            return manager.isNotificationListenerAccessGranted(
                ComponentName(context, GoogleMapsNotificationCompanionService::class.java)
            )
        }

        private fun nextSequence(): Long = synchronized(versionIndex) { ++nextLiveSequence }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            com.yuanav.ui.YuaNavAppearanceStore(this).runAlpha8UpgradeMigrationIfNeeded()
        } catch (_: RuntimeException) {
            // Best-effort service-only preference cleanup; Activity startup also retries.
        }
        isConnected = true
        recordListenerState()
        val now = SystemClock.elapsedRealtime()
        val snapshots = try {
            activeNotifications?.toList().orEmpty()
        } catch (_: RuntimeException) {
            emptyList()
        }
        snapshots.forEach { sbn ->
            if (sbn.packageName == GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) {
                processMapsNotification(sbn, isReconnectScan = true, receivedAtMs = now)
            }
        }
    }

    override fun onListenerDisconnected() {
        isConnected = false
        activeNavNotificationKey = null
        trackedNotification = null
        trackedUser = null
        synchronized(versionIndex) { acceptedNavigationByKey.clear() }
        recordListenerState()
        if (!isNotificationAccessGranted(this)) NotificationDiagnosticsStore.clearAndStop()
        HeadunitSessionStateHolder.onDataSourceDisconnected(GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return
        processMapsNotification(sbn, isReconnectScan = false, receivedAtMs = SystemClock.elapsedRealtime())
    }

    override fun onNotificationRemoved(
        sbn: StatusBarNotification?,
        rankingMap: RankingMap?,
        reason: Int
    ) {
        handleNotificationRemoved(sbn, reason)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        handleNotificationRemoved(sbn, -1)
    }

    private fun handleNotificationRemoved(sbn: StatusBarNotification?, reason: Int) {
        if (sbn?.packageName != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return
        val tracked = trackedNotification ?: return
        val userHash = sbn.user?.hashCode() ?: 0
        if (sbn.key != tracked.key || sbn.user != trackedUser || userHash != tracked.userHash ||
            (sbn.postTime > 0L && tracked.postTime > 0L && sbn.postTime != tracked.postTime)
        ) return

        lastRemovalReason = reason
        activeNavNotificationKey = null
        trackedNotification = null
        trackedUser = null
        synchronized(versionIndex) {
            acceptedNavigationByKey.remove(NotificationIdentity(sbn.key, sbn.user))
        }
        if (NotificationDiagnosticsStore.isEnabled()) {
            NotificationDiagnosticsStore.recordNotification(
                kind = "REMOVED",
                fieldStatuses = emptyMap(),
                ruleIds = emptyList(),
                parsedHasFirst = false,
                hasEtaTime = false,
                hasExplicitInstruction = false,
                thenDetected = false,
                isOngoing = false,
                category = null,
                matchesActiveSession = true,
                routeEpochCurrent = true,
                fusionDecision = "REMOVED"
            )
        }
        HeadunitSessionStateHolder.onDataSourceDisconnected(GuidanceSourceKind.GOOGLE_MAPS_NOTIFICATION)
        onCompanionGuidance?.invoke(null)
        onNavNotificationRemovedWithSession?.invoke(tracked.coordinatorGeneration, reason)
        onNavNotificationRemoved?.invoke()
    }

    private fun processMapsNotification(
        sbn: StatusBarNotification,
        isReconnectScan: Boolean,
        receivedAtMs: Long
    ) {
        if (sbn.packageName != GoogleMapsIntentHandoffProvider.GOOGLE_MAPS_PACKAGE) return
        val notif = sbn.notification ?: return
        val extras = notif.extras
        // Explicitly exclude CallStyle notifications (never inspect or diagnose call metadata, P2-3).
        val templateName = try {
            extras?.getString(Notification.EXTRA_TEMPLATE)
        } catch (_: RuntimeException) {
            null
        }
        if (notif.category == Notification.CATEGORY_CALL ||
            templateName == "android.app.Notification\$CallStyle"
        ) {
            return
        }
        val diagnosticsEnabled = NotificationDiagnosticsStore.isEnabled()
        val fieldStatuses = if (diagnosticsEnabled) {
            LinkedHashMap<String, NotificationDiagnosticsStore.FieldMetadata>()
        } else {
            null
        }
        val parsedLines = mutableListOf<GoogleMapsNotificationParser.NotificationTextLine>()
        var truncated = false

        fun fieldMetadata(
            state: String,
            type: String = "unknown",
            lengthBucket: String = "unknown",
            hints: Set<String> = emptySet()
        ): NotificationDiagnosticsStore.FieldMetadata? =
            if (diagnosticsEnabled) NotificationDiagnosticsStore.FieldMetadata(state, type, lengthBucket, hints) else null

        fun setFieldStatus(fieldName: String, metadata: NotificationDiagnosticsStore.FieldMetadata?) {
            if (metadata != null) fieldStatuses?.put(fieldName, metadata)
        }

        fun appendField(fieldName: String, value: Any?) {
            if (value == null) {
                setFieldStatus(fieldName, fieldMetadata("missing"))
                return
            }
            if (value !is CharSequence) {
                setFieldStatus(fieldName, fieldMetadata("wrongType"))
                return
            }
            val raw = value.toString()
            if (raw.isBlank()) {
                setFieldStatus(fieldName, fieldMetadata("blank", "CharSequence", "0"))
                return
            }
            setFieldStatus(fieldName, fieldMetadata(
                "present",
                "CharSequence",
                lengthBucket(raw.length),
                if (diagnosticsEnabled) hintsFor(raw) else emptySet()
            ))
            var fieldTruncated = false
            var fieldLineCount = 0
            val lines = raw.split('\n', '\r').filter { it.isNotBlank() }
            lines.forEachIndexed { index, text ->
                if (fieldLineCount >= MAX_EXTRA_LINES) {
                    truncated = true
                    fieldTruncated = true
                    return@forEachIndexed
                }
                val cleanRaw = text.trim()
                val clean = if (cleanRaw.length > MAX_FIELD_CHARS) {
                    truncated = true
                    fieldTruncated = true
                    cleanRaw.take(MAX_FIELD_CHARS)
                } else {
                    cleanRaw
                }
                if (clean.isNotEmpty()) {
                    parsedLines += GoogleMapsNotificationParser.NotificationTextLine(fieldName, index, clean)
                    fieldLineCount++
                }
            }
            if (fieldTruncated) {
                fieldStatuses?.get(fieldName)?.let { setFieldStatus(fieldName, it.copy(state = "truncated")) }
            }
        }

        if (extras != null) {
            listOf(
                Notification.EXTRA_TITLE to "android.title",
                Notification.EXTRA_TITLE_BIG to "android.title.big",
                Notification.EXTRA_TEXT to "android.text",
                Notification.EXTRA_BIG_TEXT to "android.bigText",
                Notification.EXTRA_SUB_TEXT to "android.subText",
                Notification.EXTRA_INFO_TEXT to "android.infoText",
                Notification.EXTRA_SUMMARY_TEXT to "android.summaryText"
            ).forEach { (key, field) ->
                val value = try {
                    extras.get(key)
                } catch (_: RuntimeException) {
                    setFieldStatus(field, fieldMetadata("failed"))
                    return@forEach
                }
                appendField(field, value)
            }

            val textLinesKey = Notification.EXTRA_TEXT_LINES
            val rawTextLines = try {
                extras.get(textLinesKey)
            } catch (_: RuntimeException) {
                setFieldStatus("android.textLines", fieldMetadata("failed"))
                null
            }
            if (rawTextLines == null) {
                if (fieldStatuses?.containsKey("android.textLines") != true) {
                    setFieldStatus("android.textLines", fieldMetadata("missing"))
                }
            } else if (rawTextLines !is Array<*>) {
                setFieldStatus("android.textLines", fieldMetadata("wrongType"))
            } else {
                val usable = rawTextLines.filterIsInstance<CharSequence>()
                val state = when {
                    usable.isEmpty() -> "blank"
                    usable.size != rawTextLines.size -> "wrongType"
                    else -> "present"
                }
                setFieldStatus("android.textLines", fieldMetadata(
                    state,
                    "CharSequence[]",
                    lineCountBucket(usable.size),
                    if (diagnosticsEnabled) usable.joinToString(" ") { it.toString() }.let(::hintsFor) else emptySet()
                ))
                var textLinesTruncated = false
                var textLinesAccepted = 0
                usable.forEachIndexed { index, line ->
                    if (textLinesAccepted >= MAX_EXTRA_LINES) {
                        textLinesTruncated = true
                        return@forEachIndexed
                    }
                    val contentRaw = line.toString().trim()
                    val content = if (contentRaw.length > MAX_FIELD_CHARS) {
                        textLinesTruncated = true
                        contentRaw.take(MAX_FIELD_CHARS)
                    } else {
                        contentRaw
                    }
                    if (content.isNotEmpty()) {
                        parsedLines += GoogleMapsNotificationParser.NotificationTextLine("android.textLines", index, content)
                        textLinesAccepted++
                    }
                }
                if (textLinesTruncated) {
                    fieldStatuses?.get("android.textLines")?.let {
                        setFieldStatus("android.textLines", it.copy(state = "truncated"))
                    }
                }
            }
        }

        val ticker = try {
            notif.tickerText
        } catch (_: RuntimeException) {
            setFieldStatus("tickerText", fieldMetadata("failed"))
            null
        }
        if (fieldStatuses?.containsKey("tickerText") != true) appendField("tickerText", ticker)
        if (Build.VERSION.SDK_INT >= 36) {
            val critical = try {
                notif.shortCriticalText
            } catch (_: RuntimeException) {
                setFieldStatus("shortCriticalText", fieldMetadata("failed"))
                null
            }
            if (fieldStatuses?.containsKey("shortCriticalText") != true) appendField("shortCriticalText", critical)
        } else {
            setFieldStatus("shortCriticalText", fieldMetadata("missing"))
        }

        val title = parsedLines.firstOrNull { it.fieldName == "android.title" }?.text
        val titleBig = parsedLines.firstOrNull { it.fieldName == "android.title.big" }?.text
        val text = parsedLines.firstOrNull { it.fieldName == "android.text" }?.text
        val textBig = parsedLines.firstOrNull { it.fieldName == "android.bigText" }?.text
        val subText = parsedLines.firstOrNull {
            it.fieldName == "android.subText" || it.fieldName == "android.infoText"
        }?.text
        val allLines = parsedLines.map { it.text }.distinct()
        val ongoing = (notif.flags and Notification.FLAG_ONGOING_EVENT) != 0
        val navigationEvidence = GoogleMapsNotificationParser.isLikelyNavigationNotification(
            title = titleBig ?: title,
            text = textBig ?: text,
            subText = subText,
            isOngoing = ongoing,
            category = notif.category,
            extraLines = allLines
        )
        if (!navigationEvidence) {
            if (allLines.isNotEmpty() && NotificationDiagnosticsStore.isEnabled()) {
                NotificationDiagnosticsStore.recordMapsCallbackWithoutNavEvidence()
            }
            return
        }

        val token = HeadunitSessionStateHolder.captureSessionToken()
        val version = contentVersion(
            sbn = sbn,
            allLines = allLines,
            category = notif.category,
            ongoing = ongoing
        )
        val versionKey = NotificationVersion(
            NotificationIdentity(sbn.key, sbn.user),
            sbn.postTime,
            version.substringAfter(':')
        )
        synchronized(versionIndex) {
            pruneVersionIndexLocked(receivedAtMs)
            if (versionIndex.containsKey(versionKey)) {
                recordDiagnostic(
                    "SCAN",
                    fieldStatuses.orEmpty(),
                    null,
                    navigationEvidence,
                    token,
                    false,
                    "SCANNED"
                )
                return
            }
            versionIndex[versionKey] = receivedAtMs
            while (versionIndex.size > VERSION_INDEX_LIMIT) {
                versionIndex.remove(versionIndex.keys.first())
            }
        }

        val parsed = GoogleMapsNotificationParser.parse(
            title = titleBig ?: title,
            text = textBig ?: text,
            subText = subText,
            receivedAtEpochMs = System.currentTimeMillis(),
            observedMonotonicMs = receivedAtMs,
            extraLines = allLines,
            fieldLines = parsedLines
        )

        if (isReconnectScan) {
            recordDiagnostic("SCAN", fieldStatuses.orEmpty(), parsed, navigationEvidence, token, false, "SCANNED", notif.category, ongoing)
            return
        }
        val sessionRouteEpoch = token.routeEpoch
        val hasEvidence = parsed.maneuver.name != "UNKNOWN" ||
            !parsed.instructionText.isNullOrBlank() ||
            parsed.etaText != null ||
            parsed.remainingDurationSeconds != null ||
            parsed.remainingDistanceMeters != null ||
            parsed.isRerouting ||
            parsed.isExplicitFinalArrival
        if (!token.accepting ||
            token.activeProvider != com.yuanav.navigation.NavigationCoordinator.ActiveProvider.GOOGLE_MAPS_NATIVE ||
            receivedAtMs < token.startedMonotonicMs ||
            !hasEvidence
        ) {
            recordDiagnostic("POSTED", fieldStatuses.orEmpty(), parsed, navigationEvidence, token, false, "REJECTED", notif.category, ongoing)
            return
        }

        val userHash = sbn.user?.hashCode() ?: 0
        val continuityKey = NotificationIdentity(sbn.key, sbn.user)
        if (parsed.isExplicitFinalArrival) {
            val previous = synchronized(versionIndex) { acceptedNavigationByKey[continuityKey] }
            val continuous = previous != null &&
                previous.sessionId == token.sessionId &&
                previous.telemetryEpoch == token.telemetryEpoch &&
                previous.routeEpoch == sessionRouteEpoch &&
                receivedAtMs >= previous.observedAtMs &&
                receivedAtMs - previous.observedAtMs <= GoogleMapsNotificationParser.DEFAULT_STALE_TIMEOUT_MS
            if (!continuous) {
                recordDiagnostic("POSTED", fieldStatuses.orEmpty(), parsed, navigationEvidence, token, false, "REJECTED", notif.category, ongoing)
                return
            }
        }

        val sequence = nextSequence()
        val observation = GoogleMapsNotificationParser.toGuidanceObservation(
            parsed = parsed,
            sessionId = token.sessionId,
            observedMonotonicMs = receivedAtMs,
            isReplayedOnReconnect = false
        ).copy(
            routeEpoch = sessionRouteEpoch,
            liveSequence = sequence,
            notificationVersion = version
        )
        val ingestion = HeadunitSessionStateHolder.ingestGuidanceObservationWithResult(observation, capturedToken = token)
        val fused = ingestion.fused
        if (!ingestion.accepted || !HeadunitSessionStateHolder.isCurrentToken(token) ||
            fused.sessionId != token.sessionId
        ) {
            recordDiagnostic("POSTED", fieldStatuses.orEmpty(), parsed, navigationEvidence, token, false, "REJECTED", notif.category, ongoing)
            return
        }
        if (!parsed.isExplicitFinalArrival && !parsed.isRerouting) {
            synchronized(versionIndex) {
                // Keep per-key continuity entries (do NOT clear other active keys, P2-4)
                val expireIterator = acceptedNavigationByKey.entries.iterator()
                while (expireIterator.hasNext()) {
                    val entry = expireIterator.next()
                    if (receivedAtMs - entry.value.observedAtMs > GoogleMapsNotificationParser.DEFAULT_STALE_TIMEOUT_MS) {
                        expireIterator.remove()
                    }
                }
                acceptedNavigationByKey[continuityKey] = AcceptedNavigation(
                    sessionId = token.sessionId,
                    telemetryEpoch = token.telemetryEpoch,
                    routeEpoch = sessionRouteEpoch,
                    observedAtMs = receivedAtMs
                )
                while (acceptedNavigationByKey.size > VERSION_INDEX_LIMIT) {
                    acceptedNavigationByKey.remove(acceptedNavigationByKey.keys.first())
                }
            }
        }
        activeNavNotificationKey = sbn.key
        trackedNotification = TrackedNotificationMeta(
            key = sbn.key,
            userHash = userHash,
            postTime = sbn.postTime,
            sessionId = token.sessionId,
            coordinatorGeneration = token.coordinatorGeneration,
            telemetryEpoch = token.telemetryEpoch
        )
        trackedUser = sbn.user
        recordDiagnostic(
            "POSTED",
            fieldStatuses.orEmpty(),
            parsed,
            navigationEvidence,
            token,
            fused.routeEpoch == sessionRouteEpoch,
            if (fused.firstManeuver != null || fused.etaText != null) "ACCEPTED" else "ACCEPTED_PARTIAL",
            notif.category,
            ongoing
        )
        onCompanionGuidanceWithSession?.invoke(token, parsed, false)
        onCompanionGuidance?.invoke(parsed)
    }

    private fun recordDiagnostic(
        kind: String,
        fieldStatuses: Map<String, NotificationDiagnosticsStore.FieldMetadata>,
        parsed: GoogleMapsNotificationParser.ParsedNotificationGuidance?,
        hasNavigationEvidence: Boolean,
        token: GuidanceSessionToken,
        routeEpochCurrent: Boolean,
        fusionDecision: String,
        category: String? = null,
        ongoing: Boolean = false
    ) {
        if (!NotificationDiagnosticsStore.isEnabled()) return
        val rules = parsed?.ruleIds.orEmpty()
        NotificationDiagnosticsStore.recordNotification(
            kind = kind,
            fieldStatuses = fieldStatuses,
            ruleIds = rules,
            parsedHasFirst = parsed?.maneuver?.name?.let { it != "UNKNOWN" } == true ||
                !parsed?.instructionText.isNullOrBlank(),
            hasEtaTime = parsed?.etaText != null,
            hasExplicitInstruction = !parsed?.instructionText.isNullOrBlank(),
            thenDetected = "THEN_STEP" in rules,
            isOngoing = ongoing,
            category = category,
            matchesActiveSession = token.accepting && hasNavigationEvidence,
            routeEpochCurrent = routeEpochCurrent,
            fusionDecision = fusionDecision
        )
    }

    private fun recordListenerState() {
        NotificationDiagnosticsStore.recordListenerState(
            connected = isConnected,
            accessGranted = isNotificationAccessGranted(this)
        )
    }

    private fun lengthBucket(length: Int): String = when {
        length <= 0 -> "0"
        length <= 16 -> "1-16"
        length <= 64 -> "17-64"
        length <= 200 -> "65-200"
        else -> "201+"
    }

    private fun lineCountBucket(count: Int): String = when {
        count <= 0 -> "0"
        count <= 2 -> "1-2"
        count <= 4 -> "3-4"
        else -> "5-8"
    }

    private fun hintsFor(text: String): Set<String> = GoogleMapsNotificationParser.diagnosticHints(text)

    private fun normalizeContentText(value: String): String = buildString(value.length) {
        value.forEach { char ->
            append(when (char) {
                in '\uFF10'..'\uFF19' -> ('0'.code + char.code - '\uFF10'.code).toChar()
                '\uFF0E' -> '.'
                '\uFF0C' -> ','
                '\u00A0', '\u202F', '\u3000' -> ' '
                else -> char
            })
        }
    }.trim().lowercase().replace(Regex("""\s+"""), " ")

    private fun contentVersion(
        sbn: StatusBarNotification,
        allLines: List<String>,
        category: String?,
        ongoing: Boolean
    ): String {
        val content = buildString {
            append(category.orEmpty()).append('|').append(ongoing)
            allLines.forEach { append('|').append(normalizeContentText(it)) }
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(content.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "${sbn.postTime}:$digest"
    }

    private fun pruneVersionIndexLocked(now: Long) {
        val iterator = versionIndex.entries.iterator()
        while (iterator.hasNext()) {
            if (now - iterator.next().value >= VERSION_INDEX_TTL_MS) iterator.remove()
        }
    }
}
