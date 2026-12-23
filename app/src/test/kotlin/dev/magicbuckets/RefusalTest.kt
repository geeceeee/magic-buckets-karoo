package dev.magicbuckets

import dev.magicbuckets.XertClient.Companion.isRefusal
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefusalTest {
    private val invalidGrant = """{"error":"invalid_grant","error_description":"Invalid refresh token"}""".toByteArray()

    @Test fun xertsOwnRefusalCounts() {
        assertTrue(isRefusal(400, invalidGrant))
        assertTrue(isRefusal(401, invalidGrant))
    }

    @Test fun expiredAccessTokenIsXertsOwn() = assertTrue(
        isRefusal(401, """{"error":"invalid_token","message":"The access token provided is invalid"}""".toByteArray()),
    )

    @Test fun connectionFaultsDoNotCount() {
        assertFalse(isRefusal(400, null))
        assertFalse(isRefusal(401, ByteArray(0)))
        assertFalse(isRefusal(400, "<html>Log in to Wi-Fi</html>".toByteArray()))
        assertFalse(isRefusal(0, null))
    }

    @Test fun serverErrorsDoNotCount() = assertFalse(isRefusal(503, invalidGrant))
}
