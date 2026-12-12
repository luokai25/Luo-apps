package com.luo.apps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.Base64

class LuoShareInvitationTest {
    private val now = 1_800_000_000L
    private val lanCheck: (InetAddress) -> Boolean = { true }

    private fun validInvitation() = LuoShareInvitation(
        sessionId = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16) { it.toByte() }),
        secret = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { (it + 1).toByte() }),
        endpoints = listOf(LuoShareEndpoint("192.168.1.20", 43821)),
        certificateSha256 = "a".repeat(64),
        expiresAtEpochSeconds = now + 90,
        capabilities = listOf("stream-v1", "sha256")
    )

    @Test fun encodesAndDecodesAValidShortLivedInvitation() {
        val original = validInvitation()
        val encoded = original.encode(now, lanCheck)
        val decoded = LuoShareInvitation.decode(encoded, now, lanCheck)
        assertEquals(original, decoded)
        assertTrue(encoded.toByteArray(Charsets.UTF_8).size <= LuoShareInvitation.MAX_PAYLOAD_BYTES)
    }

    @Test fun rejectsDuplicateRootKeys() {
        val encoded = validInvitation().encode(now, lanCheck)
        val duplicate = encoded.replaceFirst(""" "v":1 """.trim(), """ "v":1,"v":1 """.trim())
        assertThrows(IllegalArgumentException::class.java) {
            LuoShareInvitation.decode(duplicate, now, lanCheck)
        }
    }

    @Test fun acceptsEndpointObjectWithAddressAsLastField() {
        val encoded = validInvitation().encode(now, lanCheck)
        val reordered = encoded.replace(
            """{"address":"192.168.1.20","port":43821}""",
            """{"port":43821,"address":"192.168.1.20"}"""
        )
        assertEquals(validInvitation(), LuoShareInvitation.decode(reordered, now, lanCheck))
    }

    @Test fun rejectsDuplicateNestedEndpointKeys() {
        val encoded = validInvitation().encode(now, lanCheck)
        val duplicate = encoded.replaceFirst(
            """"address":"192.168.1.20"""",
            """"address":"192.168.1.20","address":"10.0.0.8""""
        )
        assertThrows(IllegalArgumentException::class.java) {
            LuoShareInvitation.decode(duplicate, now, lanCheck)
        }
    }

    @Test fun rejectsEscapedDuplicateNestedKeysAfterJsonDecoding() {
        val encoded = validInvitation().encode(now, lanCheck)
        val duplicate = encoded.replaceFirst(
            """"address":"192.168.1.20"""",
            """"address":"192.168.1.20","add\u0072ess":"10.0.0.8""""
        )
        assertThrows(IllegalArgumentException::class.java) {
            LuoShareInvitation.decode(duplicate, now, lanCheck)
        }
    }

    @Test fun rejectsExpiredAndOverlongInvitations() {
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().copy(expiresAtEpochSeconds = now).validate(now, lanCheck)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().copy(expiresAtEpochSeconds = now + 121).validate(now, lanCheck)
        }
    }

    @Test fun rejectsNonLanAndOffNetworkEndpoints() {
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().copy(endpoints = listOf(LuoShareEndpoint("8.8.8.8", 443))).validate(now, lanCheck)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().validate(now) { false }
        }
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().copy(endpoints = listOf(LuoShareEndpoint("127.0.0.1", 43821))).validate(now, lanCheck)
        }
    }

    @Test fun rejectsMalformedSecretsAndUnexpectedFields() {
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().copy(secret = "not-a-secret").validate(now, lanCheck)
        }
        val encoded = validInvitation().encode(now, lanCheck).dropLast(1) + ""","extra":true}"""
        assertThrows(IllegalArgumentException::class.java) {
            LuoShareInvitation.decode(encoded, now, lanCheck)
        }
    }

    @Test fun rejectsIpv4LinkLocalButAcceptsRfc1918Addresses() {
        validInvitation().copy(
            endpoints = listOf(LuoShareEndpoint("169.254.10.20", 43821))
        ).also { invitation ->
            assertThrows(IllegalArgumentException::class.java) {
                invitation.validate(now, lanCheck)
            }
        }

        validInvitation().copy(
            endpoints = listOf(LuoShareEndpoint("192.168.1.20", 43821))
        ).validate(now, lanCheck)
    }

    @Test fun rejectsUnscopedIpv6LinkLocalButAcceptsUniqueLocalIpv6() {
        val uniqueLocal = validInvitation().copy(
            endpoints = listOf(LuoShareEndpoint("fd12:3456:789a::2", 43821))
        )
        uniqueLocal.validate(now, lanCheck)

        val linkLocal = validInvitation().copy(
            endpoints = listOf(LuoShareEndpoint("fe80::2", 43821))
        )
        assertThrows(IllegalArgumentException::class.java) {
            linkLocal.validate(now, lanCheck)
        }
    }

    @Test fun rejectsDuplicateEndpointsAfterAddressNormalization() {
        val duplicateIpv6 = validInvitation().copy(
            endpoints = listOf(
                LuoShareEndpoint("fd12:3456:789a::2", 43821),
                LuoShareEndpoint("fd12:3456:789a:0:0:0:0:2", 43821)
            )
        )
        assertThrows(IllegalArgumentException::class.java) {
            duplicateIpv6.validate(now, lanCheck)
        }

        // The same address on a different port is a distinct connection candidate.
        validInvitation().copy(
            endpoints = listOf(
                LuoShareEndpoint("192.168.1.20", 43821),
                LuoShareEndpoint("192.168.1.20", 43822)
            )
        ).validate(now, lanCheck)
    }

    @Test fun rejectsInvalidPortsAndNonCanonicalIpv4() {
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().copy(endpoints = listOf(LuoShareEndpoint("192.168.1.20", 0))).validate(now, lanCheck)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().copy(endpoints = listOf(LuoShareEndpoint("192.168.001.20", 43821))).validate(now, lanCheck)
        }
    }

    @Test fun rejectsNonAsciiDigitsInIpv4Endpoints() {
        val invalid = validInvitation().copy(
            endpoints = listOf(LuoShareEndpoint("١٩٢.١٦٨.١.٢٠", 43821))
        )
        assertThrows(IllegalArgumentException::class.java) {
            invalid.validate(now, lanCheck)
        }
        assertThrows(IllegalArgumentException::class.java) {
            invalid.encode(now, lanCheck)
        }
        val malformedQrPayload = validInvitation().encode(now, lanCheck)
            .replace("192.168.1.20", "١٩٢.١٦٨.١.٢٠")
        assertThrows(IllegalArgumentException::class.java) {
            LuoShareInvitation.decode(malformedQrPayload, now, lanCheck)
        }
    }

    @Test fun acceptsShortInvitationLifetimeNearLongMaximumWithoutOverflow() {
        val nearMaximumNow = Long.MAX_VALUE - 30L
        validInvitation().copy(expiresAtEpochSeconds = Long.MAX_VALUE)
            .validate(nearMaximumNow, lanCheck)
    }


    @Test fun rejectsInvalidInvitationsBeforeEncodingQrPayload() {
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().copy(secret = "invalid").encode(now, lanCheck)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().copy(
                endpoints = listOf(LuoShareEndpoint("8.8.8.8", 443))
            ).encode(now, lanCheck)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().copy(expiresAtEpochSeconds = now).encode(now, lanCheck)
        }
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().encode(now) { false }
        }
        assertThrows(IllegalArgumentException::class.java) {
            validInvitation().copy(capabilities = listOf("sha256", "sha256")).encode(now, lanCheck)
        }
    }

}
