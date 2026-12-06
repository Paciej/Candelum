package mp.android.candelum.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import java.util.UUID

@SuppressLint("MissingPermission")
class BleLightConnection(private val context: Context, private val device: BluetoothDevice) {
    private val tag = "BleLight"
    private var gatt: BluetoothGatt? = null
    private var service: BluetoothGattService? = null
    private var waiter: CompletableDeferred<Unit>? = null
    private var lastRead: ByteArray? = null

    private fun complete(status: Int) {
        val w = waiter ?: return
        if (status == BluetoothGatt.GATT_SUCCESS) w.complete(Unit)
        else w.completeExceptionally(BleException("GATT error $status"))
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            Log.d(tag, "state=$newState status=$status")
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> complete(status)
                BluetoothProfile.STATE_DISCONNECTED ->
                    waiter?.completeExceptionally(BleDisconnectedException("Disconnected (status $status)"))
            }
        }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            Log.d(tag, "mtu=$mtu")
            complete(status)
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
        delay(300)
        step("MTU") { gatt!!.requestMtu(247) }
        step("Service discovery") { gatt!!.discoverServices() }
        service = gatt!!.getService(BleUuids.SERVICE) ?: throw BleException("This is not a Candelum light")
    }

    suspend fun readId(): String {
        val c = characteristic(BleUuids.ID)
        step("Read id") { gatt!!.readCharacteristic(c) }
        val bytes = lastRead ?: throw BleException("Light returned an empty id")
        return String(bytes, Charsets.UTF_8).trim() { it.isWhitespace() || it == '\u0000'}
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

    private fun characteristic(uuid: UUID): BluetoothGattCharacteristic =
        service?.getCharacteristic(uuid) ?: throw BleException("Missing characteristic $uuid")

    fun close() {
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
    }
}