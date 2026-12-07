package com.keonyrus.tupovision

import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal class NearbyPlaces(private val context: Context) {
  suspend fun search(query: String, openNow: Boolean): ToolResult {
    val textQuery = query.trim()
    if (textQuery.isEmpty()) {
      return ToolResult.Failure("Ask what place or category the user wants to find nearby.")
    }
    if (textQuery.length > 300) {
      return ToolResult.Failure("Ask for a shorter place name or category.")
    }
    if (context.checkSelfPermission(ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
      return ToolResult.Failure("Phone location permission was not granted. Ask for a neighborhood or station.")
    }
    val location = withTimeoutOrNull(12_000) { currentLocation() }
      ?: return ToolResult.Failure("Phone location is unavailable. Ask for a neighborhood or station.")

    val area = withTimeoutOrNull(5_000) {
      withContext(Dispatchers.IO) { localArea(location) }
    } ?: return ToolResult.Failure("Could not identify the current neighborhood. Ask for a neighborhood or station.")
    return ToolResult.Success(JSONObject().put("search_area", area).put("open_now_requested", openNow).toString())
  }

  @Suppress("DEPRECATION")
  private fun localArea(location: Location): String? {
    if (!Geocoder.isPresent()) return null
    return try {
      val address = Geocoder(context, Locale.getDefault())
        .getFromLocation(location.latitude, location.longitude, 1)
        ?.firstOrNull() ?: return null
      listOfNotNull(address.adminArea, address.locality, address.subAdminArea, address.subLocality)
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()
        .joinToString(" ")
        .ifBlank { null }
    } catch (_: IOException) {
      null
    } catch (_: IllegalArgumentException) {
      null
    }
  }

  @SuppressLint("MissingPermission")
  private suspend fun currentLocation(): Location? {
    val manager = context.getSystemService(LocationManager::class.java) ?: return null
    if (!manager.isLocationEnabled) return null
    val precise = context.checkSelfPermission(ACCESS_FINE_LOCATION) ==
      PackageManager.PERMISSION_GRANTED
    val providers = listOfNotNull(
      LocationManager.FUSED_PROVIDER,
      LocationManager.GPS_PROVIDER.takeIf { precise },
      LocationManager.NETWORK_PROVIDER,
    )
    val provider = providers.firstOrNull(manager::isProviderEnabled) ?: return null
    return suspendCancellableCoroutine { continuation ->
      val signal = CancellationSignal()
      continuation.invokeOnCancellation { signal.cancel() }
      try {
        manager.getCurrentLocation(provider, signal, context.mainExecutor) {
          continuation.resume(it)
        }
      } catch (_: SecurityException) {
        continuation.resume(null)
      } catch (_: IllegalArgumentException) {
        continuation.resume(null)
      }
    }
  }
}
