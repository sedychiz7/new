package com.soundcircle.ui

import com.soundcircle.net.SessionInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JoinCodeTest {
    @Test
    fun parsesHostAndPort() {
        assertEquals(SessionInfo("192.168.1.20", "192.168.1.20", 41234), parseCode("192.168.1.20:41234"))
    }

    @Test
    fun rejectsBadCodes() {
        assertNull(parseCode(""))
        assertNull(parseCode("192.168.1.20"))
        assertNull(parseCode(":80"))
        assertNull(parseCode("10.0.0.1:99999"))
        assertNull(parseCode("10.0.0.1:abc"))
    }
}
