package app.openfriday.assistant

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Browser sign-in for MCP servers, following the MCP authorization spec: protected resource metadata (RFC 9728)
 * points to the authorization server, whose metadata (RFC 8414 / OpenID) gives the endpoints; the app registers
 * itself (dynamic client registration, RFC 7591) and signs in with authorization code + PKCE (S256), sending the
 * server's address as the resource (RFC 8707). Pure helpers: networking lives in the app.
 */
object McpOAuth {
    const val REDIRECT_URI = "app.openfriday://oauth/callback"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val random = SecureRandom()

    data class ResourceMetadata(val authorizationServers: List<String>, val scopes: List<String>)
    data class ServerMetadata(
        val issuer: String?,
        val authorizationEndpoint: String,
        val tokenEndpoint: String,
        val registrationEndpoint: String?,
        val scopes: List<String>,
        val supportsS256: Boolean,
    )
    data class Client(val clientId: String, val clientSecret: String?)
    data class Tokens(val accessToken: String, val refreshToken: String?, val expiresAt: Long?, val scope: String?)

    /** From `WWW-Authenticate: Bearer resource_metadata="…", scope="…"`. */
    fun challengeParam(header: String?, name: String): String? =
        header?.let { Regex("""\b$name\s*=\s*"([^"]*)"""").find(it)?.groupValues?.get(1) ?: Regex("""\b$name\s*=\s*([^\s,]+)""").find(it)?.groupValues?.get(1) }

    /** The server's address as the resource indicator: no fragment, no trailing slash. */
    fun canonicalResource(url: String): String {
        val u = URI(url.trim())
        val path = (u.rawPath ?: "").trimEnd('/')
        val port = if (u.port == -1) "" else ":${u.port}"
        val query = u.rawQuery?.let { "?$it" } ?: ""
        return "${u.scheme.lowercase()}://${u.host.lowercase()}$port$path$query"
    }

    private fun origin(u: URI) = "${u.scheme}://${u.host}${if (u.port == -1) "" else ":${u.port}"}"

    /** Where to look for protected resource metadata when the 401 didn't say: path-specific first, then the root. */
    fun resourceMetadataUrls(serverUrl: String): List<String> {
        val u = URI(serverUrl.trim())
        val path = (u.rawPath ?: "").trimEnd('/')
        val base = "${origin(u)}/.well-known/oauth-protected-resource"
        return if (path.isEmpty()) listOf(base) else listOf(base + path, base)
    }

    /** Authorization server metadata locations, in the order the MCP spec gives. */
    fun serverMetadataUrls(issuer: String): List<String> {
        val u = URI(issuer.trim())
        val path = (u.rawPath ?: "").trimEnd('/')
        val o = origin(u)
        return if (path.isEmpty()) listOf("$o/.well-known/oauth-authorization-server", "$o/.well-known/openid-configuration")
        else listOf("$o/.well-known/oauth-authorization-server$path", "$o/.well-known/openid-configuration$path", "$o$path/.well-known/openid-configuration")
    }

    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
    private fun JsonObject.list(k: String) = runCatching { this[k]!!.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull } }.getOrDefault(emptyList())

    fun parseResourceMetadata(body: String): ResourceMetadata {
        val o = json.parseToJsonElement(body).jsonObject
        return ResourceMetadata(o.list("authorization_servers"), o.list("scopes_supported"))
    }

    fun parseServerMetadata(body: String): ServerMetadata {
        val o = json.parseToJsonElement(body).jsonObject
        val methods = o.list("code_challenge_methods_supported")
        return ServerMetadata(
            issuer = o.str("issuer"),
            authorizationEndpoint = o.str("authorization_endpoint") ?: error("The sign-in server has no authorization endpoint"),
            tokenEndpoint = o.str("token_endpoint") ?: error("The sign-in server has no token endpoint"),
            registrationEndpoint = o.str("registration_endpoint"),
            scopes = o.list("scopes_supported"),
            supportsS256 = methods.isEmpty() || "S256" in methods,
        )
    }

    fun registrationBody(clientName: String = "Openfriday"): String = buildJsonObject {
        put("client_name", clientName)
        putJsonArray("redirect_uris") { add(JsonPrimitive(REDIRECT_URI)) }
        putJsonArray("grant_types") { add(JsonPrimitive("authorization_code")); add(JsonPrimitive("refresh_token")) }
        putJsonArray("response_types") { add(JsonPrimitive("code")) }
        put("token_endpoint_auth_method", "none")
        put("application_type", "native")
    }.toString()

    fun parseRegistration(body: String): Client {
        val o = json.parseToJsonElement(body).jsonObject
        return Client(o.str("client_id") ?: error("Registration gave no client id"), o.str("client_secret"))
    }

    private fun b64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    fun randomToken(bytes: Int = 32): String = ByteArray(bytes).also(random::nextBytes).let(::b64)
    fun codeChallenge(verifier: String): String = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    fun form(vararg pairs: Pair<String, String?>): String =
        pairs.filter { it.second != null }.joinToString("&") { "${enc(it.first)}=${enc(it.second!!)}" }

    fun authorizeUrl(endpoint: String, clientId: String, challenge: String, state: String, resource: String, scope: String?): String {
        val q = form(
            "response_type" to "code",
            "client_id" to clientId,
            "redirect_uri" to REDIRECT_URI,
            "code_challenge" to challenge,
            "code_challenge_method" to "S256",
            "state" to state,
            "resource" to resource,
            "scope" to scope?.takeIf { it.isNotBlank() },
        )
        return endpoint + (if ('?' in endpoint) "&" else "?") + q
    }

    fun codeExchangeForm(code: String, verifier: String, client: Client, resource: String): String = form(
        "grant_type" to "authorization_code", "code" to code, "redirect_uri" to REDIRECT_URI,
        "client_id" to client.clientId, "client_secret" to client.clientSecret, "code_verifier" to verifier, "resource" to resource,
    )

    fun refreshForm(refreshToken: String, client: Client, resource: String): String = form(
        "grant_type" to "refresh_token", "refresh_token" to refreshToken,
        "client_id" to client.clientId, "client_secret" to client.clientSecret, "resource" to resource,
    )

    fun parseTokens(body: String, now: Long = System.currentTimeMillis()): Tokens {
        val o = json.parseToJsonElement(body).jsonObject
        o.str("error")?.let { error(o.str("error_description") ?: it) }
        return Tokens(
            accessToken = o.str("access_token") ?: error("No access token in the answer"),
            refreshToken = o.str("refresh_token"),
            expiresAt = o["expires_in"]?.jsonPrimitive?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }?.let { now + it * 1000 },
            scope = o.str("scope"),
        )
    }
}
