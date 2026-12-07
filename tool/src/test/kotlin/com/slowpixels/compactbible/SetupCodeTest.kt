package com.slowpixels.compactbible

import com.slowpixels.compactbible.data.Service
import com.slowpixels.compactbible.data.SetupCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SetupCodeTest {
    @Test fun readsBothCodes() {
        val c = SetupCode.read("slowpixels-keys:v1?esv=0123456789abcdef0123456789abcdef01234567&apibible=a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4")!!
        assertEquals("0123456789abcdef0123456789abcdef01234567", c.esv)
        assertEquals("a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4", c.api)
    }

    @Test fun readsOneCodeAndIgnoresOthers() {
        val c = SetupCode.read(" slowpixels-keys:v1?groq=gsk_x&apibible=abc%20def ")!!
        assertEquals("", c.esv)
        assertEquals("abcdef", c.code(Service.API))
        assertEquals(false, c.has(Service.ESV))
    }

    @Test fun refusesOtherCodes() {
        assertNull(SetupCode.read("https://example.com"))
        assertNull(SetupCode.read("slowpixels-keys:v1?groq=gsk_x&gemini=AIza"))
        assertNull(SetupCode.read("slowpixels-keys:v1?esv="))
    }
}
