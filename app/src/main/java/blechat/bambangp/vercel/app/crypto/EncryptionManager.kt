package blechat.bambangp.vercel.app.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Handles AES-GCM encryption/decryption for messages
 * Simpler than ChaCha20Poly1305 but still secure
 */
class EncryptionManager {
    
    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "BLEChatKey"
        private const val GCM_IV_LENGTH = 12
        private const val GCM_TAG_LENGTH = 16
    }
    
    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE)
    
    init {
        keyStore.load(null)
        generateKeyIfNeeded()
    }
    
    /**
     * Generate a new AES key if one doesn't exist
     */
    private fun generateKeyIfNeeded() {
        if (!keyStore.containsAlias(KEY_ALIAS)) {
            val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val keyGenParameterSpec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build()
            
            keyGenerator.init(keyGenParameterSpec)
            keyGenerator.generateKey()
        }
    }
    
    /**
     * Encrypt data using AES-GCM
     */
    fun encrypt(data: ByteArray): EncryptedData? {
        return try {
            val secretKey = keyStore.getKey(KEY_ALIAS, null) as SecretKey
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            
            val iv = cipher.iv
            val encryptedData = cipher.doFinal(data)
            
            EncryptedData(encryptedData, iv)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
    
    /**
     * Decrypt data using AES-GCM
     */
    fun decrypt(encryptedData: EncryptedData): ByteArray? {
        return try {
            val secretKey = keyStore.getKey(KEY_ALIAS, null) as SecretKey
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_LENGTH * 8, encryptedData.iv)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
            
            cipher.doFinal(encryptedData.data)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
    
    /**
     * Encrypt data with a shared key (for peer-to-peer encryption)
     */
    fun encryptWithSharedKey(data: ByteArray, sharedKey: ByteArray): EncryptedData? {
        return try {
            val secretKey = SecretKeySpec(sharedKey, "AES")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            
            val iv = cipher.iv
            val encryptedData = cipher.doFinal(data)
            
            EncryptedData(encryptedData, iv)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
    
    /**
     * Decrypt data with a shared key
     */
    fun decryptWithSharedKey(encryptedData: EncryptedData, sharedKey: ByteArray): ByteArray? {
        return try {
            val secretKey = SecretKeySpec(sharedKey, "AES")
            val cipher = Cipher.getInstance(TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_LENGTH * 8, encryptedData.iv)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
            
            cipher.doFinal(encryptedData.data)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
    
    /**
     * Generate a random shared key for peer communication
     */
    fun generateSharedKey(): ByteArray {
        val key = ByteArray(32) // 256-bit key
        SecureRandom().nextBytes(key)
        return key
    }
}

/**
 * Data class to hold encrypted data and IV
 */
data class EncryptedData(
    val data: ByteArray,
    val iv: ByteArray
) {
    fun toByteArray(): ByteArray {
        return iv + data
    }
    
    companion object {
        fun fromByteArray(bytes: ByteArray): EncryptedData? {
            return if (bytes.size > 12) {
                val iv = bytes.sliceArray(0..11)
                val data = bytes.sliceArray(12 until bytes.size)
                EncryptedData(data, iv)
            } else null
        }
    }
    
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as EncryptedData
        return data.contentEquals(other.data) && iv.contentEquals(other.iv)
    }
    
    override fun hashCode(): Int {
        var result = data.contentHashCode()
        result = 31 * result + iv.contentHashCode()
        return result
    }
}