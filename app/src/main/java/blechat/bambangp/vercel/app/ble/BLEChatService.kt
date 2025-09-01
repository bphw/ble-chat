package blechat.bambangp.vercel.app.ble

import android.app.Service
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.ParcelUuid
import android.util.Log
import blechat.bambangp.vercel.app.crypto.EncryptionManager
import blechat.bambangp.vercel.app.gossip.GossipProtocol
import blechat.bambangp.vercel.app.model.Message
import blechat.bambangp.vercel.app.model.MessageType
import blechat.bambangp.vercel.app.model.Peer
import kotlinx.coroutines.*
import java.util.*
import java.util.concurrent.ConcurrentHashMap

/**
 * BLE service for mesh chat communication
 */
class BLEChatService : Service() {
    
    companion object {
        private const val TAG = "BLEChatService"
        
        // Service and characteristic UUIDs
        val SERVICE_UUID: UUID = UUID.fromString("6E400001-B5A3-F393-E0A9-E50E24DCCA9E")
        val CHARACTERISTIC_UUID_TX: UUID = UUID.fromString("6E400002-B5A3-F393-E0A9-E50E24DCCA9E")
        val CHARACTERISTIC_UUID_RX: UUID = UUID.fromString("6E400003-B5A3-F393-E0A9-E50E24DCCA9E")
        
        private const val MAX_MESSAGE_SIZE = 512
        private const val SCAN_PERIOD = 10000L // 10 seconds
    }
    
    private val binder = LocalBinder()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    
    // BLE components
    private var bluetoothAdapter: BluetoothAdapter? = null
    private var bluetoothLeScanner: BluetoothLeScanner? = null
    private var bluetoothLeAdvertiser: BluetoothLeAdvertiser? = null
    private var gattServer: BluetoothGattServer? = null
    
    // Connected devices
    private val connectedDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val gattClients = ConcurrentHashMap<String, BluetoothGatt>()
    
    // Protocol components
    private val encryptionManager = EncryptionManager()
    private val gossipProtocol = GossipProtocol()
    
    // Device info
    private val deviceId = UUID.randomUUID().toString()
    private val deviceName = "BLEChat_${deviceId.substring(0, 8)}"
    
    // Callbacks
    private var onMessageReceived: ((Message) -> Unit)? = null
    private var onPeerConnected: ((Peer) -> Unit)? = null
    private var onPeerDisconnected: ((Peer) -> Unit)? = null
    private var onStatusChanged: ((String) -> Unit)? = null
    
    inner class LocalBinder : Binder() {
        fun getService(): BLEChatService = this@BLEChatService
    }
    
    override fun onBind(intent: Intent): IBinder {
        return binder
    }
    
    override fun onCreate() {
        super.onCreate()
        initializeBluetooth()
        setupGossipProtocol()
    }
    
    override fun onDestroy() {
        super.onDestroy()
        stopAdvertising()
        stopScanning()
        disconnectAllDevices()
        gattServer?.close()
        scope.cancel()
    }
    
    /**
     * Initialize Bluetooth components
     */
    private fun initializeBluetooth() {
        val bluetoothManager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothAdapter = bluetoothManager.adapter
        
        bluetoothAdapter?.let { adapter ->
            bluetoothLeScanner = adapter.bluetoothLeScanner
            bluetoothLeAdvertiser = adapter.bluetoothLeAdvertiser
            setupGattServer()
        }
    }
    
    /**
     * Setup GATT server for incoming connections
     */
    private fun setupGattServer() {
        val bluetoothManager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
        
        gattServer = bluetoothManager.openGattServer(this, object : BluetoothGattServerCallback() {
            override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        Log.d(TAG, "Device connected: ${device.address}")
                        connectedDevices[device.address] = device
                        val peer = Peer(device.address, device.name ?: "Unknown", ByteArray(0), 
                                      System.currentTimeMillis(), true, device.address)
                        gossipProtocol.onPeerConnected(peer)
                        onPeerConnected?.invoke(peer)
                        onStatusChanged?.invoke("Connected to ${device.name}")
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        Log.d(TAG, "Device disconnected: ${device.address}")
                        connectedDevices.remove(device.address)
                        val peer = Peer(device.address, device.name ?: "Unknown", ByteArray(0))
                        gossipProtocol.onPeerDisconnected(peer)
                        onPeerDisconnected?.invoke(peer)
                        onStatusChanged?.invoke("Disconnected from ${device.name}")
                    }
                }
            }
            
