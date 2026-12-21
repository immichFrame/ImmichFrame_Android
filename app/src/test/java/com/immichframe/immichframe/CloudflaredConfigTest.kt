package com.immichframe.immichframe

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudflaredConfigTest {
    private val config = CloudflaredConfig("frame.example.com", "id.access", "s3cret", "tunnel-token", 18080)

    @Test
    fun accessForwarderListensOnLoopbackWithTokenOnlyInEnvironment() {
        val access = config.processes("/bin/cf").single { it.name == "access" }

        assertEquals(
            listOf("/bin/cf", "access", "tcp", "--hostname", "frame.example.com",
                "--url", "127.0.0.1:18080", "--loglevel", "info"),
            access.args,
        )
        assertEquals("id.access", access.env["TUNNEL_SERVICE_TOKEN_ID"])
        assertEquals("s3cret", access.env["TUNNEL_SERVICE_TOKEN_SECRET"])
    }

    @Test
    fun secretsNeverAppearInCommandLines() {
        val args = config.processes("/bin/cf").flatMap { it.args }

        assertFalse(args.any { it.contains("s3cret") || it.contains("tunnel-token") || it.contains("id.access") })
        assertEquals("tunnel-token", config.processes("/bin/cf").single { it.name == "tunnel" }.env["TUNNEL_TOKEN"])
    }

    @Test
    fun onlyConfiguredProcessesRun() {
        val accessOnly = config.copy(tunnelToken = "")
        val tunnelOnly = config.copy(accessHostname = "", clientId = "", clientSecret = "")

        assertEquals(listOf("access"), accessOnly.processes("/bin/cf").map { it.name })
        assertEquals(listOf("tunnel"), tunnelOnly.processes("/bin/cf").map { it.name })
        assertTrue(tunnelOnly.isEnabled)
        assertFalse(CloudflaredConfig("", "", "", "", 18080).isEnabled)
    }
}
