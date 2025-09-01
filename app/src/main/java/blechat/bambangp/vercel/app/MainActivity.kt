package blechat.bambangp.vercel.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import blechat.bambangp.vercel.app.ble.BLEChatService
import blechat.bambangp.vercel.app.databinding.ActivityMainBinding
import blechat.bambangp.vercel.app.model.Message
import blechat.bambangp.vercel.app.model.MessageType
import blechat.bambangp.vercel.app.model.Peer
import blechat.bambangp.vercel.app.ui.MessageAdapter
import blechat.bambangp.vercel.app.ui.PeerAdapter
import kotlinx.coroutines.launch
import android.view.View
import android.widget.AdapterView
import com.google.android.material.snackbar.Snackbar
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import android.net.Uri
import androidx.appcompat.app.AppCompatDelegate
import android.content.SharedPreferences

class MainActivity : AppCompatActivity() {
    
    companion object {
        private const val TAG = "MainActivity"
        private val REQUIRED_PERMISSIONS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        } else {
            arrayOf(
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        }
    }
    
    private lateinit var binding: ActivityMainBinding
    private lateinit var messageAdapter: MessageAdapter
    private lateinit var peerAdapter: PeerAdapter
    private var bleService: BLEChatService? = null
    private var serviceBound = false
    
    private val messages = mutableListOf<Message>()
    private val connectedPeers = mutableListOf<Peer>()
    private lateinit var sharedPreferences: SharedPreferences
    
