package mp.android.candelum.ble

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mp.android.candelum.light.LightCommand
import mp.android.candelum.mqtt.DeviceEvent
import java.util.concurrent.ConcurrentHashMap

class BleLightManager(
    private val context: Context,
    private val scanner: BleScanner,
    private val scope: CoroutineScope,
) {

    private class Pending(val text: String, val done: CompletableDeferred<Result<Unit>>)

    private class Session(val id: String, val conn: BleLightConnection) {
        val lock = Any()
        val pending = LinkedHashMap<String, Pending>()
        val wake = Channel<Unit>(Channel.CONFLATED)
        @Volatile var lastUsed = SystemClock.elapsedRealtime()
        var worker: Job? = null

        fun failAll(error: Exception) {
            val items = synchronized(lock) { pending.values.toList().also { pending.clear() } }
            items.forEach { it.done.complete(Result.failure(error)) }
        }
    }

    private val tag = "BleLights"
    private val addressToId = ConcurrentHashMap<String, String>()
    private val seen = ConcurrentHashMap<String, Long>()
    private val devices = ConcurrentHashMap<String, BluetoothDevice>()
    private val retryAfter = ConcurrentHashMap<String, Long>()
    private val opening = ConcurrentHashMap.newKeySet<String>()
    private val sessions = ConcurrentHashMap<String, Session>()
    private val connectLock = Mutex()
    private val knownIds = MutableStateFlow<Set<String>>(emptySet())

    private val _reachable = MutableStateFlow<Set<String>>(emptySet())
    val reachable: StateFlow<Set<String>> = _reachable

    private val _events = MutableSharedFlow<DeviceEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<DeviceEvent> = _events

    private var scanJob: Job? = null
    private var tickJob: Job? = null

    fun setKnownIds(ids: Set<String>) { knownIds.value = ids }

    fun start() {
        if (scanJob?.isActive == true) return
        scanJob = scope.launch {
            while (isActive) {
                try {
                    scanner.advertisements().collect { onAdvertisement(it) }
                } catch (e: BleException) {
                    Log.w(tag, "Scan: ${e.message}")
                } catch (e: SecurityException) {
                    Log.w(tag, "Scan: missing permission")
                }
                delay(5_000)
            }
        }
        tickJob = scope.launch {
            while (isActive) { refreshReachable(); delay(2_000) }
        }
    }

    fun stop() {
        scanJob?.cancel(); tickJob?.cancel()
        sessions.values.forEach { it.conn.close() }
        sessions.clear()
        _reachable.value = emptySet()
    }

    suspend fun send(id: String, command: LightCommand): Result<Unit> {
        val text = BleCommandEncoder.encode(command)
        val key = text.substringBefore(':')
        var last: Exception = BleException("Unknown BLE error")
        repeat(2) {
            try {
                val s = session(id)
                val done = CompletableDeferred<Result<Unit>>()
                synchronized(s.lock) {
                    // A newer command of the same kind replaces the waiting one.
                    s.pending.put(key, Pending(text, done))
                        ?.done?.complete(Result.success(Unit))
                }
                s.wake.trySend(Unit)
                val result = done.await()
                if (result.isSuccess) {
                    s.lastUsed = SystemClock.elapsedRealtime()
                    if (key == "retrywifi") forget(id)
                    return result
                }
                last = result.exceptionOrNull() as? Exception ?: last
                sessions.remove(id)?.conn?.close()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                sessions.remove(id)?.conn?.close()
            }
        }
        return Result.failure(last)
    }

    private fun isFresh(address: String) =
        SystemClock.elapsedRealtime() - (seen[address] ?: 0L) < STALE_MS

    private fun refreshReachable() {
        val ids = HashSet<String>()
        seen.keys.forEach { addr -> if (isFresh(addr)) addressToId[addr]?.let(ids::add) }
        sessions.forEach { (id, s) -> if (!s.conn.isClosed.value) ids.add(id) }
        _reachable.value = ids
    }

    private fun forget(id: String) {
        sessions.remove(id)?.conn?.close()
        addressToId.entries.filter { it.value == id }.forEach {
            seen.remove(it.key)
            retryAfter[it.key] = SystemClock.elapsedRealtime() + 8_000L
        }
        refreshReachable()
    }

    private fun onAdvertisement(light: BleLight) {
        val address = light.address
        seen[address] = SystemClock.elapsedRealtime()
        devices[address] = light.device

        val id = addressToId[address]
        if (id != null) {
            if (id !in knownIds.value) return
            val existing = sessions[id]
            if (existing != null && !existing.conn.isClosed.value) return
        }
        if (SystemClock.elapsedRealtime() < (retryAfter[address] ?: 0L)) return
        if (!opening.add(address)) return
        scope.launch {
            try { open(address, light.device) } finally { opening.remove(address) }
        }
    }

    private suspend fun session(id: String): Session {
        sessions[id]?.takeIf { !it.conn.isClosed.value }?.let { return it }
        val address = addressToId.entries
            .firstOrNull { it.value == id && isFresh(it.key) }?.key
            ?: throw BleException("Light is not in BLE range")
        val device = devices[address] ?: throw BleException("Light is not in BLE range")
        retryAfter.remove(address)
        open(address, device)
        return sessions[id]?.takeIf { !it.conn.isClosed.value }
            ?: throw BleException("Could not connect to the light")
    }

    private suspend fun open(address: String, device: BluetoothDevice) = connectLock.withLock {
        addressToId[address]?.let { id ->
            if (sessions[id]?.conn?.isClosed?.value == false) return@withLock
        }
        val conn = BleLightConnection(context, device)
        try {
            conn.connect()
            val id = addressToId[address] ?: conn.readId().also { addressToId[address] = it }
            if (id in knownIds.value) adopt(id, conn) else conn.close()
        } catch (e: CancellationException) {
            conn.close(); throw e
        } catch (e: Exception) {
            Log.w(tag, "Open $address failed: ${e.message}")
            conn.close()
            retryAfter[address] = SystemClock.elapsedRealtime() + RETRY_MS
        }
    }

    private suspend fun adopt(id: String, conn: BleLightConnection) {
        sessions.remove(id)?.conn?.close()
        if (sessions.size >= MAX_SESSIONS) {
            sessions.values.minByOrNull { it.lastUsed }?.conn?.close()
        }
        val s = Session(id, conn)
        sessions[id] = s

        s.worker = scope.launch {
            while (isActive) {
                s.wake.receive()
                while (true) {
                    val item = synchronized(s.lock) {
                        val e = s.pending.entries.firstOrNull() ?: return@synchronized null
                        s.pending.remove(e.key)
                    }
                    if (item == null) break
                    try {
                        conn.writeCommand(item.text)
                        item.done.complete(Result.success(Unit))
                    } catch (e: CancellationException) {
                        item.done.complete(Result.failure(BleException("Cancelled")))
                        throw e
                    } catch (e: BleDisconnectedException) {
                        item.done.complete(
                            if (item.text.startsWith("retrywifi")) Result.success(Unit) else Result.failure(e)
                        )
                    } catch (e: Exception) {
                        item.done.complete(Result.failure(e))
                    }
                    delay(MIN_INTERVAL_MS)
                }
            }
        }

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            conn.notifications.collect { text ->
                BleStatusParser.parse(id, text).forEach { _events.tryEmit(it) }
            }
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            conn.isClosed.first { it }
            s.worker?.cancel()
            s.failAll(BleDisconnectedException("Disconnected"))
            sessions.remove(id, s)
            refreshReachable()
        }
        try {
            conn.enableStatusNotifications()
            conn.readStatus()?.let { text ->
                BleStatusParser.parse(id, text).forEach { _events.tryEmit(it) }
            }
        } catch (e: BleException) {
            Log.w(tag, "Status setup for $id: ${e.message}")
        }
        refreshReachable()
    }
    companion object {
        private const val STALE_MS = 15_000L
        private const val RETRY_MS = 10_000L
        private const val MIN_INTERVAL_MS = 250L
        private const val MAX_SESSIONS = 4
    }
}