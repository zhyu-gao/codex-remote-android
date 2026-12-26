package com.codex.remote.crypto

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.AlgorithmParameters
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.spec.ECFieldFp
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.EllipticCurve
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.security.spec.ECPrivateKeySpec as JECPrivateKeySpec
import java.security.spec.ECPublicKeySpec as JECPublicKeySpec
import java.security.KeyFactory as JKeyFactory
import kotlinx.serialization.json.*

object B64 {
    fun encode(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    fun decode(s: String): ByteArray = Base64.getUrlDecoder().decode(s)
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

object HexUtil {
    fun decode(hex: String): ByteArray {
        val s = hex.trim()
        require(s.length % 2 == 0) { "Invalid hex length" }
        return ByteArray(s.length / 2) { i -> s.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }
}

/**
 * Pure JCE implementation compatible with web/src/remote/crypto.mjs:
 * - P-256 ECDH (uncompressed 65-byte raw public keys, 32-byte X-coordinate shared secret)
 * - HKDF-SHA-256 (salt = decode(salt), info = JSON.stringify(['codex-remote/2',deviceId,peer,nonce,dir]))
 * - AES-256-GCM (12-byte IV with BigEndian seq at bytes 4..12, tag appended, seq starts at 1)
 */
object E2ECrypto {
    private val p = BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF", 16)
    private val a = BigInteger("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFC", 16)
    private val b = BigInteger("5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B", 16)
    private val gx = BigInteger("6B17D1F2E12C4247F8BCE6E563A440F277037D812DEB33A0F4A13945D898C296", 16)
    private val gy = BigInteger("4FE342E2FE1A7F9B8EE7EB4A7C0F9E162BCE33576B315ECECBB6406837BF51F5", 16)
    private val n = BigInteger("FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551", 16)

    val ecSpec: ECParameterSpec by lazy {
        val curve = EllipticCurve(ECFieldFp(p), a, b)
        ECParameterSpec(curve, ECPoint(gx, gy), n, 1)
    }

    private val random = SecureRandom()
    private const val ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ"

    fun randomKey(): String = B64.encode(ByteArray(32).also { random.nextBytes(it) })

    class Ephemeral internal constructor(
        internal val privateBytes: ByteArray,
        val publicKeyB64: String,
        private val rawPublic: ByteArray,
    ) {
        fun agree(peerRawBase64Url: String): ByteArray {
            require(peerRawBase64Url.length == 87) { "无效的连接公钥" }
            val peerBytes = B64.decode(peerRawBase64Url)
            return E2ECrypto.computeShared(privateBytes, peerBytes)
        }
    }

    fun ephemeral(): Ephemeral {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ecSpec)
        val kp = kpg.generateKeyPair()
        val priv = kp.private as java.security.interfaces.ECPrivateKey
        val pub = kp.public as java.security.interfaces.ECPublicKey
        val privBytes = toFixed32(priv.s)
        val pubRaw = encodePoint(pub.w)
        return Ephemeral(privBytes, B64.encode(pubRaw), pubRaw)
    }

    fun ephemeralFromPrivate(privBytes: ByteArray): Ephemeral {
        require(privBytes.size == 32) { "private scalar must be 32 bytes" }
        val pubBytes = scalarMultiplyBase(BigInteger(1, privBytes))
        val pubB64 = B64.encode(pubBytes)
        return Ephemeral(privBytes.copyOf(), pubB64, pubBytes)
    }

    internal fun computeShared(privateBytes: ByteArray, peerUncompressed: ByteArray): ByteArray {
        require(peerUncompressed.size == 65 && (peerUncompressed[0].toInt() and 0xff) == 4) { "无效的连接公钥长度" }
        val x = BigInteger(1, peerUncompressed.copyOfRange(1, 33))
        val y = BigInteger(1, peerUncompressed.copyOfRange(33, 65))
        require(x.signum() >= 0 && x < p && y.signum() >= 0 && y < p) { "公钥坐标越界" }
        val lhs = y.modPow(BigInteger.valueOf(2), p)
        val rhs = (x.modPow(BigInteger.valueOf(3), p).add(a.multiply(x)).add(b)).mod(p)
        require(lhs == rhs) { "公钥不在 P-256 曲线上" }

        val kf = KeyFactory.getInstance("EC")
        val priv: PrivateKey = kf.generatePrivate(JECPrivateKeySpec(BigInteger(1, privateBytes), ecSpec))
        val pub: PublicKey = kf.generatePublic(JECPublicKeySpec(ECPoint(x, y), ecSpec))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(priv)
        ka.doPhase(pub, true)
        val secret = ka.generateSecret()
        return leftPadTo(secret, 32)
    }

    private fun encodePoint(w: ECPoint): ByteArray {
        val out = ByteArray(65)
        out[0] = 4
        toFixed32(w.affineX).copyInto(out, 1)
        toFixed32(w.affineY).copyInto(out, 33)
        return out
    }

    private fun toFixed32(v: BigInteger): ByteArray = leftPadTo(v.toByteArray().let {
        if (it.size > 32 && it[0] == 0.toByte()) it.copyOfRange(it.size - 32, it.size) else it
    }, 32)

    private fun leftPadTo(src: ByteArray, size: Int): ByteArray {
        if (src.size == size) return src
        val out = ByteArray(size)
        if (src.size > size) System.arraycopy(src, src.size - size, out, 0, size)
        else System.arraycopy(src, 0, out, size - src.size, src.size)
        return out
    }

    // Simple double-and-add on P-256 for deterministic test vector private scalars
    private fun pointAdd(p1: Pair<BigInteger, BigInteger>?, p2: Pair<BigInteger, BigInteger>?): Pair<BigInteger, BigInteger>? {
        if (p1 == null) return p2
        if (p2 == null) return p1
        val (x1, y1) = p1
        val (x2, y2) = p2
        if (x1 == x2) {
            if ((y1 + y2).mod(p) == BigInteger.ZERO) return null
            val slope = ((BigInteger.valueOf(3) * x1 * x1 + a).multiply(y1.shiftLeft(1).modInverse(p))).mod(p)
            val x3 = (slope * slope - x1 - x2).mod(p)
            val y3 = (slope * (x1 - x3) - y1).mod(p)
            return x3 to y3
        } else {
            val slope = ((y2 - y1).multiply((x2 - x1).modInverse(p))).mod(p)
            val x3 = (slope * slope - x1 - x2).mod(p)
            val y3 = (slope * (x1 - x3) - y1).mod(p)
            return x3 to y3
        }
    }

    private fun scalarMultiplyBase(k: BigInteger): ByteArray {
        var result: Pair<BigInteger, BigInteger>? = null
        var addend: Pair<BigInteger, BigInteger>? = gx to gy
        var kk = k
        while (kk > BigInteger.ZERO) {
            if (kk.testBit(0)) result = pointAdd(result, addend)
            addend = pointAdd(addend, addend)
            kk = kk.shiftRight(1)
        }
        val pt = result ?: error("Invalid scalar")
        return encodePoint(ECPoint(pt.first, pt.second))
    }

    private fun hkdfKey(ikm: ByteArray, saltB64: String, info: ByteArray): ByteArray {
        val salt = B64.decode(saltB64)
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(salt, "HmacSHA256"))
        val prk = mac.doFinal(ikm)
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        return mac.doFinal(info + byteArrayOf(1)).copyOf(32)
    }

    fun hkdfDirectionKey(ikm: ByteArray, deviceId: String, peer: String, nonce: String, salt: String, direction: String): ByteArray {
        val infoStr = "[\"codex-remote/2\",${jsonString(deviceId)},${jsonString(peer)},${jsonString(nonce)},${jsonString(direction)}]"
        return hkdfKey(ikm, salt, infoStr.toByteArray(Charsets.UTF_8))
    }

    private fun jsonString(s: String): String {
        val sb = StringBuilder("\"")
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 32) sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append("\"")
        return sb.toString()
    }

