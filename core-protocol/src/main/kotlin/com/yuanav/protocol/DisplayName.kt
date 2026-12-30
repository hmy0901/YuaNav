/*
 * SPDX-License-Identifier: AGPL-3.0-only
 * Copyright (C) 2026 YuaNav Contributors
 */
package com.yuanav.protocol

import java.nio.ByteBuffer
import java.io.ByteArrayOutputStream
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.util.regex.Pattern

object DisplayNameRules {
    const val MAX_GRAPHEMES = 24
    const val MAX_UTF8_BYTES = 96
    private val graphemePattern = Pattern.compile("\\X")

    fun normalizeAndValidate(input: String): String {
        validateRawInput(input)
        val normalized = Normalizer.normalize(trimUnicodeWhitespace(input), Normalizer.Form.NFC)
        require(normalized.isNotEmpty()) { "Display name must not be blank" }
        val clusters = graphemes(normalized)
        require(clusters.size <= MAX_GRAPHEMES) { "Display name exceeds $MAX_GRAPHEMES graphemes" }
        require(normalized.toByteArray(StandardCharsets.UTF_8).size <= MAX_UTF8_BYTES) {
            "Display name exceeds $MAX_UTF8_BYTES UTF-8 bytes"
        }
        clusters.forEach(::validateCluster)
        return normalized
    }

    fun validateRawInput(input: String) {
        requireWellFormedUtf16(input)
        var rawOffset = 0
        while (rawOffset < input.length) {
            val cp = input.codePointAt(rawOffset)
            require(!isForbidden(cp)) { "Display name contains a forbidden character" }
            rawOffset += Character.charCount(cp)
        }
    }

    fun decodeUtf8(bytes: ByteArray): String {
        try {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return normalizeAndValidate(decoder.decode(ByteBuffer.wrap(bytes)).toString())
        } catch (e: Exception) {
            throw ProtocolFormatException("Invalid display name UTF-8 or content", e)
        }
    }

    fun truncateToGraphemes(input: String, maxGraphemes: Int): String {
        require(maxGraphemes >= 0)
        requireWellFormedUtf16(input)
        val text = Normalizer.normalize(trimUnicodeWhitespace(input), Normalizer.Form.NFC)
        return graphemes(text).take(maxGraphemes).joinToString("")
    }

    fun percentEncodeField(input: String): String =
        input.replace("%", "%25").replace("|", "%7C")

