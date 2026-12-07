package mp.android.candelum.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withTimeout
import java.util.UUID

@SuppressLint("MissingPermission")
class BleLightConnection(private val context: Context, private val device: BluetoothDevice) {
    private val tag = "BleLight"
    private var gatt: BluetoothGatt? = null
    private var service: BluetoothGattService? = null
    private var waiter: CompletableDeferred<Unit>? = null
    private var lastRead: ByteArray? = null

    private val _notifications = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val notifications: SharedFlow<String> = _notifications

    private val _closed = MutableStateFlow(false)
    val isClosed: StateFlow<Boolean> = _closed

    private fun complete(status: Int) {
        val w = waiter ?: return
        if (status == BluetoothGatt.GATT_SUCCESS) w.complete(Unit)
        else w.completeExceptionally(BleException("GATT error $status"))
    }

    private fun emitNotification(bytes: ByteArray?) {
        if (bytes == null) return
        _notifications.tryEmit(String(bytes, Charsets.UTF_8))
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            Log.d(tag, "state=$newState status=$status")
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> complete(status)
                BluetoothProfile.STATE_DISCONNECTED -> {
                    _closed.value = true
                    waiter?.completeExceptionally(BleDisconnectedException("Disconnected (status $status)"))
                }
            }
        }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            Log.d(tag, "mtu=$mtu"); complete(status)
        }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) = complete(status)
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray, status: Int) {
            lastRead = value; complete(status)
        }
        @Deprecated("Used below API 33")
        override fun onCharacteristicRead(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            lastRead = c.value; complete(status)
        }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = complete(status)
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) = complete(status)
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) =
            emitNotification(value)
        @Deprecated("Used below API 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) =
            emitNotification(c.value)
    }

    private suspend fun step(what: String, timeoutMs: Long = 10_000, issue: () -> Boolean) {
        val d = CompletableDeferred<Unit>()
        waiter = d
        if (!issue()) throw BleException("$what: could not start")
        try {
            withTimeout(timeoutMs) { d.await() }
        } catch (e: TimeoutCancellationException) {
            throw BleException("$what: timed out")
        }
    }

    suspend fun connect() {
        step("Connect", 15_000) {
            gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            gatt != null
        }
        gatt?.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
        delay(300)
        try { step("MTU") { gatt!!.requestMtu(247) } }
        catch (e: BleException) { Log.w(tag, "MTU not changed: ${e.message}") }
        step("Service discovery") { gatt!!.discoverServices() }
        service = gatt!!.getService(BleUuids.SERVICE) ?: throw BleException("This is not a Candelum light")
    }

    suspend fun readId(): String {
        val c = characteristic(BleUuids.ID)
        step("Read id") { gatt!!.readCharacteristic(c) }
        val bytes = lastRead ?: throw BleException("Light returned an empty id")
        return String(bytes, Charsets.UTF_8).trim { it.isWhitespace() || it == '\u0000' }
    }

    // Null when STATUS has no read property or is empty.
    suspend fun readStatus(): String? {
        val c = characteristic(BleUuids.STATUS)
        if (c.properties and BluetoothGattCharacteristic.PROPERTY_READ == 0) return null
        lastRead = null
        return try {
            step("Read status") { gatt!!.readCharacteristic(c) }
            lastRead?.let { String(it, Charsets.UTF_8) }?.takeIf { it.isNotBlank() }
        } catch (e: BleException) { null }
    }

    suspend fun enableStatusNotifications() {
        val c = characteristic(BleUuids.STATUS)
        if (!gatt!!.setCharacteristicNotification(c, true)) throw BleException("Cannot enable notifications")
        val cccd = c.getDescriptor(CCCD) ?: throw BleException("STATUS has no CCCD descriptor")
        step("Enable notifications") { writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) }
    }

    suspend fun writeCommand(text: String) {
        val c = characteristic(BleUuids.CMD)
        val data = text.toByteArray(Charsets.UTF_8)
        if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) {
            step("Write command") { write(c, data, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) }
        } else {
            if (!write(c, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE))
                throw BleException("Write command: could not start")
        }
    }

    // The light restarts right after accepting the data, so a disconnect during the write is treated as accepted.
    suspend fun writeProvisioning(json: String) {
        val c = characteristic(BleUuids.PROV)
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        try {
            step("Write provisioning", 15_000) { write(c, json.toByteArray(Charsets.UTF_8), type) }
        } catch (e: BleDisconnectedException) {
            Log.w(tag, "Disconnected during provisioning write, assuming accepted")
        }
    }

    private fun write(c: BluetoothGattCharacteristic, data: ByteArray, type: Int): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            gatt!!.writeCharacteristic(c, data, type) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                c.writeType = type
                c.value = data
                gatt!!.writeCharacteristic(c)
            }
        }

    private fun writeDescriptor(d: BluetoothGattDescriptor, value: ByteArray): Boolean =
        if (Build.VERSION.SDK_INT >= 33) {
            gatt!!.writeDescriptor(d, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            run {
                d.value = value
                gatt!!.writeDescriptor(d)
            }
        }

    private fun characteristic(uuid: UUID): BluetoothGattCharacteristic =
        service?.getCharacteristic(uuid) ?: throw BleException("Missing characteristic $uuid")

    fun close() {
        _closed.value = true
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
    }

    private companion object {
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}