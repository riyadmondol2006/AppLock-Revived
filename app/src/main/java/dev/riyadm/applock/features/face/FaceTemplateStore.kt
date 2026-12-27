package dev.riyadm.applock.features.face

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the owner's [FaceTemplate] in a file that is never backed up, encrypted with a key that
 * can't leave this phone. Not for the main thread, except [exists].
 */
internal class FaceTemplateStore(context: Context) {
    private val file = File(context.applicationContext.noBackupFilesDir, FILE_NAME)

    fun exists(): Boolean = file.isFile

    /** Null if there is none, or it can't be read: nobody is recognised then. */
    fun load(): FaceTemplate? {
        if (!exists()) return null
        return try {
            val bytes = file.readBytes()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val ivLength = bytes[0].toInt()
            cipher.init(Cipher.DECRYPT_MODE, key() ?: return null, GCMParameterSpec(TAG_BITS, bytes, 1, ivLength))
            FaceTemplate.fromBytes(cipher.doFinal(bytes, 1 + ivLength, bytes.size - 1 - ivLength))
        } catch (e: Exception) {
            Log.e(TAG, "Saved face can't be read", e)
            null
        }
    }

    fun save(template: FaceTemplate): Boolean = try {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key() ?: createKey())
        val encrypted = cipher.doFinal(template.toBytes())
        val temporary = File(file.path + ".new")
        temporary.writeBytes(byteArrayOf(cipher.iv.size.toByte()) + cipher.iv + encrypted)
        temporary.renameTo(file)
    } catch (e: Exception) {
        Log.e(TAG, "Face can't be saved", e)
        false
    }

    fun delete() {
        file.delete()
        try {
            KeyStore.getInstance(KEYSTORE).apply { load(null) }.deleteEntry(KEY_ALIAS)
        } catch (e: Exception) {
            Log.w(TAG, "Key can't be deleted: $e")
        }
    }

    private fun key(): SecretKey? =
        KeyStore.getInstance(KEYSTORE).apply { load(null) }.getKey(KEY_ALIAS, null) as? SecretKey

    private fun createKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
        init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
    }.generateKey()

    private companion object {
        const val TAG = "FaceTemplateStore"
        const val FILE_NAME = "face_template"
        const val KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "face_template"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}
