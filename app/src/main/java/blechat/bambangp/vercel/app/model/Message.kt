package blechat.bambangp.vercel.app.model

import java.util.*

/**
 * Represents a chat message in the BLE mesh network
 */
data class Message(
    val id: String = UUID.randomUUID().toString(),
    val content: String,
    val senderId: String,
    val senderName: String,
    val timestamp: Long = System.currentTimeMillis(),
    val type: MessageType,
    val targetId: String? = null, // For private messages
    val isEncrypted: Boolean = true,
    val ttl: Int = 5, // Time to live for gossip protocol
    val messageHash: String = ""
) {
    fun toByteArray(): ByteArray {
        val data = "$id|$content|$senderId|$senderName|$timestamp|${type.name}|$targetId|$isEncrypted|$ttl"
        return data.toByteArray(Charsets.UTF_8)
    }
    
    companion object {
        fun fromByteArray(data: ByteArray): Message? {
            return try {
                val parts = String(data, Charsets.UTF_8).split("|")
                if (parts.size >= 9) {
                    Message(
                        id = parts[0],
                        content = parts[1],
                        senderId = parts[2],
                        senderName = parts[3],
                        timestamp = parts[4].toLong(),
                        type = MessageType.valueOf(parts[5]),
                        targetId = if (parts[6] == "null") null else parts[6],
                        isEncrypted = parts[7].toBoolean(),
                        ttl = parts[8].toInt()
                    )
                } else null
            } catch (e: Exception) {
                null
            }
        }
    }
}

/**
 * Message types supported by the protocol
 */
enum class MessageType {
    BROADCAST,  // Public message visible to all peers
    PRIVATE,    // Direct message to specific peer
    SYSTEM      // System/protocol messages
}

/**
 * Represents a peer in the network
 */
data class Peer(
    val id: String,
    val name: String,
    val publicKey: ByteArray,
    val lastSeen: Long = System.currentTimeMillis(),
    val isConnected: Boolean = false,
    val deviceAddress: String = ""
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (javaClass != other?.javaClass) return false
        other as Peer
        return id == other.id
    }

    override fun hashCode(): Int {
        return id.hashCode()
    }
}