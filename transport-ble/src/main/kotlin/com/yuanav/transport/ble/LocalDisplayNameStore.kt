/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import android.content.Context
import com.yuanav.protocol.DisplayNameRules
import java.util.concurrent.CopyOnWriteArrayList

data class LocalDisplayProfile(
    val displayName: String,
    val nameRevision: Long,
    val updatedAtEpochMs: Long,
    val schemaVersion: Int = SCHEMA_VERSION
) {
    companion object {
        const val SCHEMA_VERSION = 1
    }
}

internal interface LocalDisplayProfilePersistence {
    fun read(): LocalDisplayProfile?
    fun commit(profile: LocalDisplayProfile): Boolean
}

class LocalDisplayNameStore internal constructor(
    private val persistence: LocalDisplayProfilePersistence,
    private val defaultNameProvider: () -> String,
    private val fallbackName: String,
    private val clockMs: () -> Long = System::currentTimeMillis
) {
    private val listeners = CopyOnWriteArrayList<(LocalDisplayProfile) -> Unit>()

    constructor(
        context: Context,
        defaultNameProvider: () -> String,
        fallbackName: String,
        clockMs: () -> Long = System::currentTimeMillis
    ) : this(
        SharedPreferencesDisplayProfilePersistence(
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
            PREFS_NAME
        ),
        defaultNameProvider,
        fallbackName,
        clockMs
    )

    @Synchronized
    fun profile(): LocalDisplayProfile {
        persistence.read()?.let { return it }
        val initial = LocalDisplayProfile(safeDefault(), 1L, clockMs())
        check(commitProfile(initial)) { "Unable to initialize local display profile" }
        return initial
    }

    @Synchronized
    fun rename(input: String): LocalDisplayProfile {
        DisplayNameRules.validateRawInput(input)
        val current = profile()
        val candidate = if (input.isBlank()) safeDefault() else DisplayNameRules.normalizeAndValidate(input)
        if (candidate == current.displayName) return current
        check(current.nameRevision < Long.MAX_VALUE) { "Display name revision is exhausted" }
        val updated = LocalDisplayProfile(candidate, current.nameRevision + 1, clockMs())
        check(commitProfile(updated)) { "Unable to save display name" }
        listeners.forEach { it(updated) }
        return updated
    }

    @Synchronized
    fun commit(profile: LocalDisplayProfile): Boolean {
        require(profile.schemaVersion == LocalDisplayProfile.SCHEMA_VERSION)
        val normalized = DisplayNameRules.normalizeAndValidate(profile.displayName)
        require(profile.nameRevision >= 1L && profile.updatedAtEpochMs >= 0L)
        val current = profile()
        require(profile.nameRevision >= current.nameRevision) { "Display name revision cannot roll back" }
        require(profile.nameRevision != current.nameRevision || normalized == current.displayName) {
            "Display name conflicts at the current revision"
        }
        if (profile.nameRevision == current.nameRevision) return true
        val updated = profile.copy(displayName = normalized)
        val committed = commitProfile(updated)
        if (committed) listeners.forEach { it(updated) }
        return committed
    }

    fun addListener(listener: (LocalDisplayProfile) -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: (LocalDisplayProfile) -> Unit) {
        listeners -= listener
    }

    private fun safeDefault(): String {
        val candidate = try {
            val raw = defaultNameProvider()
            runCatching { DisplayNameRules.normalizeAndValidate(raw) }.getOrElse {
                var limit = DisplayNameRules.MAX_GRAPHEMES
                var shortened: String
                do {
                    shortened = DisplayNameRules.truncateToGraphemes(raw, limit--)
                } while (shortened.toByteArray(Charsets.UTF_8).size > DisplayNameRules.MAX_UTF8_BYTES && limit >= 0)
                DisplayNameRules.normalizeAndValidate(shortened)
            }
        } catch (_: Exception) {
            DisplayNameRules.normalizeAndValidate(fallbackName)
        }
        return candidate
    }

    private fun commitProfile(profile: LocalDisplayProfile): Boolean = persistence.commit(profile)

    companion object {
        const val PREFS_NAME = "yuanav_local_display_profile_v1"
        private const val KEY_NAME = "display_name"
        private const val KEY_REVISION = "name_revision"
        private const val KEY_UPDATED_AT = "updated_at_epoch_ms"
        private const val KEY_SCHEMA = "schema_version"
    }
}

private class SharedPreferencesDisplayProfilePersistence(
    private val prefs: android.content.SharedPreferences,
    private val prefsName: String
) : LocalDisplayProfilePersistence {
    private val lock = lockFor(prefsName)

    override fun read(): LocalDisplayProfile? = synchronized(lock) {
        if (!confirmedProfiles.containsKey(prefsName)) {
            confirmedProfiles[prefsName] = ConfirmedProfile(readPreferences())
        }
        confirmedProfiles[prefsName]?.profile
    }

    private fun readPreferences(): LocalDisplayProfile? {
        val name = prefs.getString("display_name", null) ?: return null
        val revision = prefs.getLong("name_revision", 0L)
        val updated = prefs.getLong("updated_at_epoch_ms", 0L)
        if (prefs.getInt("schema_version", 0) != LocalDisplayProfile.SCHEMA_VERSION ||
            name.isEmpty() || revision < 1L || updated < 0L
        ) return null
        if (runCatching { DisplayNameRules.normalizeAndValidate(name) }.getOrNull() != name) return null
        return LocalDisplayProfile(name, revision, updated)
    }

    override fun commit(profile: LocalDisplayProfile): Boolean = synchronized(lock) {
        val committed = prefs.edit()
            .putString("display_name", profile.displayName)
            .putLong("name_revision", profile.nameRevision)
            .putLong("updated_at_epoch_ms", profile.updatedAtEpochMs)
            .putInt("schema_version", LocalDisplayProfile.SCHEMA_VERSION)
            .commit()
        if (committed) {
            confirmedProfiles[prefsName] = ConfirmedProfile(profile)
        } else {
            val prior = confirmedProfiles[prefsName]?.profile
            val rollback = prefs.edit()
            if (prior == null) {
                rollback.remove("display_name")
                    .remove("name_revision")
                    .remove("updated_at_epoch_ms")
                    .remove("schema_version")
            } else {
                rollback.putString("display_name", prior.displayName)
                    .putLong("name_revision", prior.nameRevision)
                    .putLong("updated_at_epoch_ms", prior.updatedAtEpochMs)
                    .putInt("schema_version", prior.schemaVersion)
            }
            rollback.apply()
        }
        committed
    }

    companion object {
        private val locks = java.util.concurrent.ConcurrentHashMap<String, Any>()
        private val confirmedProfiles = java.util.concurrent.ConcurrentHashMap<String, ConfirmedProfile>()

        private fun lockFor(name: String): Any = locks.computeIfAbsent(name) { Any() }
    }

    private data class ConfirmedProfile(val profile: LocalDisplayProfile?)
}