    private fun ivFor(seq: Long): ByteArray = ByteBuffer.allocate(12).putInt(0).putLong(seq).array()

    private fun aesGcm(key: ByteArray, seq: Long, data: ByteArray, encrypt: Boolean): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, ivFor(seq)))
        return cipher.doFinal(data)
    }

    class Channel internal constructor(
        private val outboundKey: ByteArray,
        private val inboundKey: ByteArray,
        private val peer: String,
    ) {
        private val mutex = Mutex()
        private var sent = 0L
        private var received = 0L

        suspend fun seal(data: JsonObject): JsonObject = mutex.withLock {
            sent += 1
            val plain = kotlinx.serialization.json.Json.encodeToString(JsonObject.serializer(), data).toByteArray(Charsets.UTF_8)
            val enc = aesGcm(outboundKey, sent, plain, true)
            buildJsonObject {
                put("type", "box")
                put("peer", peer)
                put("seq", sent)
                put("body", B64.encode(enc))
            }
        }

        suspend fun open(frame: JsonObject): JsonObject = mutex.withLock {
            val type = (frame["type"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            val fPeer = (frame["peer"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            val seq = runCatching { (frame["seq"] as? kotlinx.serialization.json.JsonPrimitive)?.long }.getOrNull()
            val bodyB64 = (frame["body"] as? kotlinx.serialization.json.JsonPrimitive)?.content
            if (type != "box" || fPeer != peer || seq == null || seq != received + 1 || bodyB64 == null) {
                throw IllegalStateException("消息顺序异常")
            }
            val plain = aesGcm(inboundKey, seq, B64.decode(bodyB64), false)
            val parsed = kotlinx.serialization.json.Json.parseToJsonElement(String(plain, Charsets.UTF_8)) as JsonObject
            received += 1
            parsed
        }

        fun sealWithSeqForTest(seq: Long, data: JsonObject): ByteArray {
            val plain = kotlinx.serialization.json.Json.encodeToString(JsonObject.serializer(), data).toByteArray(Charsets.UTF_8)
            return aesGcm(outboundKey, seq, plain, true)
        }
    }

    suspend fun channel(ikm: ByteArray, deviceId: String, peer: String, nonce: String, salt: String, side: String): Channel {
        val agentKey = hkdfDirectionKey(ikm, deviceId, peer, nonce, salt, "agent")
        val phoneKey = hkdfDirectionKey(ikm, deviceId, peer, nonce, salt, "phone")
        return if (side == "agent") Channel(agentKey, phoneKey, peer) else Channel(phoneKey, agentKey, peer)
    }
}
