package com.newsoftplc.guardfraud247.core

import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Reads the risk list and checks that Newsoft signed it. */
object RiskListCodec {

    class InvalidList(msg: String) : Exception(msg)

    @Suppress("UNCHECKED_CAST")
    fun parse(json: String): RiskList {
        val root = MiniJson.parse(json) as? Map<String, Any?> ?: throw InvalidList("Root is not an object")
        val version = (root["version"] as? Double)?.toInt() ?: throw InvalidList("Missing version")
        val risky = (root["risky"] as? List<Any?> ?: emptyList()).map { raw ->
            val o = raw as? Map<String, Any?> ?: throw InvalidList("Bad risky entry")
            RiskEntry(
                pkg = o["package"] as? String ?: throw InvalidList("Risky entry without package"),
                name = o["name"] as? String ?: "",
                category = o["category"] as? String ?: "remote_control",
                severity = o["severity"] as? String ?: "high",
                block = o["block"] as? Boolean ?: false,
                certSha256 = (o["cert_sha256"] as? String)?.let(::normaliseHex),
                reason = (o["reason"] as? Map<String, Any?>)?.mapValues { it.value?.toString() ?: "" } ?: emptyMap(),
            )
        }
        val genuine = (root["genuine"] as? List<Any?> ?: emptyList()).map { raw ->
            val o = raw as? Map<String, Any?> ?: throw InvalidList("Bad genuine entry")
            GenuineApp(
                pkg = o["package"] as? String ?: throw InvalidList("Genuine entry without package"),
                name = o["name"] as? String ?: "",
                certSha256 = (o["cert_sha256"] as? List<Any?> ?: emptyList()).map { normaliseHex(it.toString()) },
            )
        }
        return RiskList(version, root["issued"] as? String ?: "", risky, genuine)
    }

    /**
     * True when [signatureB64] is a valid ECDSA P-256 / SHA-256 signature of [data]
     * under [publicKeyB64] (X.509 SubjectPublicKeyInfo, base64).
     */
    fun verify(data: ByteArray, signatureB64: String, publicKeyB64: String): Boolean = try {
        val key = KeyFactory.getInstance("EC")
            .generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyB64.trim())))
        val sig = Signature.getInstance("SHA256withECDSA")
        sig.initVerify(key)
        sig.update(data)
        sig.verify(Base64.getDecoder().decode(signatureB64.trim()))
    } catch (e: Exception) {
        false
    }

    /**
     * Accept a downloaded list only if it is signed and not older than the one in use.
     * Refusing older versions stops an attacker replaying a list from before an app was added.
     */
    fun accept(data: ByteArray, signatureB64: String, publicKeyB64: String, currentVersion: Int): RiskList {
        if (!verify(data, signatureB64, publicKeyB64)) throw InvalidList("Signature does not verify")
        val list = parse(String(data, Charsets.UTF_8))
        if (list.version < currentVersion) throw InvalidList("List version ${list.version} is older than $currentVersion")
        return list
    }
}
