package app.openfriday.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class McpOAuthTest {
    @Test fun challenge() {
        val h = """Bearer error="invalid_token", resource_metadata="https://mcp.example.com/.well-known/oauth-protected-resource/mcp", scope="read write""""
        assertEquals("https://mcp.example.com/.well-known/oauth-protected-resource/mcp", McpOAuth.challengeParam(h, "resource_metadata"))
        assertEquals("read write", McpOAuth.challengeParam(h, "scope"))
        assertNull(McpOAuth.challengeParam("Bearer", "scope"))
    }

    @Test fun discoveryUrls() {
        assertEquals(
            listOf("https://mcp.example.com/.well-known/oauth-protected-resource/v1/mcp", "https://mcp.example.com/.well-known/oauth-protected-resource"),
            McpOAuth.resourceMetadataUrls("https://mcp.example.com/v1/mcp/"),
        )
        assertEquals(
            listOf("https://auth.example.com/.well-known/oauth-authorization-server", "https://auth.example.com/.well-known/openid-configuration"),
            McpOAuth.serverMetadataUrls("https://auth.example.com"),
        )
        assertEquals(3, McpOAuth.serverMetadataUrls("https://auth.example.com/tenant1").size)
        assertEquals("https://mcp.example.com/mcp", McpOAuth.canonicalResource("HTTPS://MCP.Example.com/mcp/"))
    }

    @Test fun pkceMatchesRfc7636Example() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", McpOAuth.codeChallenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    }

    @Test fun metadataAndTokens() {
        val m = McpOAuth.parseServerMetadata("""{"issuer":"https://a.example","authorization_endpoint":"https://a.example/authorize","token_endpoint":"https://a.example/token","registration_endpoint":"https://a.example/register","code_challenge_methods_supported":["S256"]}""")
        assertEquals("https://a.example/register", m.registrationEndpoint)
        assertTrue(m.supportsS256)
        val t = McpOAuth.parseTokens("""{"access_token":"abc","token_type":"Bearer","expires_in":3600,"refresh_token":"r1"}""", now = 1000)
        assertEquals(3_601_000L, t.expiresAt)
        assertEquals("r1", t.refreshToken)
        val url = McpOAuth.authorizeUrl("https://a.example/authorize", "cid", "ch", "st", "https://mcp.example.com/mcp", null)
        assertTrue(url.contains("redirect_uri=app.openfriday%3A%2F%2Foauth%2Fcallback"))
        assertTrue(url.contains("resource=https%3A%2F%2Fmcp.example.com%2Fmcp"))
    }
}
