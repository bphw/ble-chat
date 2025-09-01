package blechat.bambangp.vercel.app.gossip

import java.security.MessageDigest
import kotlin.math.ln
import kotlin.math.pow

/**
 * Bloom filter implementation for efficient gossip protocol
 * Based on Bitchat's approach for message deduplication
 */
class BloomFilter(
    private val expectedElements: Int = 1000,
    private val falsePositiveRate: Double = 0.01
) {
    
    // Calculate optimal bit array size and hash function count
    private val bitArraySize: Int = calculateOptimalBitArraySize(expectedElements, falsePositiveRate)
    private val hashFunctionCount: Int = calculateOptimalHashFunctionCount(bitArraySize, expectedElements)
    
    private val bitArray = BooleanArray(bitArraySize)
    private val messageDigest = MessageDigest.getInstance("SHA-256")
    
    companion object {
        /**
         * Calculate optimal bit array size using formula: m = -n * ln(p) / (ln(2)^2)
         * where n = expected elements, p = false positive rate
         */
        private fun calculateOptimalBitArraySize(expectedElements: Int, falsePositiveRate: Double): Int {
            val m = -expectedElements * ln(falsePositiveRate) / (ln(2.0).pow(2))
            return m.toInt().coerceAtLeast(1)
        }
        
        /**
         * Calculate optimal hash function count using formula: k = (m/n) * ln(2)
         * where m = bit array size, n = expected elements
         */
        private fun calculateOptimalHashFunctionCount(bitArraySize: Int, expectedElements: Int): Int {
            val k = (bitArraySize.toDouble() / expectedElements) * ln(2.0)
            return k.toInt().coerceAtLeast(1).coerceAtMost(10) // Limit to reasonable range
        }
        
        /**
         * Create bloom filter from byte array
         */
        fun fromByteArray(bytes: ByteArray, expectedElements: Int = 1000, falsePositiveRate: Double = 0.01): BloomFilter {
            val filter = BloomFilter(expectedElements, falsePositiveRate)
            val bitCount = minOf(bytes.size * 8, filter.bitArraySize)
            
            for (i in 0 until bitCount) {
                val byteIndex = i / 8
                val bitIndex = i % 8
                if (byteIndex < bytes.size) {
                    filter.bitArray[i] = (bytes[byteIndex].toInt() and (1 shl bitIndex)) != 0
                }
            }
            
            return filter
        }
    }
    
    /**
     * Add a message ID to the bloom filter
     */
    fun add(messageId: String) {
        val hashes = generateHashes(messageId)
        for (hash in hashes) {
            val index = (hash % bitArraySize).let { if (it < 0) it + bitArraySize else it }
            bitArray[index] = true
        }
    }
    
    /**
     * Check if a message ID might be in the filter
     * Returns true if possibly present, false if definitely not present
     */
    fun mightContain(messageId: String): Boolean {
        val hashes = generateHashes(messageId)
        return hashes.all { hash ->
            val index = (hash % bitArraySize).let { if (it < 0) it + bitArraySize else it }
            bitArray[index]
        }
    }
    
    /**
     * Generate multiple hash values for a message ID
     */
    private fun generateHashes(messageId: String): IntArray {
        val hashes = IntArray(hashFunctionCount)
        val hashBytes = messageDigest.digest(messageId.toByteArray())
        
        // Use double hashing: h1(x) + i * h2(x)
        val hash1 = bytesToInt(hashBytes, 0)
        val hash2 = bytesToInt(hashBytes, 4)
        
        for (i in 0 until hashFunctionCount) {
            hashes[i] = hash1 + i * hash2
        }
        
        return hashes
    }
    
    /**
     * Convert 4 bytes to an integer
     */
    private fun bytesToInt(bytes: ByteArray, offset: Int): Int {
        return ((bytes[offset].toInt() and 0xFF) shl 24) or
                ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
                ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
                (bytes[offset + 3].toInt() and 0xFF)
    }
    
    /**
     * Clear the bloom filter
     */
    fun clear() {
        bitArray.fill(false)
    }
    
    /**
     * Get the current false positive probability estimate
     */
    fun getCurrentFalsePositiveRate(): Double {
        val setBits = bitArray.count { it }
        val ratio = setBits.toDouble() / bitArraySize
        return (1 - kotlin.math.E.pow(-hashFunctionCount * ratio)).pow(hashFunctionCount)
    }
    
    /**
     * Serialize bloom filter to byte array for network transmission
     */
    fun toByteArray(): ByteArray {
        val bytes = ByteArray((bitArraySize + 7) / 8) // Round up to nearest byte
        for (i in bitArray.indices) {
            if (bitArray[i]) {
                val byteIndex = i / 8
                val bitIndex = i % 8
                bytes[byteIndex] = (bytes[byteIndex].toInt() or (1 shl bitIndex)).toByte()
            }
        }
        return bytes
    }
    

    
    /**
     * Merge another bloom filter into this one (OR operation)
     */
    fun merge(other: BloomFilter) {
        if (other.bitArraySize == this.bitArraySize) {
            for (i in bitArray.indices) {
                bitArray[i] = bitArray[i] || other.bitArray[i]
            }
        }
    }
}