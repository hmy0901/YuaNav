/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalDisplayNameStoreTest {
    @Test
    fun initializesWithValidatedDefaultAndCommitsRenameAtomically() {
        val disk = FakePersistence()
        val store = LocalDisplayNameStore(disk, { "Model X" }, "YuaNav Phone", { 123L })
        assertEquals(LocalDisplayProfile("Model X", 1, 123), store.profile())
        assertEquals(1, disk.commitCount)

        var notified: LocalDisplayProfile? = null
        store.addListener { notified = it }
        val renamed = store.rename("  New name  ")
        assertEquals(LocalDisplayProfile("New name", 2, 123), renamed)
        assertEquals(renamed, notified)
        assertEquals(2, disk.commitCount)
        assertEquals(renamed, store.rename("New name"))
        assertEquals(2, disk.commitCount)
    }

    @Test
    fun blankResetsToDefaultAndFailedCommitDoesNotPublish() {
        val disk = FakePersistence()
        var now = 1L
        val store = LocalDisplayNameStore(disk, { "Device" }, "YuaNav Phone") { now }
        store.profile()
        assertEquals("Custom", store.rename("Custom").displayName)
        now = 9L
        disk.failNextCommit = true
        var notified = false
        store.addListener { notified = true }
        try {
            store.rename("Other")
            throw AssertionError("Expected failed commit")
        } catch (_: IllegalStateException) {
            // expected
        }
        assertFalse(notified)
        assertEquals("Custom", store.profile().displayName)
        assertEquals("Device", store.rename(" \t ").displayName)
        assertEquals(9L, store.profile().updatedAtEpochMs)
    }

    @Test
    fun invalidNameAndRevisionOverflowAreRejectedWithoutMutation() {
        val disk = FakePersistence(LocalDisplayProfile("Name", Long.MAX_VALUE, 1))
        val store = LocalDisplayNameStore(disk, { "Device" }, "YuaNav Phone")
        assertTrue(runCatching { store.rename("A\u202E") }.isFailure)
        assertTrue(runCatching { store.rename("Other") }.isFailure)
        assertEquals("Name", store.profile().displayName)
        assertEquals(Long.MAX_VALUE, store.profile().nameRevision)
    }

    private class FakePersistence(
        initial: LocalDisplayProfile? = null
    ) : LocalDisplayProfilePersistence {
        var value: LocalDisplayProfile? = initial
        var failNextCommit = false
        var commitCount = 0

        override fun read(): LocalDisplayProfile? = value

        override fun commit(profile: LocalDisplayProfile): Boolean {
            commitCount++
            if (failNextCommit) {
                failNextCommit = false
                return false
            }
            value = profile
            return true
        }
    }
}
