package blechat.bambangp.vercel.app.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import blechat.bambangp.vercel.app.R
import blechat.bambangp.vercel.app.model.Message
import blechat.bambangp.vercel.app.model.MessageType
import java.text.SimpleDateFormat
import java.util.*

/**
 * Adapter for displaying chat messages in RecyclerView
 */
class MessageAdapter(private val currentUserId: String) : 
    ListAdapter<Message, MessageAdapter.MessageViewHolder>(MessageDiffCallback()) {
    
    companion object {
        private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    }
    
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): MessageViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_message, parent, false)
        return MessageViewHolder(view)
    }
    
    override fun onBindViewHolder(holder: MessageViewHolder, position: Int) {
        holder.bind(getItem(position))
    }
    
    inner class MessageViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val messageContainer: LinearLayout = itemView.findViewById(R.id.messageContainer)
        private val senderText: TextView = itemView.findViewById(R.id.senderText)
        private val messageText: TextView = itemView.findViewById(R.id.messageText)
        private val messageType: TextView = itemView.findViewById(R.id.messageType)
        private val timestampText: TextView = itemView.findViewById(R.id.timestampText)
        
        fun bind(message: Message) {
            val context = itemView.context
            val isSentByMe = message.senderId == currentUserId
            
            // Set message content
            messageText.text = message.content
            timestampText.text = timeFormat.format(Date(message.timestamp))
            
            // Set message type indicator
            messageType.text = when (message.type) {
                MessageType.BROADCAST -> "📢"
                MessageType.PRIVATE -> "🔒"
                MessageType.SYSTEM -> "⚙️"
            }
            
            if (isSentByMe) {
                // Sent message styling
                messageContainer.layoutParams = (messageContainer.layoutParams as LinearLayout.LayoutParams).apply {
                    gravity = android.view.Gravity.END
                }
                
                messageText.background = ContextCompat.getDrawable(context, R.drawable.message_bubble_sent)
                messageText.setTextColor(ContextCompat.getColor(context, R.color.white))
                
                senderText.visibility = View.GONE
                
                // Align timestamp to right
                val timestampParams = timestampText.layoutParams as LinearLayout.LayoutParams
                timestampParams.gravity = android.view.Gravity.END
                
            } else {
                // Received message styling
                messageContainer.layoutParams = (messageContainer.layoutParams as LinearLayout.LayoutParams).apply {
                    gravity = android.view.Gravity.START
                }
                
                messageText.background = when (message.type) {
                    MessageType.BROADCAST -> ContextCompat.getDrawable(context, R.drawable.message_bubble_broadcast)
                    else -> ContextCompat.getDrawable(context, R.drawable.message_bubble_received)
                }
                messageText.setTextColor(ContextCompat.getColor(context, R.color.white))
                
                // Show sender name for received messages
                senderText.text = message.senderName
                senderText.visibility = View.VISIBLE
                
                // Align timestamp to left
                val timestampParams = timestampText.layoutParams as LinearLayout.LayoutParams
                timestampParams.gravity = android.view.Gravity.START
            }
            
            // Add encryption indicator
            if (message.isEncrypted) {
                messageType.text = "🔐 ${messageType.text}"
            }
        }
    }
}

/**
 * DiffUtil callback for efficient list updates
 */
class MessageDiffCallback : DiffUtil.ItemCallback<Message>() {
    override fun areItemsTheSame(oldItem: Message, newItem: Message): Boolean {
        return oldItem.id == newItem.id
    }
    
    override fun areContentsTheSame(oldItem: Message, newItem: Message): Boolean {
        return oldItem == newItem
    }
}