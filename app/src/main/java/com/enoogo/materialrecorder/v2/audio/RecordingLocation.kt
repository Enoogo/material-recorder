package com.enoogo.materialrecorder.v2.audio

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** A single fix per recording. No location subscription survives the timeout or a stop. */
internal class RecordingLocation {
    @Volatile private var coordinates = ""
    @Volatile private var address = ""

    fun result() = address.ifBlank { coordinates }

    @Suppress("DEPRECATION")
    suspend fun resolve(context: Context) {
        if (context.checkSelfPermission(ACCESS_COARSE_LOCATION) != PERMISSION_GRANTED) return
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        val providers = buildList {
            add(LocationManager.NETWORK_PROVIDER)
            if (android.os.Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            if (context.checkSelfPermission(ACCESS_FINE_LOCATION) == PERMISSION_GRANTED) {
                add(LocationManager.GPS_PROVIDER)
            }
        }
        // Each request needs its own cancellation listener on older Android versions.
        val signals = mutableListOf<CancellationSignal>()
        val fix = CompletableDeferred<Location>()
        val location = try {
            for (provider in providers) {
                try {
                    if (!manager.isProviderEnabled(provider)) continue
                    val signal = CancellationSignal()
                    signals.add(signal)
                    LocationManagerCompat.getCurrentLocation(
                        manager, provider, signal, ContextCompat.getMainExecutor(context)
                    ) { if (it != null) fix.complete(it) }
                } catch (_: RuntimeException) {
                    // Permissions or enabled providers may change during startup.
                }
            }
            withTimeoutOrNull(10_000) { fix.await() }
        } finally {
            signals.forEach { it.cancel() }
        } ?: return
        if (SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos > 120_000_000_000L) return
        val lat = location.latitude
        val lon = location.longitude
        coordinates = String.format(Locale.ROOT, "%.5f, %.5f", lat, lon)
        try {
            if (Geocoder.isPresent()) {
                address = Geocoder(context).getFromLocation(lat, lon, 1)
                    ?.firstOrNull()?.getAddressLine(0).orEmpty()
            }
        } catch (_: Exception) {
            // Offline or unsupported geocoder. Keep the coordinates.
        }
    }
}
