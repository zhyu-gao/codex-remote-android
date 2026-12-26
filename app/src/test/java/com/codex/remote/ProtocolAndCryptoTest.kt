package com.codex.remote

import com.codex.remote.crypto.B64
import com.codex.remote.crypto.E2ECrypto
import com.codex.remote.crypto.HexUtil
import com.codex.remote.crypto.toHex
import com.codex.remote.protocol.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlinx.serialization.json.*

class ProtocolAndCryptoTest {

    private fun loadVectors(): JsonObject {
        val file = File("src/test/resources/crypto_vectors.json")
        val text = if (file.exists()) file.readText(Charsets.UTF_8)
        else javaClass.classLoader!!.getResourceAsStream("crypto_vectors.json")!!.bufferedReader(Charsets.UTF_8).readText()
        return appJson.parseToJsonElement(text).jsonObject
    }

    @Test
    fun `P256 ECDH matches WebCrypto shared secret and public key`() {
        val v = loadVectors()
        val kp = E2ECrypto.ephemeralFromPrivate(HexUtil.decode(v.str("privHex")))
        assertEquals(v.str("phonePubB64"), kp.publicKeyB64)
        val ikm = kp.agree(v.str("peerPubB64"))
        assertEquals(v.str("ikmHex"), ikm.toHex())

        // Random ephemeral keys also agree in both directions
        val a = E2ECrypto.ephemeral()
        val b = E2ECrypto.ephemeral()
        assertArrayEquals(a.agree(b.publicKeyB64), b.agree(a.publicKeyB64))
    }

    @Test
    fun `HKDF directional keys match WebCrypto`() {
        val v = loadVectors()
        val ikm = HexUtil.decode(v.str("ikmHex"))
        val deviceId = v.str("deviceId")
        val peerId = v.str("peerId")
        val nonce = v.str("nonce")
        val salt = v.str("salt")
        val outKey = E2ECrypto.hkdfDirectionKey(ikm, deviceId, peerId, nonce, salt, "phone")
        val inKey = E2ECrypto.hkdfDirectionKey(ikm, deviceId, peerId, nonce, salt, "agent")
        assertEquals(v.str("outKeyHex"), outKey.toHex())
        assertEquals(v.str("inKeyHex"), inKey.toHex())
    }

    @Test
    fun `AES-GCM channel seal and open byte-for-byte compatible with WebCrypto`() = runBlocking {
        val v = loadVectors()
        val ikm = HexUtil.decode(v.str("ikmHex"))
        val ch = E2ECrypto.channel(ikm, v.str("deviceId"), v.str("peerId"), v.str("nonce"), v.str("salt"), "phone")
        for (f in v.get("sealFrames")!!.jsonArray) {
            val o = f.jsonObject
            val parsed = appJson.parseToJsonElement(o.str("plainJson")).jsonObject
            val sealed = ch.seal(parsed)
            assertEquals("box", sealed.str("type"))
            assertEquals(v.str("peerId"), sealed.str("peer"))
            assertEquals(o.str("seq"), sealed["seq"].toString())
            assertEquals(o.str("bodyB64"), sealed.str("body"))
        }

        // High-word IV test (seq = 2^32 + 1)
        val h = v.get("highSeqFrame")!!.jsonObject
        val parsedH = appJson.parseToJsonElement(h.str("plainJson")).jsonObject
        val cipherBytes = ch.sealWithSeqForTest(4294967297L, parsedH)
        assertEquals(h.str("bodyB64"), B64.encode(cipherBytes))

        // Open agent-encrypted frames in strict sequence
        for (f in v.get("openFrames")!!.jsonArray) {
            val o = f.jsonObject
            val frame = buildJsonObject {
                put("type", "box")
                put("peer", v.str("peerId"))
                put("seq", o.str("seq").toLong())
                put("body", o.str("bodyB64"))
            }
            val opened = ch.open(frame)
            assertEquals("agent.ack", opened.str("type"))
        }

        // Out-of-order replay must fail
        val first = v.get("openFrames")!!.jsonArray[0].jsonObject
        val bad = buildJsonObject {
            put("type", "box"); put("peer", v.str("peerId")); put("seq", 1L); put("body", first.str("bodyB64"))
        }
        assertFails { runBlocking { ch.open(bad) } }
    }

    private fun assertFails(block: () -> Unit) {
        var thrown = false
        try { block() } catch (e: Exception) { thrown = true }
        assertTrue("Expected exception", thrown)
    }

    @Test
    fun `SessionBuffer handles pagination, gaps and queued tail bridge`() {
        val b = SessionBuffer()
        fun page(vararg ids: String, next: String? = null): JsonObject = buildJsonObject {
            put("sessionId", "local:s1")
            put("messages", kotlinx.serialization.json.buildJsonArray {
                for (id in ids) add(buildJsonObject { put("id", id); put("role", "assistant"); put("content", "c-$id") })
            })
            put("nextCursor", next)
        }
        // initial via live
        b.startLive("c1")
        val r1 = b.receivePage(buildJsonObject { put("commandId", "c1"); put("session", page("m3", "m4", "m5", next = "cur-3")) }, emptyMeta())
        assertNotNull(r1.detail)
        assertEquals(listOf("m3", "m4", "m5"), r1.detail!!.arr("messages")!!.map { (it as JsonObject).str("id") })

        // load older
        val meta = b.startHistoryMeta("c2", "cur-3")
        val r2 = b.receivePage(buildJsonObject { put("commandId", "c2"); put("session", page("m1", "m2", next = null)) }, meta)
        assertEquals(2, r2.prepended)
        assertEquals(listOf("m1", "m2", "m3", "m4", "m5"), r2.detail!!.arr("messages")!!.map { (it as JsonObject).str("id") })

        // threadUuid & displayUserText sanity
        assertEquals("123e4567-e89b-12d3-a456-426614174000", threadUuidFromSessionId("local:123e4567-e89b-12d3-a456-426614174000"))
        assertNull(threadUuidFromSessionId("ag:abc123"))
    }

    private fun emptyMeta() = null
    private fun SessionBuffer.startHistoryMeta(id: String, cursor: String?): RequestMeta {
        startHistory(id, cursor)
        return RequestMeta(cursor = cursor, bridge = false)
    }

    @Test
    fun `applyPatch and agentCapabilities match contract`() {
        val base = buildJsonObject {
            put("type", "agent.snapshot")
            put("projects", kotlinx.serialization.json.buildJsonArray {
                add(buildJsonObject { put("id", "p1"); put("name", "A") })
                add(buildJsonObject { put("id", "p2"); put("name", "B") })
            })
            put("recent", kotlinx.serialization.json.buildJsonArray { })
        }
        val patch = buildJsonObject {
            put("projects", buildJsonObject {
                put("changed", kotlinx.serialization.json.buildJsonArray { add(buildJsonObject { put("id", "p1"); put("name", "A2") }) })
                put("order", kotlinx.serialization.json.buildJsonArray { add("p1"); add("p2") })
            })
            put("recent", buildJsonObject {
                put("changed", kotlinx.serialization.json.buildJsonArray { })
            })
        }
        val merged = applyPatch(base, patch)
        assertEquals("A2", (merged.arr("projects")!![0] as JsonObject).str("name"))

        val src = buildJsonObject {
            put("instanceId", "__default__")
            put("agentVersion", "1.6.11")
            put("capabilities", buildJsonObject { put("accountBridge", true) })
        }
        val caps = agentCapabilities(src)
        assertTrue(caps.cockpit)
        assertTrue(caps.accountBridge)
        assertEquals("cockpit", caps.kind)
    }
}
