package com.university.messenger.data

import java.net.URI

internal fun normalizeServerUrl(value: String, allowHttp: Boolean): String? {
    val input = runCatching { URI(value.trim()).normalize() }.getOrNull() ?: return null
    val scheme = input.scheme?.lowercase() ?: return null
    if (scheme != "https" && !(allowHttp && scheme == "http")) return null
    val host = input.host?.lowercase() ?: return null
    if (input.rawUserInfo != null || input.rawQuery != null || input.rawFragment != null ||
        input.rawAuthority.endsWith(':') || (input.port != -1 && input.port !in 1..65535)
    ) return null

    val defaultPort = if (scheme == "https") 443 else 80
    val port = if (input.port != -1 && input.port != defaultPort) ":${input.port}" else ""
    return "$scheme://$host$port${input.rawPath.trimEnd('/')}"
}
