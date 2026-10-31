package be.mazipro.janaza

import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.util.Base64URL
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import com.sun.net.httpserver.HttpServer
import tools.jackson.databind.json.JsonMapper
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.cert.CertificateFactory
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.util.Base64
import java.util.Date

/**
 * A fake Firebase project for the tests (StageKamp ADR 0006). ID tokens are signed with the test-only key of
 * src/test/resources/firebase, whose certificate a local HTTP server publishes in Google's X.509 key list format.
 * The backend under test downloads that list like Google's, so the tests exercise the real signature and claim checks.
 */
object TestFirebase {
    const val PROJECT_ID = "janaza-test"
    const val ISSUER = "https://securetoken.google.com/$PROJECT_ID"
    const val KEY_ID = "test-only-key-1"

    /** The test-only certificate, as Google lists them: a PEM block. */
    val certificatePem: String = pemBlock("firebase/test-only-certificate.pem")

    val privateKey: RSAPrivateKey =
        KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der(pemBlock("firebase/test-only-private-key.pem"))))
            as RSAPrivateKey

    val publicKey: RSAPublicKey =
        CertificateFactory.getInstance("X.509").generateCertificate(certificatePem.byteInputStream()).publicKey as RSAPublicKey

    /** Another key, unknown to Firebase: what an attacker would sign with. */
    val otherKey: RSAPrivateKey by lazy {
        KeyPairGenerator
            .getInstance("RSA")
            .apply { initialize(2048) }
            .generateKeyPair()
            .private as RSAPrivateKey
    }

    /** Google's format: a JSON object of key IDs to PEM certificates. */
    fun keyList(keyIds: List<String> = listOf(KEY_ID)): String =
        JsonMapper.builder().build().writeValueAsString(keyIds.associateWith { certificatePem })

    /** Serves [keyList] with Google's Cache-Control header, on a random port, for the whole test run. */
    private val server: HttpServer by lazy {
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/certs") { exchange ->
                val body = keyList().toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json; charset=UTF-8")
                exchange.responseHeaders.add("Cache-Control", "public, max-age=19800, must-revalidate, no-transform")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            start()
        }
    }

    /** URL of the key list, for FIREBASE_PUBLIC_KEYS_URL. */
    val keysUrl: String get() = "http://127.0.0.1:${server.address.port}/certs"

    /** The PEM block of a resource, without the warning above it. */
    private fun pemBlock(resource: String): String {
        val text = checkNotNull(javaClass.classLoader.getResource(resource)) { resource }.readText()
        return text.substring(text.indexOf("-----BEGIN"))
    }

    private fun der(pem: String): ByteArray =
        Base64.getMimeDecoder().decode(pem.lines().filterNot { it.startsWith("-----") }.joinToString(""))
}

/**
 * A Firebase ID token, valid at [TEST_NOW] with the defaults: changing one property breaks one rule. It carries the claims
 * of a real Google sign-in, e-mail address and name included, which the backend must neither store nor log.
 */
data class TestIdToken(
    val uid: String = "test-uid-fictif",
    val issuedAt: Instant = TEST_NOW.minusSeconds(60),
    val expiresAt: Instant = issuedAt.plusSeconds(3600),
    val authTime: Instant? = issuedAt.minusSeconds(600),
    val audiences: List<String> = listOf(TestFirebase.PROJECT_ID),
    val issuer: String = TestFirebase.ISSUER,
    val keyId: String? = TestFirebase.KEY_ID,
    val signingKey: RSAPrivateKey = TestFirebase.privateKey,
    val algorithm: JWSAlgorithm = JWSAlgorithm.RS256,
    val type: JOSEObjectType? = JOSEObjectType.JWT,
    val signInProvider: String = "google.com",
    /** Claims to leave out. */
    val without: Set<String> = emptySet(),
    /** Custom claims to add, such as a role that the backend must ignore (ADR 0003, point 3). */
    val extraClaims: Map<String, Any> = emptyMap(),
) {
    fun claims(): JWTClaimsSet =
        JWTClaimsSet
            .Builder()
            .issuer(issuer)
            .audience(audiences)
            .subject(uid)
            .issueTime(Date.from(issuedAt))
            .expirationTime(Date.from(expiresAt))
            .apply { authTime?.let { claim("auth_time", it.epochSecond) } }
            .claim("user_id", uid)
            .claim("name", NAME)
            .claim("email", EMAIL)
            .claim("email_verified", true)
            .claim("firebase", mapOf("identities" to mapOf("email" to listOf(EMAIL)), "sign_in_provider" to signInProvider))
            .apply { extraClaims.forEach { (name, value) -> claim(name, value) } }
            // A null claim is left out of the token.
            .apply { without.forEach { claim(it, null) } }
            .build()

    /** Signed with RS256 by default, as Firebase does. */
    fun signed(): String = SignedJWT(header(algorithm), claims()).apply { sign(RSASSASigner(signingKey)) }.serialize()

    /** Unsecured: `alg: none` and no signature. */
    fun unsigned(): String {
        val header = """{"alg":"none","kid":"$keyId","typ":"JWT"}"""
        return "${Base64URL.encode(header)}.${Base64URL.encode(claims().toString())}."
    }

    /** HS256 with the public key as the secret: the algorithm confusion attack. */
    fun signedWithPublicKeyAsHmacSecret(): String =
        SignedJWT(header(JWSAlgorithm.HS256), claims()).apply { sign(MACSigner(TestFirebase.publicKey.encoded)) }.serialize()

    /** Signed, then with one character of the signature changed. */
    fun withAlteredSignature(): String {
        val token = signed()
        val index = token.lastIndexOf('.') + 10
        val altered = if (token[index] == 'A') 'B' else 'A'
        return token.substring(0, index) + altered + token.substring(index + 1)
    }

    private fun header(algorithm: JWSAlgorithm): JWSHeader =
        JWSHeader
            .Builder(algorithm)
            .type(type)
            .keyID(keyId)
            .build()

    /** The Authorization header that carries this token, signed. */
    fun bearer(): String = "Bearer ${signed()}"

    companion object {
        const val NAME = "Fictif Testeur"
        const val EMAIL = "fictif.testeur@example.test"
    }
}
