package mp.android.candelum.hub

fun HubException.userMessage(): String = when (kind) {
    HubException.Kind.Unauthorized -> "The hub rejected this phone. Pair with the hub again in Settings."
    HubException.Kind.NotPaired -> "Pair with a hub first (Settings)."
    HubException.Kind.Unreachable -> "Cannot reach the hub."
    HubException.Kind.Untrusted -> "The hub's certificate is not trusted. Pair with the hub again."
    else -> "Hub error. Check its log."
}