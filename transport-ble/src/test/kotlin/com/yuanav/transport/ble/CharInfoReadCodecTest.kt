/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.transport.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CharInfoReadCodecTest {
    @Test
    fun percentDecodesOnlyWithCompleteV2Extension() {
        val legacy = CharInfoReadCodec.decode("YuaNav|v2|peer|Literal%7Cvalue".toByteArray())!!
        assertEquals("Literal%7Cvalue", legacy.displayName)
        assertEquals(null, legacy.nameRevision)

        val encoded = CharInfoReadCodec.encode(
            "peer",
            LocalDisplayProfile("Name|50%", 2, 10),
            1
        )
        val decoded = CharInfoReadCodec.decode(encoded)!!
        assertEquals("Name|50%", decoded.displayName)
        assertEquals(2L, decoded.nameRevision)
        assertTrue(decoded.isUnverifiedHint)

        val incomplete = CharInfoReadCodec.decode(
            "YuaNav|v2|peer|N%7Cp|x=1;rev=2;end".toByteArray()
        )!!
        assertEquals("N%7Cp|x=1;rev=2;end", incomplete.displayName)
        assertEquals(null, incomplete.nameRevision)

        // Over-limit (>24 graphemes) incomplete legacy value must fail closed (return null)
        val tooLongIncomplete = CharInfoReadCodec.decode(
            "YuaNav|v2|peer|Name%7Cpart|x=1;rev=2;end".toByteArray()
        )
        assertEquals(null, tooLongIncomplete)
    }
}
