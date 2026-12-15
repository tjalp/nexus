package net.tjalp.nexus.transfer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TransferTokenSignerTest {

    private val signer = TransferTokenSigner("super-secret-test-key")

    private fun sampleToken(
        now: Long = 1_000_000L,
        ttl: Long = 15_000L
    ) = TransferToken(
        transferId = "transfer-123",
        playerId = "00000000-0000-0000-0000-000000000001",
        fromServerId = "lobby",
        toServerId = "survival",
        issuedAtMillis = now,
        expiresAtMillis = now + ttl
    )

    @Test
    fun `valid token encodes and decodes`() {
        val token = sampleToken()
        val bytes = signer.encode(token)
        val decoded = signer.decode(
            cookieBytes = bytes,
            expectedPlayerId = token.playerId,
            expectedToServerId = "survival",
            nowMillis = 1_005_000L
        )

        assertNotNull(decoded)
        assertEquals(token, decoded)
    }

    @Test
    fun `expired token is rejected`() {
        val token = sampleToken(now = 1_000_000L, ttl = 5_000L)
        val bytes = signer.encode(token)
        val decoded = signer.decode(
            cookieBytes = bytes,
            expectedPlayerId = token.playerId,
            expectedToServerId = "survival",
            nowMillis = 1_005_001L
        )

        assertNull(decoded)
    }

    @Test
    fun `wrong target server or player is rejected`() {
        val token = sampleToken()
        val bytes = signer.encode(token)

        assertNull(signer.decode(bytes, token.playerId, "creative", nowMillis = 1_001_000L))
        assertNull(signer.decode(bytes, "00000000-0000-0000-0000-000000000002", "survival", nowMillis = 1_001_000L))
    }

    @Test
    fun `tampered payload or signature is rejected`() {
        val token = sampleToken()
        val bytes = signer.encode(token)
        val tampered = bytes.copyOf()
        tampered[0] = if (tampered[0] == 'a'.code.toByte()) 'b'.code.toByte() else 'a'.code.toByte()

        assertNull(signer.decode(tampered, token.playerId, "survival", nowMillis = 1_001_000L))
        assertNull(signer.decode(null, token.playerId, "survival", nowMillis = 1_001_000L))
        assertNull(signer.decode(byteArrayOf(), token.playerId, "survival", nowMillis = 1_001_000L))
    }

    @Test
    fun `future issued token beyond clock skew is rejected`() {
        val token = sampleToken(now = 2_000_000L)
        val bytes = signer.encode(token)

        assertNull(signer.decode(bytes, token.playerId, "survival", nowMillis = 1_990_000L))
    }
}
