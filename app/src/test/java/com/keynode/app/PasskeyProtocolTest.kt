package com.keynode.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.MessageDigest
import java.util.Base64

class PasskeyProtocolTest {
    private val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { it.toByte() })

    @Test fun rpIdIsCanonicalizedWithIdn() {
        assertEquals("xn--e1afmkfd.xn--p1ai", PasskeyProtocol.normalizeRpId("пример.рф."))
        assertEquals("example.com", PasskeyProtocol.normalizeRpId("EXAMPLE.COM"))
    }

    @Test fun rejectsLocalhostAndIpAddressAsRpId() {
        assertThrows(IllegalArgumentException::class.java) { PasskeyProtocol.normalizeRpId("localhost") }
        assertThrows(IllegalArgumentException::class.java) { PasskeyProtocol.normalizeRpId("127.0.0.1") }
    }

    @Test fun createOptionsRequireEs256AndPlatformAttestation() {
        val base = """{"rp":{"id":"example.com"},"user":{"id":"dXNlcg","name":"u"},"challenge":"$challenge","pubKeyCredParams":[{"type":"public-key","alg":-7}]}"""
        assertEquals("example.com", PasskeyProtocol.parseCreateOptions(base).rpId)
        assertThrows(IllegalArgumentException::class.java) {
            PasskeyProtocol.parseCreateOptions(base.replace("-7", "-257"))
        }
        assertThrows(IllegalArgumentException::class.java) {
            PasskeyProtocol.parseCreateOptions(base.replace("\"pubKeyCredParams\"", "\"attestation\":\"direct\",\"pubKeyCredParams\""))
        }
    }

    @Test fun emptyAllowCredentialsMeansDiscoverableLookup() {
        val json = """{"rpId":"example.com","challenge":"$challenge","allowCredentials":[],"userVerification":"required"}"""
        val options = PasskeyProtocol.parseGetOptions(json)
        assertTrue(options.allowedCredentialIds.isEmpty())
        assertEquals("required", options.userVerification)
    }

    @Test fun assertionSignatureVerifiesAndHasUserVerificationFlag() {
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val keyPair = generator.generateKeyPair()
        val credentialId = ByteArray(32) { (it + 1).toByte() }
        val credential = PasskeyCredential(
            id = "test-id", rpId = "example.com",
            credentialId = PasskeyProtocol.encodeBase64Url(credentialId),
            userHandle = "dXNlcg", userName = "user", displayName = "User",
            privateKeyPkcs8 = keyPair.private.encoded,
            publicKeySpki = keyPair.public.encoded
        )
        val options = PasskeyProtocol.GetOptions("example.com", challenge, emptySet(), "required")
        val response = JSONObject(PasskeyProtocol.assertionResponse(credential, options, "android:apk-key-hash:test", 1))
        val payload = response.getJSONObject("response")
        val authData = PasskeyProtocol.decodeBase64Url(payload.getString("authenticatorData"))
        assertEquals(37, authData.size)
        assertEquals(5, authData[32].toInt() and 0xff) // UP + UV
        assertTrue(authData.copyOfRange(33, 37).contentEquals(byteArrayOf(0, 0, 0, 1)))
        val clientData = PasskeyProtocol.decodeBase64Url(payload.getString("clientDataJSON"))
        val clientJson = JSONObject(clientData.toString(Charsets.UTF_8))
        assertEquals("webauthn.get", clientJson.getString("type"))
        assertEquals("android:apk-key-hash:test", clientJson.getString("origin"))
        val clientHash = MessageDigest.getInstance("SHA-256").digest(clientData)
        val verifier = Signature.getInstance("SHA256withECDSA").apply {
            initVerify(keyPair.public)
            update(authData + clientHash)
        }
        assertTrue(verifier.verify(PasskeyProtocol.decodeBase64Url(payload.getString("signature"))))
    }
}
