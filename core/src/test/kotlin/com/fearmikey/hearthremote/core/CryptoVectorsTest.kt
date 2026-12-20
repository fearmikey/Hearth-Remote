package com.fearmikey.hearthremote.core

import com.fearmikey.hearthremote.core.crypto.ChaChaPoly
import com.fearmikey.hearthremote.core.crypto.Ed25519KeyPair
import com.fearmikey.hearthremote.core.crypto.Hkdf
import com.fearmikey.hearthremote.core.crypto.SessionCipher
import com.fearmikey.hearthremote.core.crypto.SrpClient
import com.fearmikey.hearthremote.core.crypto.hexToBytes
import com.fearmikey.hearthremote.core.crypto.toHex
import com.fearmikey.hearthremote.core.hap.HapCredentials
import com.fearmikey.hearthremote.core.hap.Tlv8
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

/** Golden values generated with pyatv's own SRP/HKDF/ChaCha stack (srptools 1.0.1, cryptography). */
class CryptoVectorsTest {
    @Test fun srpMatchesSrptools() {
        val c = SrpClient(password = "1111", privateA = BigInteger("2222222222222222222222222222222222222222222222222222222222222222", 16))
        assertEquals("81093727015ff43ece825f4417676f6b9296c8e61f98009a5c4d2045561198c92f0151afa817ca3737da3e71611a5f84d80074adae5c40c6565d99d030705f4daf4a08bed17de15b5f7109e1d431a599d2c305f0c305a1a4c87b9d95f981553a19cb21d461835a27f5e0455f1fe865633119ae86aca1db4ee95d6c411c8e84a23952b595f966ce4ef022ef2fe825caf91c456bc760aaa10c652f46f7eea471ae835b50c564219d57d1acdfb70fb59d55c0a6beb33672675cc1ba4fd88c9aa07e83d66fb9f19104fa251e3a6341f59103da79d27f4b9bdfcff286f9e3cb6ce50d8deff275640515e0b1c8cc9f2d78fae8239ade555f240f28942cb8fe8d319777cf1484d6e34930aaf699ff67e31530981488b05612178ab4954ae047ffde2ce9806f30f0b260225e5270449ea8614ba3b03dde9a452ce73d78c03656d66979b03152d56f77295e91a91921ac6add385bb2e7ee836171acb9058c1d6501509bfdff3c9d24bc4d6db18497ef66d7dbbbd6189f74f5ac4a83130659ee3e89f89dea", c.publicABytes.toHex())
        val m1 = c.processChallenge("a1b2c3d4e5f60718293a4b5c6d7e8f90".hexToBytes(), "8f1785a51989ca7334cdf80b3249ac5624c5d262764f73fc84a42287d0eb37da07431471bf8e5245e3b251c05b56b3f3d72d32fc60add696e2f2451653f5c56082cb26fbf7f5db9bf367066eb41574c819041e43a24f67abe1c8dab93d3906cf9cea0ea21563b726e29621c8a2acfd70a09240b4d95463f31887962f8d0700096bd2aeaa8040034f8ede645c8cc2532a5b90c54877c4df52ffe8545fbc71ce758a253ab629d2baf550f9d904489a53e663cbb901c436dff5501f8452764139258d5556d22c5b3c3ad0b385cfbfbd36cf5398224b0997b92da62601082aa89f838c11232668ad3500c67da10c46ced1b663da1969350b348263719822d461c334cd2e6056ce379702d37dd4edafdd807bbc25b282b81110df826f4912fff2e29c45845f5c0617ef092b9d5072f45b49c249b60accbc3fb88988fb7d998f677d60cebbc5a4039ae15d3f4951d4ffc5e6241119f60559bba042b33f87f9dfdd1893fab13a802654b2bde9ba6fa667f15196e5b2a9bb4f05e7c2738a79b2a0bd00c1".hexToBytes())
        assertEquals("b8356c5b99d029089987f0689ac32efeb1b0d43f2df7efd74c580124b04202a0a88e54215198e718b47885de436195692ee27ca6159949ca90454539d96e83f0", m1.toHex())
        assertEquals("a52482997533838b0115446748851675a07ba7247dd8c7d2896ce970bf8b5fd1622612c8c55a1d35eab8205fd2ac7793be4a4771e456c7036a23e4ad1710b159", c.sessionKey.toHex())
        assertTrue(c.verifyServerProof("0d31149995bb7d23303d955b8a452d1aa73dee2e2cf6b46ddb0629e657db949c7ff9efe9079dbfc4b9519dc20cee3a3f890b8a61c0805ea5f71180721de4f126".hexToBytes()))
    }

    @Test fun hkdfSha512() {
        val k = Hkdf.sha512(ByteArray(32) { it.toByte() }, "Pair-Verify-Encrypt-Salt", "Pair-Verify-Encrypt-Info")
        assertEquals("faf9f3558a8ed1e45219bd94fb6d27e5b43a1bc861157fc2a0d291d8e3df410a", k.toHex())
    }

    @Test fun chachaShortNonceIsLeftPadded() {
        val key = ByteArray(32) { it.toByte() }
        val ct = ChaChaPoly.seal(key, "PV-Msg02".toByteArray(), "hello hearth".toByteArray(), "aad".toByteArray())
        assertEquals("c8d7d32adca681d00c80533a4a786f84c710d5105aab1c46f249a26b", ct.toHex())
        assertEquals("hello hearth", String(ChaChaPoly.open(key, "PV-Msg02".toByteArray(), ct, "aad".toByteArray())))
    }

    @Test fun sessionCipherRoundTripBothStyles() {
        for (style in SessionCipher.NonceStyle.entries) {
            val a = ByteArray(32) { 1 }; val b = ByteArray(32) { 2 }
            val client = SessionCipher(a, b, style); val server = SessionCipher(b, a, style)
            repeat(3) { i ->
                val ct = client.encrypt("msg$i".toByteArray(), byteArrayOf(9))
                assertEquals("msg$i", String(server.decrypt(ct, byteArrayOf(9))))
            }
        }
    }

    @Test fun ed25519SignVerify() {
        val k = Ed25519KeyPair.generate()
        val sig = k.sign("x".toByteArray())
        assertTrue(Ed25519KeyPair.verify(k.publicKey, "x".toByteArray(), sig))
        assertFalse(Ed25519KeyPair.verify(k.publicKey, "y".toByteArray(), sig))
    }

    @Test fun tlv8SplitsAndJoinsLongValues() {
        val big = ByteArray(600) { it.toByte() }
        val enc = Tlv8.encode(3 to big, 6 to byteArrayOf(1))
        assertEquals(600 + 3 * 2 + 3, enc.size)
        val dec = Tlv8.decode(enc)
        assertArrayEquals(big, dec[3])
        assertArrayEquals(byteArrayOf(1), dec[6])
    }

    @Test fun credentialsRoundTrip() {
        val c = HapCredentials(ByteArray(32) { 1 }, ByteArray(32) { 2 }, "dev".toByteArray(), "cli".toByteArray())
        assertEquals(c, HapCredentials.parse(c.serialize()))
    }
}
