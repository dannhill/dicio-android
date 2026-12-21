package org.stypox.dicio.skills.navigation

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.net.URLEncoder

/**
 * Pure-Kotlin Google Maps / geo URI builder (unit-testable without Android).
 */
object NavigationIntentBuilder {
    const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"

    fun buildMapsNavigationUri(
        destination: String,
        avoidTolls: Boolean = false,
        mode: String = "d",
    ): String {
        val encoded = encodeQuery(destination)
        val avoidPart = if (avoidTolls) "&avoid=t" else ""
        return "google.navigation:q=$encoded&mode=$mode$avoidPart"
    }

    fun buildGeoSearchUri(query: String): String {
        val encoded = encodeQuery(query)
        return "geo:0,0?q=$encoded"
    }

    private fun encodeQuery(raw: String): String =
        URLEncoder.encode(raw.trim(), Charsets.UTF_8.name())

    fun launchMapsOrFallback(
        context: Context,
        primaryUri: String,
        fallbackQuery: String,
    ) {
        val mapsIntent = Intent(Intent.ACTION_VIEW, Uri.parse(primaryUri)).apply {
            setPackage(GOOGLE_MAPS_PACKAGE)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            if (mapsIntent.resolveActivity(context.packageManager) != null) {
                context.startActivity(mapsIntent)
                return
            }
        } catch (_: Throwable) {
            // Fall through to generic geo: intent
        }

        val fallbackIntent = Intent(Intent.ACTION_VIEW, Uri.parse(buildGeoSearchUri(fallbackQuery))).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(fallbackIntent)
    }
}
