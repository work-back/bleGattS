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
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.lyj.mynrfconnect.ui.theme.MynRFConnectTheme
import java.util.*

class DeviceDetailActivity : ComponentActivity() {

    private val TAG = "DeviceDetailActivity"
    private var bluetoothGatt: BluetoothGatt? = null
    private val bluetoothAdapter: BluetoothAdapter? by lazy {
        val bluetoothManager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        bluetoothManager.adapter
    }

    // 连接状态
    private val _connectionState = mutableStateOf(ConnectionState.DISCONNECTED)
    private val _deviceServices = mutableStateOf<List<BluetoothGattService>>(emptyList())
    private val _isConnecting = mutableStateOf(false)
    
    // BOND配对选项状态
    private val _enableBond = mutableStateOf(false) // 默认不勾选

    // 设备信息（从Intent获取）
    private lateinit var deviceAddress: String
    private lateinit var deviceName: String
    private var deviceRssi: Int = 0

    // 连接状态枚举
    enum class ConnectionState {
        DISCONNECTED,
        CONNECTING,
        CONNECTED,
        DISCONNECTING
    }

    // UUID常量
    private val SERVICE_UUID = UUID.fromString("12345678-1234-5678-1234-56789abcdef0")
    private val CHARACTERISTIC_UUID = UUID.fromString("12345678-1234-5678-1234-56789abcdef1")
    private val CCC_DESCRIPTOR_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

