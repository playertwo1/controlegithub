package com.playertwo.controlegithub

import java.net.URI

internal fun parseTrustedGitHubHttpsUri(
    rawUrl: String?,
    expectedHost: String,
    expectedPath: String? = null,
): URI? {
    val uri = rawUrl?.let { runCatching { URI(it) }.getOrNull() } ?: return null
    val isTrusted =
        uri.scheme == "https" &&
            uri.host.equals(expectedHost, ignoreCase = true) &&
            uri.port == -1 &&
            uri.userInfo == null &&
            uri.query == null &&
            uri.fragment == null &&
            (expectedPath == null || uri.path.equals(expectedPath, ignoreCase = true))
    return uri.takeIf { isTrusted }
}
