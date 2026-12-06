package mp.android.candelum.ble

import android.bluetooth.BluetoothDevice
import java.util.UUID

object BleUuids {
    val SERVICE: UUID = UUID.fromString("c4a1e000-7b0d-4f3a-9c21-5d8e0f1a2b30")
    val PROV: UUID = UUID.fromString("c4a1e001-7b0d-4f3a-9c21-5d8e0f1a2b30")
    val CMD: UUID = UUID.fromString("c4a1e002-7b0d-4f3a-9c21-5d8e0f1a2b30")
    val STATUS: UUID = UUID.fromString("c4a1e003-7b0d-4f3a-9c21-5d8e0f1a2b30")
    val ID: UUID = UUID.fromString("c4a1e004-7b0d-4f3a-9c21-5d8e0f1a2b30")
}

data class BleLight(val address: String, val name: String, val rssi: Int, val device: BluetoothDevice)