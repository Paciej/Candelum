package mp.android.candelum.hub

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLException

class HubException(val kind: Kind, message: String? = null) : Exception(message) {
    enum class Kind { InvalidCode, Locked, Unreachable, Server, Unauthorized, BadRequest, NotPaired, Untrusted }
}
data class PairResult(val host: String, val mqttPort: Int, val username: String, val password: String)
data class HubDevice(val id: String, val created: Long)
data class HubApp(val username: String, val name: String, val created: Long, val isSelf: Boolean)
data class DeviceCredentials(val host: String, val port: Int, val username: String, val password: String) {
    override fun toString() = "DeviceCredentials(host=$host, port=$port, username=$username, password=***)"
}

private fun deviceError(status: Int) = when (status) {
    400 -> HubException(HubException.Kind.BadRequest, "Invalid device id")
    401 -> HubException(HubException.Kind.Unauthorized, "App account rejected by the hub")
    else -> HubException(HubException.Kind.Server, "HTTP $status")
}

class HubApi {
    private val tag = "HubApi"

    suspend fun pair(hub: HubEndpoint, code: String, deviceName: String): PairResult =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("code", code).put("name", deviceName).toString()
            val (status, text) = request(hub, "POST", "/v1/pair", body)
            when (status) {
                200 -> try {
                    val json = JSONObject(text)
                    PairResult(
                        host = json.getString("host"),
                        mqttPort = json.getInt("port"),
                        username = json.getString("username"),
                        password = json.getString("password"),
                    )
                } catch (e: Exception) {
                    throw HubException(HubException.Kind.Server, "Bad response")
                }
                403 -> throw HubException(HubException.Kind.InvalidCode)
                429 -> throw HubException(HubException.Kind.Locked)
                else -> throw HubException(HubException.Kind.Server, "HTTP $status")
            }
        }

    private fun request(
        hub: HubEndpoint, method: String, path: String, body: String?,
        auth: Pair<String, String>? = null, anyCert: Boolean = false
    ): Pair<Int, String> {
        val sslContext = when {
            hub.caPem != null -> Tls.sslContext(hub.caPem)
            anyCert -> Tls.trustAllContext()
            else -> throw HubException(HubException.Kind.Untrusted, "Hub certificates is not pinned")
        }
        val conn = try {
            (URL("https://${hub.host}:${hub.apiPort}$path").openConnection() as HttpsURLConnection).apply {
                sslSocketFactory = sslContext.socketFactory
                hostnameVerifier = HostnameVerifier { _, _ -> true }
            }
        } catch (e: IOException) {
            throw HubException(HubException.Kind.Unreachable, e.message)
        }
        try {
            conn.requestMethod = method
            conn.connectTimeout = 4_000
            conn.readTimeout = 8_000
            if (auth != null) {
                val token = Base64.encodeToString(
                    "${auth.first}:${auth.second}".toByteArray(),
                    Base64.NO_WRAP
                )
                conn.setRequestProperty("Authorization", "Basic $token")
            }
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = conn.responseCode
            val stream = if (status in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            Log.d(tag, "$method $path -> $status")
            return status to text
        } catch (e: SSLException) {
            throw HubException(HubException.Kind.Untrusted, e.message)
        } catch (e: IOException) {
            throw HubException(HubException.Kind.Unreachable, e.message)
        } finally {
            conn.disconnect()
        }
    }

    suspend fun createDevice(
        hub: HubEndpoint, auth: Pair<String, String>, deviceId: String,
    ): DeviceCredentials = withContext(Dispatchers.IO) {
        val body = JSONObject().put("id", deviceId).toString()
        val (status, text) = request(hub, "POST", "/v1/devices", body, auth)
        when (status) {
            200 -> try {
                val json = JSONObject(text)
                DeviceCredentials(
                    host = json.getString("host"),
                    port = json.getInt("port"),
                    username = json.getString("username"),
                    password = json.getString("password"),
                )
            } catch (e: Exception) {
                throw HubException(HubException.Kind.Server, "Bad response")
            }
            else -> throw deviceError(status)
        }
    }

    suspend fun removeDevice(hub: HubEndpoint, auth: Pair<String, String>, deviceId: String) =
        withContext(Dispatchers.IO) {
            val (status, _) = request(hub, "DELETE", "/v1/devices/$deviceId", null, auth)
            if (status != 200) throw deviceError(status)
        }

    suspend fun listDevices(hub: HubEndpoint, auth: Pair<String, String>): List<HubDevice> =
        withContext(Dispatchers.IO) {
            val (status, text) = request(hub, "GET", "/v1/devices", null, auth)
            if (status != 200) throw deviceError(status)
            val arr = JSONObject(text).getJSONArray("devices")
            List(arr.length()) { i -> arr.getJSONObject(i).let { HubDevice(it.getString("id"), it.getLong("created")) } }
        }

    suspend fun listApps(hub: HubEndpoint, auth: Pair<String, String>): List<HubApp> =
        withContext(Dispatchers.IO) {
            val (status, text) = request(hub, "GET", "/v1/apps", null, auth)
            if (status != 200) throw deviceError(status)
            val arr = JSONObject(text).getJSONArray("apps")
            List(arr.length()) { i ->
                arr.getJSONObject(i).let {
                    HubApp(it.getString("username"), it.optString("name"), it.getLong("created"), it.getBoolean("self"))
                }
            }
        }

    suspend fun removeApp(hub: HubEndpoint, auth: Pair<String, String>, target: String) =
        withContext(Dispatchers.IO) {
            val (status, _) = request(hub, "DELETE", "/v1/apps/$target", null, auth)
            if (status != 200) throw deviceError(status)
        }

    suspend fun fetchCa(hub: HubEndpoint): String = withContext(Dispatchers.IO) {
        val (status, text) = request(hub.copy(caPem = null), "GET", "/v1/ca", null, anyCert = true)
        if (status != 200) throw HubException(HubException.Kind.Server, "HTTP $status")
        try {
            val pem = JSONObject(text).getString("ca")
            Tls.parseCa(pem)
            pem
        } catch (e: Exception) {
            throw HubException(HubException.Kind.Server, "Invalid CA from the hub")
        }
    }
}