package com.playertwo.controlegithub

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast

internal const val NO_BROWSER_AVAILABLE_MESSAGE = "Nenhum navegador disponível"

internal fun openExternalUriSafely(
    context: Context,
    url: String,
    launch: (Context, String) -> Unit = ::launchBrowserIntent,
    onFailure: (Context, String) -> Unit = ::showNoBrowserToast,
): Boolean =
    try {
        require(url.isNotBlank()) { "URL vazia" }
        launch(context, url)
        true
    } catch (_: ActivityNotFoundException) {
        onFailure(context, NO_BROWSER_AVAILABLE_MESSAGE)
        false
    } catch (_: IllegalArgumentException) {
        onFailure(context, NO_BROWSER_AVAILABLE_MESSAGE)
        false
    }

private fun launchBrowserIntent(
    context: Context,
    url: String,
) {
    val intent =
        Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            // Resolve browsers, rather than an app claiming github.com deep links.
            selector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
        }
    context.startActivity(intent)
}

private fun showNoBrowserToast(
    context: Context,
    message: String,
) {
    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
}