    // Permission launcher
    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val allGranted = permissions.values.all { it }
        if (allGranted) {
            initializeBLE()
        } else {
            showToast(getString(R.string.permission_required))
            finish()
        }
    }
    
    // Bluetooth enable launcher
    private val enableBluetoothLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            startBLEService()
        } else {
            showToast(getString(R.string.enable_bluetooth))
        }
    }
    
    // Service connection
    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as BLEChatService.LocalBinder
            bleService = binder.getService()
            serviceBound = true
            setupServiceCallbacks()
            startBLEOperations()
        }
        
        override fun onServiceDisconnected(name: ComponentName?) {
            bleService = null
            serviceBound = false
        }
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        
        // Setup toolbar
        setSupportActionBar(binding.toolbar)
        
        // Initialize SharedPreferences
        sharedPreferences = getSharedPreferences("app_preferences", Context.MODE_PRIVATE)
        
        // Apply saved theme
        applySavedTheme()
        
        setupUI()
        checkPermissions()
    }
    
    override fun onDestroy() {
        super.onDestroy()
        if (serviceBound) {
            unbindService(serviceConnection)
            serviceBound = false
        }
    }
    
    /**
     * Setup UI components
     */
    private fun setupUI() {
        // Initialize message adapter
        messageAdapter = MessageAdapter(getCurrentUserId())
        
        // Initialize peer adapter
        peerAdapter = PeerAdapter(this)
        
        // Setup RecyclerView
        binding.messagesRecyclerView.apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = messageAdapter
        }
        
        // Setup peer spinner
        binding.peerSpinner.adapter = peerAdapter
        
        // Setup send button
        binding.sendButton.setOnClickListener {
            sendMessage()
        }
        
        // Setup message type switch
        binding.messageTypeSwitch.setOnCheckedChangeListener { _, isChecked ->
            updateUIForMessageType(isChecked)
        }
        
        // Setup theme icon click listener
        binding.themeIcon.setOnClickListener {
            toggleTheme()
        }
        
        // Setup info icon click listener
        binding.infoIcon.setOnClickListener {
            showAboutDialog()
        }
        
        // Initial UI state
        updateUIForMessageType(false) // false = broadcast, true = private
        updatePeerCount(0)
    }
    
    /**
     * Check and request necessary permissions
     */
    private fun checkPermissions() {
        val missingPermissions = REQUIRED_PERMISSIONS.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        
        if (missingPermissions.isNotEmpty()) {
            requestPermissionLauncher.launch(missingPermissions.toTypedArray())
        } else {
            initializeBLE()
        }
    }
    
    /**
     * Initialize Bluetooth and start service
     */
    private fun initializeBLE() {
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val bluetoothAdapter = bluetoothManager.adapter
        
        if (bluetoothAdapter == null) {
            showToast("Bluetooth not supported")
            finish()
            return
        }
        
        if (!bluetoothAdapter.isEnabled) {
            val enableBtIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            enableBluetoothLauncher.launch(enableBtIntent)
        } else {
            startBLEService()
        }
    }
    
    /**
     * Start BLE service
     */
    private fun startBLEService() {
        val intent = Intent(this, BLEChatService::class.java)
        startService(intent)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }
    
    /**
     * Setup service callbacks
     */
    private fun setupServiceCallbacks() {
        bleService?.apply {
            setOnMessageReceived { message ->
                runOnUiThread {
                    addMessage(message)
                }
            }
            
            setOnPeerConnected { peer ->
                runOnUiThread {
                    addPeer(peer)
                    showToast("Connected to ${peer.name}")
                }
            }
            
            setOnPeerDisconnected { peer ->
                runOnUiThread {
                    removePeer(peer)
                    showToast("Disconnected from ${peer.name}")
                }
            }
            
            setOnStatusChanged { status ->
                runOnUiThread {
                    showStatusSnackbar(status)
                }
            }
        }
    }
    
    /**
     * Start BLE operations (advertising and scanning)
     */
    private fun startBLEOperations() {
        bleService?.apply {
            startAdvertising()
            startScanning()
        }
        showStatusSnackbar("Ready - Scanning for peers...")
    }
    
    /**
     * Send a message
     */
    private fun sendMessage() {
        val content = binding.messageInput.text.toString().trim()
        if (content.isEmpty()) return
        
        val messageType = if (binding.messageTypeSwitch.isChecked) {
            MessageType.PRIVATE
        } else {
            MessageType.BROADCAST
        }
        
        // For private messages, check if a peer is selected
        if (messageType == MessageType.PRIVATE) {
            val selectedPosition = binding.peerSpinner.selectedItemPosition
            val selectedPeer = peerAdapter.getSelectedPeer(selectedPosition)
            if (selectedPeer == null) {
                showToast("Please select a peer for private message")
                return
            }
        }
        
        // Send via BLE service
        bleService?.sendMessage(content, messageType)
        
        // Clear input
        binding.messageInput.text.clear()
        
        // Create local message for display
        val localMessage = Message(
            content = content,
            senderId = getCurrentUserId(),
            senderName = getCurrentUserName(),
            type = messageType
        )
        
        addMessage(localMessage)
        showToast(getString(R.string.message_sent))
    }
    
    /**
     * Add message to the list and update UI
     */
    private fun addMessage(message: Message) {
        lifecycleScope.launch {
            messages.add(message)
            messageAdapter.submitList(messages.toList())
            
            // Scroll to bottom
            binding.messagesRecyclerView.scrollToPosition(messages.size - 1)
        }
    }
    
    /**
     * Add peer to connected list
     */
    private fun addPeer(peer: Peer) {
        if (!connectedPeers.contains(peer)) {
            connectedPeers.add(peer)
            updatePeerCount(connectedPeers.size)
            peerAdapter.updatePeers(connectedPeers)
        }
    }
    
    /**
     * Remove peer from connected list
     */
    private fun removePeer(peer: Peer) {
        connectedPeers.removeAll { it.id == peer.id }
        updatePeerCount(connectedPeers.size)
        peerAdapter.updatePeers(connectedPeers)
    }
    
    /**
     * Show status message as snackbar with 5-second auto-hide
     */
    private fun showStatusSnackbar(status: String) {
        runOnUiThread {
            val snackbar = Snackbar.make(binding.root, status, Snackbar.LENGTH_LONG)
            snackbar.duration = 5000 // 5 seconds
            snackbar.show()
        }
    }
    
    /**
     * Update peer count display in toolbar
     */
    private fun updatePeerCount(count: Int) {
        binding.peerCountText.text = "$count peers"
    }
    
    /**
     * Show toast message
     */
    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }
    
    /**
     * Get current user ID
     */
    private fun getCurrentUserId(): String {
        return bleService?.getDeviceInfo()?.first ?: "unknown"
    }
    
    /**
     * Get current user name
     */
    private fun getCurrentUserName(): String {
        return bleService?.getDeviceInfo()?.second ?: "Me"
    }
    
    /**
     * Update UI elements based on selected message type
     */
    private fun updateUIForMessageType(isPrivate: Boolean) {
        if (isPrivate) {
            // Private mode - show peer selection, hide broadcast label
            binding.broadcastLabel.visibility = View.GONE
            binding.privateLabel.visibility = View.VISIBLE
            binding.toLabel.visibility = View.VISIBLE
            binding.peerSpinner.visibility = View.VISIBLE
        } else {
            // Broadcast mode - hide peer selection and private label, show broadcast label
            binding.broadcastLabel.visibility = View.VISIBLE
            binding.privateLabel.visibility = View.GONE
            binding.toLabel.visibility = View.GONE
            binding.peerSpinner.visibility = View.GONE
        }
    }
    
    /**
     * Show about dialog with app information
     */
    private fun showAboutDialog() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_about, null)
        
        val dialog = AlertDialog.Builder(this)
            .setView(dialogView)
            .create()
        
        // Setup website link click listener
        val websiteLink = dialogView.findViewById<android.widget.TextView>(R.id.websiteLink)
        websiteLink.setOnClickListener {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://bambangp.vercel.app"))
            startActivity(intent)
            dialog.dismiss()
        }
        
        // Setup OK button click listener
        val okButton = dialogView.findViewById<android.widget.Button>(R.id.okButton)
        okButton.setOnClickListener {
            dialog.dismiss()
        }
        
        dialog.show()
    }
    
    /**
     * Toggle between light and dark theme
     */
    private fun toggleTheme() {
        val currentTheme = sharedPreferences.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        val newTheme = when (currentTheme) {
            AppCompatDelegate.MODE_NIGHT_NO -> AppCompatDelegate.MODE_NIGHT_YES
            AppCompatDelegate.MODE_NIGHT_YES -> AppCompatDelegate.MODE_NIGHT_NO
            else -> AppCompatDelegate.MODE_NIGHT_YES // Default to dark if system
        }
        
        // Save theme preference
        sharedPreferences.edit().putInt("theme_mode", newTheme).apply()
        
        // Apply theme
        AppCompatDelegate.setDefaultNightMode(newTheme)
    }
    
    /**
     * Apply saved theme preference
     */
    private fun applySavedTheme() {
        val savedTheme = sharedPreferences.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        AppCompatDelegate.setDefaultNightMode(savedTheme)
    }

}