    private fun hasRequiredBluetoothPermissions(): Boolean {
        val requiredPermissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        return requiredPermissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            val deviceAddress = gatt.device.address
            if (status == BluetoothGatt.GATT_SUCCESS) {
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        Log.i(TAG, "Successfully connected to $deviceAddress")
                        bluetoothGatt = gatt
                        _connectionState.value = ConnectionState.CONNECTED
                        _isConnecting.value = false
                        // 发现服务
                        gatt.discoverServices()
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        Log.i(TAG, "Successfully disconnected from $deviceAddress")
                        gatt.close()
                        bluetoothGatt = null
                        _connectionState.value = ConnectionState.DISCONNECTED
                        _isConnecting.value = false
                        _deviceServices.value = emptyList()
                    }
                }
            } else {
                Log.w(TAG, "Error $status encountered for $deviceAddress! Disconnecting...")
                gatt.close()
                bluetoothGatt = null
                _connectionState.value = ConnectionState.DISCONNECTED
                _isConnecting.value = false
                _deviceServices.value = emptyList()
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                Log.i(TAG, "Services discovered for ${gatt.device.address}")
                _deviceServices.value = gatt.services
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

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            super.onCharacteristicChanged(gatt, characteristic, value)
            handleCharacteristicChange(characteristic, value)
        }

        private fun handleCharacteristicChange(characteristic: BluetoothGattCharacteristic, value: ByteArray? = null) {
            val data = value ?: characteristic.value
            Log.i(TAG, "Characteristic changed: ${characteristic.uuid}, data: ${data.toHexString()}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun connectToDevice() {
        if (!hasRequiredBluetoothPermissions()) {
            Log.e(TAG, "Missing required Bluetooth permissions")
            return
        }

        val device = bluetoothAdapter?.getRemoteDevice(deviceAddress)
        if (device == null) {
            Log.e(TAG, "Device not found: $deviceAddress")
            return
        }

        _connectionState.value = ConnectionState.CONNECTING
        _isConnecting.value = true

        bluetoothGatt?.close()
        bluetoothGatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    @SuppressLint("MissingPermission")
    private fun disconnectFromDevice() {
        if (!hasRequiredBluetoothPermissions()) {
            Log.e(TAG, "Missing required Bluetooth permissions")
            return
        }

        _connectionState.value = ConnectionState.DISCONNECTING
        bluetoothGatt?.disconnect()
    }

    @SuppressLint("MissingPermission")
    private fun pairWithDevice() {
        if (!hasRequiredBluetoothPermissions()) {
            Log.e(TAG, "Missing required Bluetooth permissions")
            return
        }

        val device = bluetoothAdapter?.getRemoteDevice(deviceAddress)
        if (device != null) {
            if (_enableBond.value) {
                // 如果勾选了BOND，则先进行配对
                if (device.bondState == BluetoothDevice.BOND_NONE) {
                    Log.i(TAG, "BOND enabled - Initiating pairing with device: $deviceAddress")
                    val success = device.createBond()
                    if (success) {
                        Log.i(TAG, "Bond creation initiated successfully")
                        // 配对成功后会通过系统回调自动连接，这里暂时不直接连接
                    } else {
                        Log.e(TAG, "Failed to initiate bond creation")
                        connectToDevice() // 配对失败则直接连接
                    }
                } else {
                    Log.i(TAG, "Device already bonded: $deviceAddress")
                    connectToDevice()
                }
            } else {
                // 如果未勾选BOND，则直接连接
                Log.i(TAG, "BOND disabled - Connecting directly without pairing")
                connectToDevice()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 从Intent获取设备信息
        deviceAddress = intent.getStringExtra("device_address") ?: ""
        deviceName = intent.getStringExtra("device_name") ?: "未知设备"
        deviceRssi = intent.getIntExtra("device_rssi", 0)

        if (deviceAddress.isEmpty()) {
            Log.e(TAG, "Device address is empty")
            finish()
            return
        }

        setContent {
            MynRFConnectTheme {
                DeviceDetailScreen()
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun DeviceDetailScreen() {
        val connectionState by _connectionState
        val deviceServices by _deviceServices
        val isConnecting by _isConnecting
        val enableBond by _enableBond
        val scrollState = rememberScrollState()

        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("设备详情") },
                    navigationIcon = {
                        IconButton(onClick = { finish() }) {
                            Icon(Icons.Default.ArrowBack, contentDescription = "返回")
                        }
                    }
                )
            }
        ) { paddingValues ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .padding(16.dp)
                    .verticalScroll(scrollState)
            ) {
                // 设备基本信息卡片
                DeviceInfoCard(
                    deviceName = deviceName,
                    deviceAddress = deviceAddress,
                    deviceRssi = deviceRssi,
                    connectionState = connectionState
                )

                Spacer(modifier = Modifier.height(16.dp))

                // 连接控制按钮
                ConnectionControlButtons(
                    connectionState = connectionState,
                    isConnecting = isConnecting,
                    enableBond = enableBond,
                    onConnect = { connectToDevice() },
                    onDisconnect = { disconnectFromDevice() },
                    onPair = { pairWithDevice() },
                    onBondToggle = { _enableBond.value = it }
                )

                Spacer(modifier = Modifier.height(16.dp))

                // 服务列表
                if (deviceServices.isNotEmpty()) {
                    ServicesCard(services = deviceServices)
                }
            }
        }
    }

    @Composable
    fun DeviceInfoCard(
        deviceName: String,
        deviceAddress: String,
        deviceRssi: Int,
        connectionState: ConnectionState
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp)
            ) {
                Text(
                    text = "设备信息",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                DeviceInfoRow("设备名称", deviceName)
                DeviceInfoRow("MAC地址", deviceAddress)
                DeviceInfoRow("信号强度", "$deviceRssi dBm")
                
                val stateText = when (connectionState) {
                    ConnectionState.DISCONNECTED -> "未连接"
                    ConnectionState.CONNECTING -> "连接中..."
                    ConnectionState.CONNECTED -> "已连接"
                    ConnectionState.DISCONNECTING -> "断开中..."
                }
                val stateColor = when (connectionState) {
                    ConnectionState.DISCONNECTED -> MaterialTheme.colorScheme.error
                    ConnectionState.CONNECTING -> MaterialTheme.colorScheme.primary
                    ConnectionState.CONNECTED -> Color(0xFF4CAF50)
                    ConnectionState.DISCONNECTING -> MaterialTheme.colorScheme.primary
                }
                
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "连接状态:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = stateText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = stateColor,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }

    @Composable
    fun DeviceInfoRow(label: String, value: String) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "$label:",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
        }
    }

    @Composable
    fun ConnectionControlButtons(
        connectionState: ConnectionState,
        isConnecting: Boolean,
        enableBond: Boolean,
        onConnect: () -> Unit,
        onDisconnect: () -> Unit,
        onPair: () -> Unit,
        onBondToggle: (Boolean) -> Unit
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp)
            ) {
                Text(
                    text = "连接控制",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 16.dp)
                )

                // BOND配对选项
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = enableBond,
                        onCheckedChange = onBondToggle,
                        enabled = connectionState == ConnectionState.DISCONNECTED && !isConnecting
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "启用BOND配对",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = if (enableBond) "已启用" else "已禁用",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (enableBond) Color(0xFF4CAF50) else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                when (connectionState) {
                    ConnectionState.DISCONNECTED -> {
                        Button(
                            onClick = onPair,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            enabled = !isConnecting
                        ) {
                            if (isConnecting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(if (enableBond) "BOND配对并连接" else "直接连接")
                        }
                    }
                    ConnectionState.CONNECTING -> {
                        Button(
                            onClick = { },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            enabled = false
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("连接中...")
                        }
                    }
                    ConnectionState.CONNECTED -> {
                        Button(
                            onClick = onDisconnect,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text("断开连接")
                        }
                    }
                    ConnectionState.DISCONNECTING -> {
                        Button(
                            onClick = { },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                            enabled = false
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("断开中...")
                        }
                    }
                }
            }
        }
    }

    @Composable
    fun ServicesCard(services: List<BluetoothGattService>) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
        ) {
            Column(
                modifier = Modifier.padding(16.dp)
            ) {
                Text(
                    text = "发现的服务 (${services.size})",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                services.forEach { service ->
                    ServiceItem(service = service)
                    if (service != services.last()) {
                        Divider(modifier = Modifier.padding(vertical = 8.dp))
                    }
                }
            }
        }
    }

    @Composable
    fun ServiceItem(service: BluetoothGattService) {
        Column {
            Text(
                text = "服务: ${service.uuid}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            
            service.characteristics.forEach { characteristic ->
                Text(
                    text = "  特征: ${characteristic.uuid}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, bottom = 2.dp)
                )
                
                val properties = mutableListOf<String>()
                if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_READ != 0) {
                    properties.add("读")
                }
                if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
                    properties.add("写")
                }
                if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0) {
                    properties.add("通知")
                }
                if (characteristic.properties and BluetoothGattCharacteristic.PROPERTY_INDICATE != 0) {
                    properties.add("指示")
                }
                
                if (properties.isNotEmpty()) {
                    Text(
                        text = "    属性: ${properties.joinToString(", ")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 32.dp, bottom = 4.dp)
                    )
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    override fun onDestroy() {
        super.onDestroy()
        Log.i(TAG, "onDestroy called, closing GATT connection.")
        bluetoothGatt?.close()
        bluetoothGatt = null
    }

    // Helper extension function
    fun ByteArray.toHexString(): String =
        joinToString(separator = " ", prefix = "0x") { String.format("%02X", it) }
}
