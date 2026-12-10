package mp.android.candelum.hub

data class HubEndpoint(val host: String, val apiPort: Int, val caPem: String? = null)