            override fun onCharacteristicWriteRequest(
                device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
            ) {
                if (characteristic.uuid == CHARACTERISTIC_UUID_RX) {
                    handleIncomingData(device, value)
                    if (responseNeeded) {
                        gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
                    }
                }
            }
        })
        
        // Add service and characteristics
        val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
        
        val txCharacteristic = BluetoothGattCharacteristic(
            CHARACTERISTIC_UUID_TX,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        
        val rxCharacteristic = BluetoothGattCharacteristic(
            CHARACTERISTIC_UUID_RX,
            BluetoothGattCharacteristic.PROPERTY_WRITE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        
        service.addCharacteristic(txCharacteristic)
        service.addCharacteristic(rxCharacteristic)
        gattServer?.addService(service)
    }
    
    /**
     * Setup gossip protocol callbacks
     */
    private fun setupGossipProtocol() {
        gossipProtocol.setOnMessageReceived { message ->
            onMessageReceived?.invoke(message)
        }
        
        gossipProtocol.setOnSendMessageToPeer { message, peer ->
            sendMessageToPeer(message, peer)
        }
    }
    
    /**
     * Start advertising this device
     */
    fun startAdvertising() {
        bluetoothLeAdvertiser?.let { advertiser ->
            val settings = AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                .setConnectable(true)
                .build()
            
            val data = AdvertiseData.Builder()
                .setIncludeDeviceName(true)
                .setIncludeTxPowerLevel(false)
                .addServiceUuid(ParcelUuid(SERVICE_UUID))
                .build()
            
            advertiser.startAdvertising(settings, data, object : AdvertiseCallback() {
                override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
                    Log.d(TAG, "Advertising started successfully")
                    onStatusChanged?.invoke("Advertising started")
                }
                
                override fun onStartFailure(errorCode: Int) {
                    Log.e(TAG, "Advertising failed with error: $errorCode")
                    val userMessage = when (errorCode) {
                        AdvertiseCallback.ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> 
                            "Device doesn't support BLE advertising"
                        AdvertiseCallback.ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> 
                            "Too many apps using Bluetooth - try closing other apps"
                        AdvertiseCallback.ADVERTISE_FAILED_ALREADY_STARTED -> 
                            "Already advertising"
                        AdvertiseCallback.ADVERTISE_FAILED_DATA_TOO_LARGE -> 
                            "Bluetooth data error"
                        AdvertiseCallback.ADVERTISE_FAILED_INTERNAL_ERROR -> 
                            "Bluetooth error - try turning Bluetooth off/on"
                        else -> "Can't start chat - check Bluetooth is on"
                    }
                    onStatusChanged?.invoke(userMessage)
                }
            })
        }
    }
    
    /**
     * Stop advertising
     */
    fun stopAdvertising() {
        bluetoothLeAdvertiser?.stopAdvertising(object : AdvertiseCallback() {})
    }
    
    /**
     * Start scanning for other devices
     */
    fun startScanning() {
        bluetoothLeScanner?.let { scanner ->
            val settings = ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .build()
            
            val filters = listOf(
                ScanFilter.Builder()
                    .setServiceUuid(ParcelUuid(SERVICE_UUID))
                    .build()
            )
            
            scanner.startScan(filters, settings, scanCallback)
            onStatusChanged?.invoke("Scanning for peers...")
            
            // Stop scanning after period
            scope.launch {
                delay(SCAN_PERIOD)
                stopScanning()
            }
        }
    }
    
    /**
     * Stop scanning
     */
    fun stopScanning() {
        bluetoothLeScanner?.stopScan(scanCallback)
    }
    
    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device
            if (!connectedDevices.containsKey(device.address)) {
                connectToDevice(device)
            }
        }
        
        override fun onScanFailed(errorCode: Int) {
            Log.e(TAG, "Scan failed with error: $errorCode")
            onStatusChanged?.invoke("Scan failed")
        }
    }
    
    /**
     * Connect to a discovered device
     */
    private fun connectToDevice(device: BluetoothDevice) {
        val gatt = device.connectGatt(this, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        Log.d(TAG, "Connected to GATT server: ${device.address}")
                        gatt.discoverServices()
                        gattClients[device.address] = gatt
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        Log.d(TAG, "Disconnected from GATT server: ${device.address}")
                        gattClients.remove(device.address)
                        gatt.close()
                    }
                }
            }
            
            override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    Log.d(TAG, "Services discovered for ${device.address}")
                }
            }
        })
    }
    
    /**
     * Handle incoming data from a peer
     */
    private fun handleIncomingData(device: BluetoothDevice, data: ByteArray) {
        scope.launch {
            try {
                // Decrypt data
                val decryptedData = encryptionManager.decrypt(
                    blechat.bambangp.vercel.app.crypto.EncryptedData.fromByteArray(data) ?: return@launch
                ) ?: return@launch
                
                // Parse message
                val message = Message.fromByteArray(decryptedData) ?: return@launch
                
                // Process through gossip protocol
                val peer = Peer(device.address, device.name ?: "Unknown", ByteArray(0))
                gossipProtocol.processIncomingMessage(message, peer)
                
            } catch (e: Exception) {
                Log.e(TAG, "Error handling incoming data", e)
            }
        }
    }
    
    /**
     * Send message to specific peer
     */
    private fun sendMessageToPeer(message: Message, peer: Peer) {
        scope.launch {
            try {
                val messageData = message.toByteArray()
                val encryptedData = encryptionManager.encrypt(messageData) ?: return@launch
                
                // Send via GATT if connected as client
                gattClients[peer.deviceAddress]?.let { gatt ->
                    val service = gatt.getService(SERVICE_UUID)
                    val characteristic = service?.getCharacteristic(CHARACTERISTIC_UUID_RX)
                    characteristic?.let {
                        it.value = encryptedData.toByteArray()
                        gatt.writeCharacteristic(it)
                    }
                }
                
                // Send via GATT server if connected as server
                connectedDevices[peer.deviceAddress]?.let { device ->
                    val service = gattServer?.getService(SERVICE_UUID)
                    val characteristic = service?.getCharacteristic(CHARACTERISTIC_UUID_TX)
                    characteristic?.let {
                        it.value = encryptedData.toByteArray()
                        gattServer?.notifyCharacteristicChanged(device, it, false)
                    }
                }
                
            } catch (e: Exception) {
                Log.e(TAG, "Error sending message to peer", e)
            }
        }
    }
    
    /**
     * Send a message (broadcast or private)
     */
    fun sendMessage(content: String, type: MessageType, targetId: String? = null) {
        val message = Message(
            content = content,
            senderId = deviceId,
            senderName = deviceName,
            type = type,
            targetId = targetId
        )
        
        val connectedPeers = connectedDevices.values.map { device ->
            Peer(device.address, device.name ?: "Unknown", ByteArray(0), 
                 System.currentTimeMillis(), true, device.address)
        }
        
        gossipProtocol.sendMessage(message, connectedPeers)
    }
    
    /**
     * Disconnect all devices
     */
    private fun disconnectAllDevices() {
        gattClients.values.forEach { it.disconnect() }
        gattClients.clear()
        connectedDevices.clear()
    }
    
    /**
     * Set callbacks
     */
    fun setOnMessageReceived(callback: (Message) -> Unit) {
        onMessageReceived = callback
    }
    
    fun setOnPeerConnected(callback: (Peer) -> Unit) {
        onPeerConnected = callback
    }
    
    fun setOnPeerDisconnected(callback: (Peer) -> Unit) {
        onPeerDisconnected = callback
    }
    
    fun setOnStatusChanged(callback: (String) -> Unit) {
        onStatusChanged = callback
    }
    
    /**
     * Get connected peers count
     */
    fun getConnectedPeersCount(): Int = connectedDevices.size
    
    /**
     * Get device info
     */
    fun getDeviceInfo(): Pair<String, String> = Pair(deviceId, deviceName)
}