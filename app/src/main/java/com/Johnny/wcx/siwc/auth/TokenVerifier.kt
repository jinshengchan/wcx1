package com.Johnny.wcx.siwc.auth

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

internal fun JsonObject.text(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.required(key: String) = text(key)?.takeIf { it.isNotBlank() } ?: error("missing field")
private fun JsonObject.time(key: String) = getValue(key).jsonPrimitive.long
private fun String.scopes() = split(' ').filter(String::isNotBlank).toSet()
private fun decode(value: String): ByteArray {
    val bytes = Base64.getUrlDecoder().decode(value)
    require(base64url(bytes) == value)
    return bytes
}
private fun decodeJson(value: String) = Json.parseToJsonElement(String(decode(value), Charsets.UTF_8)).jsonObject

/** Only trusts the issuer's pinned JWKS, never keys or URLs supplied by a JWT itself. */
internal class TokenVerifier(private val jwks: JsonObject, private val now: Long) {
    private fun verifyIdentity(
        jwt: String, client: String, nonce: String, access: String, refreshing: Boolean,
    ): Pair<String, String?> {
        val parts = jwt.split('.')
        require(parts.size == 3)
        val header = decodeJson(parts[0])
        require(header.required("alg") == "RS256" && "crit" !in header && "b64" !in header)
        val kid = header.required("kid")
        val jwk = jwks.getValue("keys").jsonArray.map { it.jsonObject }.single { it.text("kid") == kid }
        require(jwk.required("kty") == "RSA")
        require("use" !in jwk || jwk.required("use") == "sig")
        require("alg" !in jwk || jwk.required("alg") == "RS256")
        val n = BigInteger(1, decode(jwk.required("n")))
        val e = BigInteger(1, decode(jwk.required("e")))
        require(n.bitLength() in 2048..8192 && e >= BigInteger.valueOf(3) && e.testBit(0))
        val key = KeyFactory.getInstance("RSA").generatePublic(RSAPublicKeySpec(n, e))
        val signature = Signature.getInstance("SHA256withRSA")
        signature.initVerify(key)
        signature.update(jwt.substringBeforeLast('.').toByteArray(Charsets.US_ASCII))
        require(signature.verify(decode(parts[2])))
        val id = decodeJson(parts[1])
        require(id.required("iss") == ISSUER)
        val aud = id["aud"]
        // No other client is a trusted audience of this installation.
        require(aud == JsonPrimitive(client) || aud == JsonArray(listOf(JsonPrimitive(client))))
        require("azp" !in id || id.required("azp") == client)
        if (!refreshing || "nonce" in id) require(id.required("nonce") == nonce)
        require(id.time("exp") > now && id.time("iat") <= now + 60)
        require("nbf" !in id || id.time("nbf") <= now + 60)
        if ("at_hash" in id) {
            val digest = MessageDigest.getInstance("SHA-256").digest(access.toByteArray(Charsets.US_ASCII))
            require(id.required("at_hash") == base64url(digest.copyOf(16)))
        }
        val email = id.text("email")
        val label = if (id["email_verified"] == JsonPrimitive(true) && email != null &&
            email.matches(Regex("[A-Za-z0-9][^@]*@[A-Za-z0-9][^@]*"))
        ) "${email.first()}***@${email.substringAfter('@').first()}***" else null
        return id.required("sub") to label
    }

    fun validate(
        body: JsonObject, client: String, nonce: String, selected: Registration?, refreshing: Boolean,
    ): Registration {
        val previous = if (refreshing) checkNotNull(selected?.tokens) else null
        require(selected == null || selected.client == client)
        val access = body.text("access_token").orEmpty()
        require(access.all { it.code in 33..126 })
        if (access.isNotEmpty()) require(body.required("token_type").equals("Bearer", ignoreCase = true))
        val id = body.text("id_token")
        val (subject, label) = if (id == null && "id_token" !in body && refreshing) {
            checkNotNull(selected).subject to selected.maskedEmail
        } else {
            verifyIdentity(checkNotNull(id), client, nonce, access, refreshing)
        }
        require(selected == null || selected.subject == subject)
        val scopes = if ("scope" !in body) previous?.scopes.orEmpty() else body.required("scope").scopes()
        if (scopes.isNotEmpty()) require("openid" in scopes)
        if (previous != null) require(previous.scopes.containsAll(scopes))
        val refresh = body.text("refresh_token")?.takeIf(String::isNotBlank)
        if (refreshing) require(refresh != null && refresh != previous?.refresh)
        var expires = now
        if (DIRECT in scopes && "resource.invoke" in scopes) {
            if ("offline_access" in scopes) require(refresh != null)
            val lifetime = body.time("expires_in")
            require(lifetime in 1L..86400L)
            // Only accept the direct resource in the *token endpoint* grant. The callback scope
            // and the ID token alone confer no inference permission. Auth metadata stays opaque.
            val parts = access.split('.')
            require(parts.size == 3 && parts.all { it.isNotEmpty() })
            val claims = decodeJson(parts[1])
            require(claims.required("iss") == ISSUER && claims.required("aud") == RESOURCE)
            require(claims.required("client_id") == client && claims.required("sub").isNotBlank())
            require(claims.required("scope").scopes() == scopes)
            require(claims.time("nbf") <= now + 60 && claims.time("iat") <= now + 60)
            expires = minOf(now + lifetime, claims.time("exp"))
            require(expires > now)
        }
        val verified = Tokens(access, refresh, id ?: checkNotNull(previous).identity, scopes, expires, nonce)
        return Registration(client, subject, verified, selected?.revision.orEmpty(), label)
    }
}
