package com.puneet.batteryguardian.data.tuya

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * The local key is what the user pastes from the Smart Life app, and a wrong parse
 * produces a key that silently never works - the failure looks like a wrong password.
 */
class TuyaLocalKeyTest {

    @Test
    fun aSixteenCharacterKeyIsTakenAsAscii() {
        val key = TuyaLocalKey.parse("abcdefghijklmnop")
        assertEquals(16, key.size)
        assertArrayEquals("abcdefghijklmnop".toByteArray(Charsets.US_ASCII), key)
    }

    @Test
    fun thirtyTwoHexDigitsAreDecodedToSixteenBytes() {
        val key = TuyaLocalKey.parse("00112233445566778899aabbccddeeff")
        assertEquals(16, key.size)
        assertEquals(0x00.toByte(), key[0])
        assertEquals(0xff.toByte(), key[15])
    }

    @Test
    fun upperCaseHexIsAccepted() {
        val lower = TuyaLocalKey.parse("00112233445566778899aabbccddeeff")
        val upper = TuyaLocalKey.parse("00112233445566778899AABBCCDDEEFF")
        assertArrayEquals(lower, upper)
    }

    @Test
    fun surroundingWhitespaceIsIgnored() {
        // A pasted key usually carries a newline from the app it was copied from.
        assertEquals(16, TuyaLocalKey.parse("  abcdefghijklmnop\n").size)
    }

    @Test
    fun thirtyTwoAsciiCharactersAreRejected() {
        // An AES-128 key is 16 bytes. The old code quietly made a 32-byte key that
        // could never work, which is worse than refusing it.
        assertThrows(IllegalArgumentException::class.java) {
            TuyaLocalKey.parse("abcdefghijklmnopqrstuvwxyzabcdef")
        }
    }

    @Test
    fun thirtyTwoCharactersThatAreNotHexAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            TuyaLocalKey.parse("zzzzzzzzzzzzzzzzzzzzzzzzzzzzzzzz")
        }
    }

    @Test
    fun aWrongLengthIsRejectedWithTheLengthInTheMessage() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            TuyaLocalKey.parse("tooshort")
        }
        assertEquals(true, error.message?.contains("8") == true)
    }

    @Test
    fun anEmptyKeyIsRejected() {
        assertThrows(IllegalArgumentException::class.java) { TuyaLocalKey.parse("") }
        assertThrows(IllegalArgumentException::class.java) { TuyaLocalKey.parse("   ") }
    }
}
