package mp.android.candelum.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

class BleException(message: String) : Exception(message)
class BleDisconnectedException(message: String) : Exception(message)

class BleScanner(context: Context) {
    private val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter

    val isBluetoothOn: Boolean get() = adapter?.isEnabled == true

    @SuppressLint("MissingPermission")
    fun scan(): Flow<List<BleLight>> = callbackFlow {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            close(BleException("Bluetooth is turned off"))
            return@callbackFlow
        }
        val found = LinkedHashMap<String, BleLight>()

        fun handle(r: ScanResult) {
            val record = r.scanRecord
            val name = record?.deviceName ?: r.device.name.orEmpty()
            val hasService = record?.serviceUuids?.contains(ParcelUuid(BleUuids.SERVICE)) == true
            if (!hasService && !name.startsWith("Candelum-")) return
            val address = r.device.address
            if (found.containsKey(address)) return
            found[address] = BleLight(address, name.ifBlank { address }, r.rssi, r.device)
            trySend(found.values.sortedByDescending { it.rssi })
        }

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = handle(result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::handle)
            override fun onScanFailed(errorCode: Int) { close(BleException("Scan failed (code $errorCode)")) }
        }
        scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), callback)
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    @SuppressLint("MissingPermission")
    fun advertisements(): Flow<BleLight> = callbackFlow {
        val scanner = adapter?.bluetoothLeScanner
        if (scanner == null) {
            close(BleException("Bluetooth is turned off"))
            return@callbackFlow
        }
        fun emit(r: ScanResult) {
            val name = r.scanRecord?.deviceName ?: r.device.name.orEmpty()
            trySend(BleLight(r.device.address, name.ifBlank { r.device.address }, r.rssi, r.device))
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) = emit(result)
            override fun onBatchScanResults(results: MutableList<ScanResult>) = results.forEach(::emit)
            override fun onScanFailed(errorCode: Int) { close(BleException("Scan failed (code $errorCode)")) }
        }
        val filters = listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(BleUuids.SERVICE)).build())
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(filters, settings, callback)
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }
}