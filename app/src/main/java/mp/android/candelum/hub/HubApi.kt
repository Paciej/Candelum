package mp.android.candelum.hub

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class HubException(val kind: Kind, message: String? = null) : Exception(message) {
    enum class Kind { InvalidCode, Locked, Unreachable, Server, Unauthorized, BadRequest, NotPaired }
}

data class PairResult(val host: String, val mqttPort: Int, val username: String, val password: String)

private fun deviceError(status: Int) = when (status) {
    400 -> HubException(HubException.Kind.BadRequest, "Invalid device id")
    401 -> HubException(HubException.Kind.Unauthorized, "App account rejected by the hub")
    else -> HubException(HubException.Kind.Server, "HTTP $status")
}

data class DeviceCredentials(val host: String, val port: Int, val username: String, val password: String) {
    override fun toString() = "DeviceCredentials(host=$host, port=$port, username=$username, password=***)"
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
        auth: Pair<String, String>? = null
    ): Pair<Int, String> {
        val conn = try {
            URL("http://${hub.host}:${hub.apiPort}$path").openConnection() as HttpURLConnection
        } catch (e: IOException) {
            throw HubException(HubException.Kind.Unreachable, e.message)
        }
        try {
            conn.requestMethod = method
            conn.connectTimeout = 4_000
            conn.readTimeout = 8_000
            if (auth != null) {
                val token = Base64.encodeToString("${auth.first}:${auth.second}".toByteArray(),
                    Base64.NO_WRAP)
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
}