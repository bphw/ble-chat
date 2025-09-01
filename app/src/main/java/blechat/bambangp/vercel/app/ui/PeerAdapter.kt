package blechat.bambangp.vercel.app.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.TextView
import blechat.bambangp.vercel.app.R
import blechat.bambangp.vercel.app.model.Peer

/**
 * Adapter for peer selection spinner
 */
class PeerAdapter(private val context: Context) : BaseAdapter() {
    
    private val peers = mutableListOf<Peer>()
    private val inflater = LayoutInflater.from(context)
    
    fun updatePeers(newPeers: List<Peer>) {
        peers.clear()
        peers.addAll(newPeers)
        notifyDataSetChanged()
    }
    
    override fun getCount(): Int = if (peers.isEmpty()) 1 else peers.size
    
    override fun getItem(position: Int): Any {
        return if (peers.isEmpty()) {
            context.getString(R.string.no_peers_available)
        } else {
            peers[position]
        }
    }
    
    override fun getItemId(position: Int): Long = position.toLong()
    
    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView ?: inflater.inflate(android.R.layout.simple_spinner_item, parent, false)
        val textView = view.findViewById<TextView>(android.R.id.text1)
        
        if (peers.isEmpty()) {
            textView.text = context.getString(R.string.no_peers_available)
        } else {
            val peer = peers[position]
            textView.text = "${peer.name} (${peer.id.substring(0, 8)}...)"
        }
        
        return view
    }
    
    override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup?): View {
        val view = convertView ?: inflater.inflate(android.R.layout.simple_spinner_dropdown_item, parent, false)
        val textView = view.findViewById<TextView>(android.R.id.text1)
        
        if (peers.isEmpty()) {
            textView.text = context.getString(R.string.no_peers_available)
        } else {
            val peer = peers[position]
            textView.text = context.getString(R.string.peer_info, peer.name, peer.id.substring(0, 8))
        }
        
        return view
    }
    
    fun getSelectedPeer(position: Int): Peer? {
        return if (peers.isEmpty() || position < 0 || position >= peers.size) null else peers[position]
    }
}