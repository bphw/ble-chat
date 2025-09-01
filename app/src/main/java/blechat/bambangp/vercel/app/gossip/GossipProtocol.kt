package blechat.bambangp.vercel.app.gossip

import blechat.bambangp.vercel.app.model.Message
import blechat.bambangp.vercel.app.model.Peer
import kotlinx.coroutines.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Gossip protocol implementation for efficient message propagation
 * Uses bloom filters to reduce redundant message transmissions
 */
class GossipProtocol {
    
    companion object {
        private const val MAX_MESSAGE_CACHE_SIZE = 1000
        private const val MESSAGE_EXPIRY_TIME = 5 * 60 * 1000L // 5 minutes
        private const val BLOOM_FILTER_SYNC_INTERVAL = 30 * 1000L // 30 seconds
    }
    
    // Local message cache with timestamps
    private val messageCache = ConcurrentHashMap<String, Pair<Message, Long>>()
    
    // Bloom filter for messages we've seen
    private val seenMessagesFilter = BloomFilter(expectedElements = 2000, falsePositiveRate = 0.01)
    
    // Peer bloom filters - what messages each peer has seen
    private val peerBloomFilters = ConcurrentHashMap<String, BloomFilter>()
    
    // Message queue for outgoing messages
    private val outgoingMessages = ConcurrentLinkedQueue<Message>()
    
    // Callbacks
    private var onMessageReceived: ((Message) -> Unit)? = null
    private var onSendMessageToPeer: ((Message, Peer) -> Unit)? = null
    
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    
    init {
        startPeriodicCleanup()
    }
    
    /**
     * Set callback for when a new message is received
     */
    fun setOnMessageReceived(callback: (Message) -> Unit) {
        onMessageReceived = callback
    }
    
    /**
     * Set callback for sending message to a specific peer
     */
    fun setOnSendMessageToPeer(callback: (Message, Peer) -> Unit) {
        onSendMessageToPeer = callback
    }
    
    /**
     * Process an incoming message from a peer
     */
    fun processIncomingMessage(message: Message, fromPeer: Peer): Boolean {
        // Check if we've already seen this message
        if (seenMessagesFilter.mightContain(message.id)) {
            // Might be duplicate, check cache
            if (messageCache.containsKey(message.id)) {
                return false // Definitely a duplicate
            }
        }
        
        // Add to our seen messages
        seenMessagesFilter.add(message.id)
        messageCache[message.id] = Pair(message, System.currentTimeMillis())
        
        // Update peer's bloom filter
        updatePeerBloomFilter(fromPeer.id, message.id)
        
        // Notify application layer
        onMessageReceived?.invoke(message)
        
        // Propagate to other peers if TTL > 0
        if (message.ttl > 0) {
            propagateMessage(message.copy(ttl = message.ttl - 1), fromPeer)
        }
        
        return true
    }
    
    /**
     * Send a new message (originated locally)
     */
    fun sendMessage(message: Message, connectedPeers: List<Peer>) {
        // Add to our seen messages
        seenMessagesFilter.add(message.id)
        messageCache[message.id] = Pair(message, System.currentTimeMillis())
        
        // Propagate to all connected peers
        propagateMessage(message, null)
    }
    
    /**
     * Propagate message to appropriate peers
     */
    private fun propagateMessage(message: Message, excludePeer: Peer?) {
        scope.launch {
            val peersToSend = mutableListOf<Peer>()
            
            // Get all connected peers except the one we received from
            peerBloomFilters.keys.forEach { peerId ->
                if (peerId != excludePeer?.id) {
                    val peerFilter = peerBloomFilters[peerId]
                    
                    // Only send if peer likely hasn't seen this message
                    if (peerFilter == null || !peerFilter.mightContain(message.id)) {
                        // Find peer object (this would come from BLE manager)
                        // For now, create a placeholder
                        peersToSend.add(Peer(peerId, "Peer", ByteArray(0)))
                    }
                }
            }
            
            // Send to selected peers
            peersToSend.forEach { peer ->
                onSendMessageToPeer?.invoke(message, peer)
                updatePeerBloomFilter(peer.id, message.id)
            }
        }
    }
    
