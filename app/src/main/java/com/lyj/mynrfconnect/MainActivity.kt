package com.lyj.mynrfconnect

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import java.util.*

class MainActivity : ComponentActivity() {

    private val TAG = "BLE_APP_REVISED"
    private val SCAN_PERIOD: Long = 10000 // Stop scanning after 10 seconds.
    private var bluetoothGatt: BluetoothGatt? = null
    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothManager.adapter
    }
    private val bleScanner: BluetoothLeScanner? by lazy {
        bluetoothAdapter?.bluetoothLeScanner
    }
    private var scanning = false
    private val handler = Handler(Looper.getMainLooper())
    private var connectedDevice: BluetoothDevice? = null

    // Replace with your actual nRF52840 service and characteristic UUIDs
    private val SERVICE_UUID = UUID.fromString("12345678-1234-5678-1234-56789abcdef0")
    private val CHARACTERISTIC_UUID = UUID.fromString("12345678-1234-5678-1234-56789abcdef1")
    // Standard Bluetooth GATT descriptor for Client Characteristic Configuration (CCC)
    private val CCC_DESCRIPTOR_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    // --- Permission Handling ---
    private val requestPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            var allPermissionsGranted = true
            permissions.entries.forEach {
                if (!it.value) {
                    allPermissionsGranted = false
                    Log.e(TAG, "Permission not granted: ${it.key}")
                }
            }
            if (allPermissionsGranted) {
                Log.i(TAG, "All required permissions granted.")
                startBleScan()
            } else {
                Log.e(TAG, "Not all permissions were granted. BLE functionality will be limited.")
                // Handle the case where permissions are not granted (e.g., show a message to the user)
            }
        }

    private fun hasRequiredBluetoothPermissions(): Boolean {
        val requiredPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION) // For older Android versions
        }
        return requiredPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestRelevantBluetoothPermissions() {
        val permissionsToRequest = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.BLUETOOTH_SCAN)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        } else {
            // For Android versions prior to S, ACCESS_FINE_LOCATION is needed for BLE scanning.
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                permissionsToRequest.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
        }

        if (permissionsToRequest.isNotEmpty()) {
            requestPermissionsLauncher.launch(permissionsToRequest.toTypedArray())
        } else {
            Log.i(TAG, "All necessary permissions already granted.")
            startBleScan()
        }
    }

    // --- BLE Callbacks ---
    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission") // Permissions are checked before calling startBleScan
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            super.onScanResult(callbackType, result)
            Log.i(TAG, "Device found: ${result.device.name ?: "Unnamed"} - ${result.device.address}")
            // Replace "My_nRF52840" with the actual name of your target device or use other filters
            if (result.device.name == "My_nRF52840") {
                Log.i(TAG, "STOP BLE SCAN By Fond device !!!")
                stopBleScan()
                connectToDevice(result.device)
            }
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>?) {
            super.onBatchScanResults(results)
            Log.d(TAG, "Batch scan results: ${results?.size}")
        }

        override fun onScanFailed(errorCode: Int) {
            super.onScanFailed(errorCode)
            Log.e(TAG, "Scan failed with error code: $errorCode")
            scanning = false
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission") // Permissions are checked before calling connectToDevice
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val deviceAddress = gatt.device.address
            if (status == BluetoothGatt.GATT_SUCCESS) {
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    Log.i(TAG, "Successfully connected to $deviceAddress")
                    bluetoothGatt = gatt // Store the gatt instance
                    connectedDevice = gatt.device
                    // Discover services after successful connection
                    gatt.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    Log.i(TAG, "Successfully disconnected from $deviceAddress")
                    gatt.close() // Important: close GATT client when disconnected
                    bluetoothGatt = null
                    connectedDevice = null
                    // You might want to attempt a reconnect here or update UI
                }
            } else {
                Log.w(TAG, "Error $status encountered for $deviceAddress! Disconnecting...")
                gatt.close()
                bluetoothGatt = null
                connectedDevice = null
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.i(TAG, "Services discovered for ${gatt.device.address}")
                val service = gatt.getService(SERVICE_UUID)
                if (service == null) {
                    Log.e(TAG, "Service $SERVICE_UUID not found on ${gatt.device.address}")
                    disconnectFromDevice() // Or handle appropriately
                    return
                }
                val characteristic = service.getCharacteristic(CHARACTERISTIC_UUID)
                if (characteristic == null) {
                    Log.e(TAG, "Characteristic $CHARACTERISTIC_UUID not found in service $SERVICE_UUID")
                    disconnectFromDevice() // Or handle appropriately
                    return
                }
                enableNotifications(gatt, characteristic)
            } else {
                Log.w(TAG, "Service discovery failed with status $status for ${gatt.device.address}")
            }
        }

        @Deprecated("Used natively in Android 12 and lower")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            super.onCharacteristicChanged(gatt, characteristic)
            handleCharacteristicChange(characteristic)
        }

        // Use this callback for Android 13+
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            super.onCharacteristicChanged(gatt, characteristic, value)
            handleCharacteristicChange(characteristic, value)
        }

        private fun handleCharacteristicChange(characteristic: BluetoothGattCharacteristic, value: ByteArray? = null) {
            val data = value ?: characteristic.value // Use new value if available, else old way
            if (characteristic.uuid == CHARACTERISTIC_UUID) {
                Log.i(TAG, "Notification received from ${characteristic.uuid}: ${data.toHexString()}")
                // Process your received data here
            }
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt,
            descriptor: BluetoothGattDescriptor,
            status: Int
        ) {
            super.onDescriptorWrite(gatt, descriptor, status)
            if (status == BluetoothGatt.GATT_SUCCESS) {
                if (descriptor.uuid == CCC_DESCRIPTOR_UUID &&
                    descriptor.characteristic.uuid == CHARACTERISTIC_UUID) {
                    if (Arrays.equals(descriptor.value, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)) {
                        Log.i(TAG, "Notifications enabled for ${descriptor.characteristic.uuid}")
                    } else if (Arrays.equals(descriptor.value, BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)) {
                        Log.i(TAG, "Indications enabled for ${descriptor.characteristic.uuid}")
                    } else if (Arrays.equals(descriptor.value, BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE)) {
                        Log.i(TAG, "Notifications/Indications disabled for ${descriptor.characteristic.uuid}")
                    }
                }
            } else {
                Log.e(TAG, "Failed to write descriptor ${descriptor.uuid} with status $status")
            }
        }
    }

    // --- BLE Operations ---

    @SuppressLint("MissingPermission") // Permissions checked by requestRelevantBluetoothPermissions
    private fun startBleScan() {
        if (!hasRequiredBluetoothPermissions()) {
            Log.e(TAG, "Cannot start scan: Missing required permissions.")
            requestRelevantBluetoothPermissions() // Request them again if somehow missed
            return
        }

        if (bluetoothAdapter == null || !bluetoothAdapter!!.isEnabled) {
            Log.e(TAG, "Bluetooth is not enabled or not available.")
            // Optionally, prompt the user to enable Bluetooth
            // val enableBtIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            // startActivityForResult(enableBtIntent, REQUEST_ENABLE_BT) // Old way, consider new ActivityResult API
            return
        }

        Log.i(TAG, "Bluetooth is enabled.")

        if (scanning) {
            Log.i(TAG, "Scan already in progress.")
            return
        }

        // Stops scanning after a pre-defined scan period.
        handler.postDelayed({
            if (scanning) { // Check if still scanning before stopping
                Log.i(TAG, "STOP BLE SCAN By Timeout !!!")
                stopBleScan()
            }
        }, SCAN_PERIOD)

        scanning = true
        val scanFilters = listOf(
            ScanFilter.Builder()
                // You can filter by service UUID if your device advertises it
                // .setServiceUuid(ParcelUuid(SERVICE_UUID))
                // Or filter by device name (less reliable as name can change or be null)
                // .setDeviceName("My_nRF52840")
                .build()
        )
        val scanSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_BALANCED) // Or other modes like SCAN_MODE_BALANCED
            .build()

        bleScanner?.startScan(null, scanSettings, scanCallback)
        Log.i(TAG, "BLE scan started.")
    }

    @SuppressLint("MissingPermission") // Permissions checked by requestRelevantBluetoothPermissions
    private fun stopBleScan() {
        if (!hasRequiredBluetoothPermissions() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Log.e(TAG, "Cannot stop scan: Missing BLUETOOTH_SCAN permission.")
            // Don't proceed if permission is missing to avoid crash
            return
        }
        if (scanning) {
            bleScanner?.stopScan(scanCallback)
            scanning = false
            Log.i(TAG, "BLE scan stopped.")
        }
        handler.removeCallbacksAndMessages(null) // Remove any pending stop scan runnables
    }

    @SuppressLint("MissingPermission") // Permissions checked by requestRelevantBluetoothPermissions
    private fun connectToDevice(device: BluetoothDevice) {
        if (!hasRequiredBluetoothPermissions() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Log.e(TAG, "Cannot connect: Missing BLUETOOTH_CONNECT permission.")
            return
        }
        Log.i(TAG, "Connecting to device: ${device.address}")
        // Ensure only one active GATT connection for this app instance
        if (bluetoothGatt != null && connectedDevice?.address == device.address) {
            Log.w(TAG, "Already connected or attempting to connect to ${device.address}")
            return
        } else if (bluetoothGatt != null) {
            Log.w(TAG, "Closing previous GATT connection to ${connectedDevice?.address}")
            bluetoothGatt?.close() // Close any existing connection first
            bluetoothGatt = null
            connectedDevice = null
        }
        // device.connectGatt(context, autoConnect, callback, transport)
        // For Android M and above, you can specify BluetoothDevice.TRANSPORT_LE
        bluetoothGatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    @SuppressLint("MissingPermission") // Permissions checked by requestRelevantBluetoothPermissions
    private fun enableNotifications(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        if (!hasRequiredBluetoothPermissions() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Log.e(TAG, "Cannot enable notifications: Missing BLUETOOTH_CONNECT permission.")
            return
        }

        val cccd = characteristic.getDescriptor(CCC_DESCRIPTOR_UUID)
        if (cccd == null) {
            Log.e(TAG, "CCC Descriptor not found for characteristic ${characteristic.uuid}")
            return
        }

        // Check if characteristic supports notifications or indications
        val properties = characteristic.properties
        val canNotify = (properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) > 0
        val canIndicate = (properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) > 0

        if (!canNotify && !canIndicate) {
            Log.e(TAG, "Characteristic ${characteristic.uuid} does not support notifications or indications.")
            return
        }

        if (!gatt.setCharacteristicNotification(characteristic, true)) {
            Log.e(TAG, "Failed to enable notifications locally for ${characteristic.uuid}")
            return
        }

        val payload = when {
            canNotify -> BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            canIndicate -> BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            else -> {
                Log.e(TAG, "Characteristic ${characteristic.uuid} supports neither notification nor indication.")
                return
            }
        }
        cccd.value = payload
        val success = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) // For Android 13+
            // The return value of writeDescriptor indicates if the operation was initiated successfully.
            // The actual result will be in onDescriptorWrite callback.
            // For simplicity, we assume initiation is success here.
            // In a production app, you might want to track this.
            true // Assume initiated
        } else {
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(cccd)
        }
        if(success) {
            Log.i(TAG, "Writing CCCD to enable ${if (canNotify) "notifications" else "indications"} for ${characteristic.uuid}")
        } else {
            Log.e(TAG, "Failed to initiate write CCCD for ${characteristic.uuid}")
        }
    }


    @SuppressLint("MissingPermission") // Permissions checked by requestRelevantBluetoothPermissions
    fun disconnectFromDevice() {
        if (!hasRequiredBluetoothPermissions() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Log.e(TAG, "Cannot disconnect: Missing BLUETOOTH_CONNECT permission.")
            return
        }
        Log.i(TAG, "Disconnecting from device: ${bluetoothGatt?.device?.address}")
        bluetoothGatt?.disconnect()
        // gatt.close() will be called in onConnectionStateChange when STATE_DISCONNECTED
    }

    // --- Activity Lifecycle ---
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No UI for this minimal example, but you'd typically setContentView here

        if (bluetoothAdapter == null) {
            Log.e(TAG, "Bluetooth not supported on this device.")
            finish() // Close the app if Bluetooth is not supported
            return
        }

        // Request permissions when the activity is created
        requestRelevantBluetoothPermissions()

        // You could also add a button to start scanning instead of auto-starting
        // For this minimal example, we'll try to start scan if permissions are granted.
        // The actual scan start is now handled in the permission result callback.
    }


    override fun onStop() {
        super.onStop()
        // Stop scanning when the app is no longer visible to save power,
        // unless you have a good reason to scan in the background (which requires more setup).
        if (scanning) {
            Log.i(TAG, "STOP BLE SCAN By OnStop() !!!")
            stopBleScan()
        }
    }

    @SuppressLint("MissingPermission")
    override fun onDestroy() {
        super.onDestroy()
        Log.i(TAG, "onDestroy called, closing GATT connection.")
        // Make sure to close the GATT connection when the Activity is destroyed
        bluetoothGatt?.close()
        bluetoothGatt = null
        handler.removeCallbacksAndMessages(null) // Clean up handler
    }

    // Helper extension function
    fun ByteArray.toHexString(): String =
        joinToString(separator = " ", prefix = "0x") { String.format("%02X", it) }
}
