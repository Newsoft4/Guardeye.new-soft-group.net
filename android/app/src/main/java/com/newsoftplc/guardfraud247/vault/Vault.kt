package com.newsoftplc.guardfraud247.vault

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** AES-256-GCM with a key that is generated in, and never leaves, the Android Keystore (spec 3.5). */
object VaultCrypto {
    private const val ALIAS = "guardfraud247_vault_v1"
    private const val IV_LEN = 12

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun encrypt(plain: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return c.iv + c.doFinal(plain)
    }

    fun decrypt(data: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, IV_LEN))
        return c.doFinal(data, IV_LEN, data.size - IV_LEN)
    }
}

enum class VaultKind { NOTE, PHOTO, DOCUMENT }

data class VaultItem(val id: String, val name: String, val kind: VaultKind, val created: Long, val size: Int)

/**
 * Encrypted storage inside the app's private folder. Item contents and the index of names are both encrypted.
 * Uninstalling Guard Eye or clearing its data destroys the key and with it the vault.
 */
class VaultStore(context: Context) {
    private val dir = File(context.applicationContext.filesDir, "vault").apply { mkdirs() }
    private val indexFile = File(dir, "index.bin")

    @Synchronized
    fun items(): List<VaultItem> {
        if (!indexFile.exists()) return emptyList()
        val arr = JSONArray(String(VaultCrypto.decrypt(indexFile.readBytes()), Charsets.UTF_8))
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            VaultItem(o.getString("id"), o.getString("name"), VaultKind.valueOf(o.getString("kind")), o.getLong("created"), o.getInt("size"))
        }.sortedByDescending { it.created }
    }

    private fun saveIndex(items: List<VaultItem>) {
        val arr = JSONArray()
        for (i in items) arr.put(JSONObject().apply {
            put("id", i.id); put("name", i.name); put("kind", i.kind.name); put("created", i.created); put("size", i.size)
        })
        indexFile.writeBytes(VaultCrypto.encrypt(arr.toString().toByteArray(Charsets.UTF_8)))
    }

    @Synchronized
    fun add(name: String, kind: VaultKind, content: ByteArray): VaultItem {
        val item = VaultItem(UUID.randomUUID().toString(), name.ifBlank { "Untitled" }, kind, System.currentTimeMillis(), content.size)
        File(dir, item.id + ".bin").writeBytes(VaultCrypto.encrypt(content))
        saveIndex(items() + item)
        return item
    }

    @Synchronized
    fun read(id: String): ByteArray = VaultCrypto.decrypt(File(dir, "$id.bin").readBytes())

    @Synchronized
    fun delete(id: String) {
        File(dir, "$id.bin").delete()
        saveIndex(items().filter { it.id != id })
    }

    companion object {
        /** Largest file the vault accepts. Items are decrypted in memory, so this stays modest. */
        const val MAX_BYTES = 25 * 1024 * 1024
    }
}