    /**
     * Update a peer's bloom filter with a message ID
     */
    private fun updatePeerBloomFilter(peerId: String, messageId: String) {
        val filter = peerBloomFilters.getOrPut(peerId) {
            BloomFilter(expectedElements = 1000, falsePositiveRate = 0.01)
        }
        filter.add(messageId)
    }
    
    /**
     * Handle peer connection
     */
    fun onPeerConnected(peer: Peer) {
        // Initialize bloom filter for new peer
        peerBloomFilters[peer.id] = BloomFilter(expectedElements = 1000, falsePositiveRate = 0.01)
    }
    
    /**
     * Handle peer disconnection
     */
    fun onPeerDisconnected(peer: Peer) {
        peerBloomFilters.remove(peer.id)
    }
    
    /**
     * Sync bloom filters with a peer (exchange what messages we've seen)
     */
    fun syncBloomFilterWithPeer(peer: Peer): ByteArray {
        return seenMessagesFilter.toByteArray()
    }
    
    /**
     * Process bloom filter received from peer
     */
    fun processBloomFilterFromPeer(peerId: String, bloomFilterData: ByteArray) {
        val peerFilter = BloomFilter.fromByteArray(bloomFilterData)
        peerBloomFilters[peerId] = peerFilter
    }
    
    /**
     * Get messages that a peer likely hasn't seen
     */
    fun getMessagesForPeer(peerId: String, maxCount: Int = 10): List<Message> {
        val peerFilter = peerBloomFilters[peerId] ?: return emptyList()
        
        return messageCache.values
            .sortedByDescending { it.second } // Sort by timestamp, newest first
            .take(maxCount * 2) // Take more than needed to account for false positives
            .filter { (message, _) -> !peerFilter.mightContain(message.id) }
            .take(maxCount)
            .map { it.first }
    }
    
    /**
     * Start periodic cleanup of old messages
     */
    private fun startPeriodicCleanup() {
        scope.launch {
            while (isActive) {
                delay(60 * 1000L) // Run every minute
                cleanupOldMessages()
            }
        }
    }
    
    /**
     * Remove old messages from cache
     */
    private fun cleanupOldMessages() {
        val currentTime = System.currentTimeMillis()
        val expiredMessages = messageCache.filter { (_, pair) ->
            currentTime - pair.second > MESSAGE_EXPIRY_TIME
        }
        
        expiredMessages.keys.forEach { messageId ->
            messageCache.remove(messageId)
        }
        
        // If cache is still too large, remove oldest messages
        if (messageCache.size > MAX_MESSAGE_CACHE_SIZE) {
            val sortedMessages = messageCache.toList().sortedBy { it.second.second }
            val toRemove = sortedMessages.take(messageCache.size - MAX_MESSAGE_CACHE_SIZE)
            toRemove.forEach { (messageId, _) ->
                messageCache.remove(messageId)
            }
        }
    }
    
    /**
     * Get statistics about the gossip protocol
     */
    fun getStats(): GossipStats {
        return GossipStats(
            cachedMessages = messageCache.size,
            connectedPeers = peerBloomFilters.size,
            bloomFilterFalsePositiveRate = seenMessagesFilter.getCurrentFalsePositiveRate()
        )
    }
    
    /**
     * Cleanup resources
     */
    fun cleanup() {
        scope.cancel()
        messageCache.clear()
        peerBloomFilters.clear()
        seenMessagesFilter.clear()
    }
}

/**
 * Statistics about gossip protocol performance
 */
data class GossipStats(
    val cachedMessages: Int,
    val connectedPeers: Int,
    val bloomFilterFalsePositiveRate: Double
)