    fun percentDecodeField(input: String): String {
        requireWellFormedUtf16(input)
        val out = ByteArrayOutputStream(input.length)
        var index = 0
        while (index < input.length) {
            if (input[index] != '%') {
                val cp = input.codePointAt(index)
                out.write(String(Character.toChars(cp)).toByteArray(StandardCharsets.UTF_8))
                index += Character.charCount(cp)
                continue
            }
            require(index + 2 < input.length) { "Truncated percent escape" }
            val hi = input[index + 1].digitToIntOrNull(16) ?: error("Invalid percent escape")
            val lo = input[index + 2].digitToIntOrNull(16) ?: error("Invalid percent escape")
            out.write(hi * 16 + lo)
            index += 3
        }
        val decoded = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(out.toByteArray())).toString()
        return normalizeAndValidate(decoded)
    }

    private fun trimUnicodeWhitespace(value: String): String {
        var start = 0
        var end = value.length
        while (start < end) {
            val cp = value.codePointAt(start)
            if (!isUnicodeWhitespace(cp)) break
            start += Character.charCount(cp)
        }
        while (start < end) {
            val cp = value.codePointBefore(end)
            if (!isUnicodeWhitespace(cp)) break
            end -= Character.charCount(cp)
        }
        return value.substring(start, end)
    }

    private fun isUnicodeWhitespace(cp: Int): Boolean =
        Character.isWhitespace(cp) || Character.isSpaceChar(cp)

    private fun graphemes(value: String): List<String> {
        val matcher = graphemePattern.matcher(value)
        val result = ArrayList<String>()
        while (matcher.find()) result += matcher.group()
        return result
    }

    private fun validateCluster(cluster: String) {
        var offset = 0
        var combiningCount = 0
        val codePoints = ArrayList<Int>()
        while (offset < cluster.length) {
            val cp = cluster.codePointAt(offset)
            require(!isForbidden(cp)) { "Display name contains a forbidden character" }
            if (isCombiningOrEmojiModifier(cp)) combiningCount++
            if (isVariationSelector(cp)) {
                val previous = codePoints.lastOrNull()
                require(previous != null && isVariationBase(previous)) {
                    "Variation selector must follow a valid base character"
                }
            }
            codePoints += cp
            offset += Character.charCount(cp)
        }
        require(combiningCount <= 8) { "Too many combining characters in a grapheme" }

        if (0x200D in codePoints) {
            require(isValidEmojiZwjCluster(codePoints)) { "ZWJ is only allowed in emoji sequences" }
        }
    }

    private fun isValidEmojiZwjCluster(points: List<Int>): Boolean {
        var expectPictograph = true
        var foundJoiner = false
        for (cp in points) {
            if (cp == 0x200D) {
                if (expectPictograph) return false
                expectPictograph = true
                foundJoiner = true
            } else if (expectPictograph) {
                if (!isExtendedPictographic(cp)) return false
                expectPictograph = false
            } else if (!isCombiningOrEmojiModifier(cp) && !isVariationSelector(cp)) {
                return false
            }
        }
        return foundJoiner && !expectPictograph
    }

    private fun isForbidden(cp: Int): Boolean =
        cp in 0x0000..0x001F || cp in 0x007F..0x009F ||
            cp == 0x2028 || cp == 0x2029 ||
            cp in 0x202A..0x202E || cp in 0x2066..0x2069 ||
            cp in 0x200E..0x200F || cp == 0x061C ||
            cp == 0x200B || cp == 0x200C || cp == 0x2060 ||
            cp == 0x2063 ||
            cp == 0xFEFF || cp == 0x180E || cp == 0x00AD ||
                cp == 0xFFFD || cp == 0x034F ||
            (cp in 0xFDD0..0xFDEF) || (cp and 0xFFFF == 0xFFFE) ||
            (cp and 0xFFFF == 0xFFFF) || cp in 0xD800..0xDFFF

    private fun isCombiningOrEmojiModifier(cp: Int): Boolean {
        val type = Character.getType(cp)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt() ||
            cp in 0x1F3FB..0x1F3FF ||
            cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF ||
            cp == 0x20E3
    }

    private fun isVariationSelector(cp: Int): Boolean =
        cp in 0xFE00..0xFE0F || cp in 0xE0100..0xE01EF

    private fun isVariationBase(cp: Int): Boolean =
        isExtendedPictographic(cp) || cp == '#'.code || cp == '*'.code || cp in '0'.code..'9'.code

    private fun isExtendedPictographic(cp: Int): Boolean =
        cp in 0x1F000..0x1FAFF || cp in 0x2600..0x27BF ||
            cp == 0x00A9 || cp == 0x00AE || cp == 0x203C || cp == 0x2049 ||
            cp == 0x2122 || cp == 0x2139 || cp == 0x3030 || cp == 0x303D ||
            cp == 0x2B1B || cp == 0x2B1C || cp == 0x3297 || cp == 0x3299

    private fun requireWellFormedUtf16(value: String) {
        var index = 0
        while (index < value.length) {
            val ch = value[index]
            require(!Character.isLowSurrogate(ch)) { "Unpaired surrogate" }
            if (Character.isHighSurrogate(ch)) {
                require(index + 1 < value.length && Character.isLowSurrogate(value[index + 1])) {
                    "Unpaired surrogate"
                }
                index++
            }
            index++
        }
    }
}
