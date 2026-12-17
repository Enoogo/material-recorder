package com.enoogo.materialrecorder.v2.audio

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import androidx.core.location.LocationManagerCompat
import com.enoogo.materialrecorder.R
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.TimeUnit

internal fun Context.locationIssue(): Int? {
    if (checkSelfPermission(ACCESS_COARSE_LOCATION) != PERMISSION_GRANTED) {
        return R.string.location_permission_needed
    }
    val manager = getSystemService(LocationManager::class.java)
    return if (manager != null && LocationManagerCompat.isLocationEnabled(manager)) null
    else R.string.location_disabled
}

/** One fix per recording part. A recent cached fix is a fallback while the radios start. */
internal class RecordingLocation {
    @Volatile private var coordinates = ""
    @Volatile private var address = ""
    @Volatile var issue = R.string.location_no_fix
        private set

    fun result() = address.ifBlank { coordinates }

    private fun recent(location: Location): Boolean {
        val age = SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos
        return age in 0..TimeUnit.MINUTES.toNanos(2)
    }

    private fun format(location: Location) =
        String.format(Locale.ROOT, "%.5f, %.5f", location.latitude, location.longitude)

    @Suppress("DEPRECATION", "MissingPermission")
    suspend fun resolve(context: Context) {
        context.locationIssue()?.let { issue = it; return }
        val manager = context.getSystemService(LocationManager::class.java) ?: return
        val providers = buildList {
            if (Build.VERSION.SDK_INT >= 31) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
            if (context.checkSelfPermission(ACCESS_FINE_LOCATION) == PERMISSION_GRANTED) {
                add(LocationManager.GPS_PROVIDER)
            }
        }
        val fix = CompletableDeferred<Location>()
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (recent(location)) fix.complete(location)
            }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        var cached: Location? = null
        var registered = false
        val location = try {
            for (provider in providers) {
                try {
                    if (!manager.isProviderEnabled(provider)) continue
                    manager.requestLocationUpdates(provider, 0L, 0f, listener, Looper.getMainLooper())
                    registered = true
                    val last = manager.getLastKnownLocation(provider) ?: continue
                    if (recent(last) && last.elapsedRealtimeNanos > (cached?.elapsedRealtimeNanos ?: 0)) {
                        cached = last
                        coordinates = format(last)
                    }
                } catch (_: SecurityException) {
                    issue = R.string.location_permission_needed
                } catch (_: IllegalArgumentException) {
                    // Provider disappeared or is unavailable on this device.
                }
            }
            if (!registered) return
            withTimeoutOrNull(if (cached == null) 35_000L else 1_500L) { fix.await() } ?: cached
        } finally {
            runCatching { manager.removeUpdates(listener) }
        } ?: return
        coordinates = format(location)
        try {
            if (Geocoder.isPresent()) {
                address = Geocoder(context).getFromLocation(location.latitude, location.longitude, 1)
                    ?.firstOrNull()?.getAddressLine(0).orEmpty()
            }
        } catch (_: Exception) {
            // A device without a working geocoder still has usable coordinates.
        }
    }
}
