package com.keonyrus.tupovision

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import java.io.IOException
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal suspend fun locationInstructions(context: Context): String {
  val guidance = " Interpret 'here', 'near me', and directions or distance from here using " +
      "the phone location when available. Distinguish straight-line distance from travel distance " +
      "or time. State when a route or estimate cannot be verified."
  return guidance + " " + (currentPhoneLocation(context)
      ?: "Phone location is unavailable. Ask for a starting point if needed.")
}

internal suspend fun currentPhoneLocation(context: Context): String? {
  val location = withTimeoutOrNull(4_000) { phoneLocation(context) } ?: return null
  val area = withTimeoutOrNull(2_000) { phoneArea(context, location) }
  val time = Instant.ofEpochMilli(location.time)
  val position = if (area != null) {
    "Approximate area: $area."
  } else {
    String.format(Locale.ROOT, "Approximate coordinates: %.2f, %.2f.", location.latitude, location.longitude)
  }
  return "$position Phone location measured at $time. Use it for approximate location-dependent answers."
}

@Suppress("DEPRECATION")
private suspend fun phoneArea(context: Context, location: Location): String? {
  if (!Geocoder.isPresent()) return null
  val geocoder = Geocoder(context, Locale.KOREA)
  val address = try {
    if (Build.VERSION.SDK_INT >= 33) {
      suspendCancellableCoroutine<Address?> { continuation ->
        geocoder.getFromLocation(location.latitude, location.longitude, 1, object : Geocoder.GeocodeListener {
          override fun onGeocode(addresses: MutableList<Address>) {
            continuation.resume(addresses.firstOrNull())
          }

          override fun onError(errorMessage: String?) {
            continuation.resume(null)
          }
        })
      }
    } else {
      withContext(Dispatchers.IO) {
        geocoder.getFromLocation(location.latitude, location.longitude, 1)?.firstOrNull()
      }
    }
  } catch (_: IOException) {
    null
  } catch (_: IllegalArgumentException) {
    null
  } ?: return null
  val areas = listOfNotNull(address.adminArea, address.subAdminArea, address.locality, address.subLocality)
      .map(String::trim)
      .filter(String::isNotEmpty)
      .distinct()
  if (areas.isEmpty()) return null
  return (listOfNotNull(address.countryName?.trim()?.takeIf(String::isNotEmpty)) + areas)
      .distinct().joinToString(" ")
}

@SuppressLint("MissingPermission")
private suspend fun phoneLocation(context: Context): Location? {
  if (context.checkSelfPermission(ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
  val manager = context.getSystemService(LocationManager::class.java) ?: return null
  if (!manager.isLocationEnabled) return null
  val precise = context.checkSelfPermission(ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
  val providers = listOfNotNull(
      LocationManager.FUSED_PROVIDER,
      LocationManager.GPS_PROVIDER.takeIf { precise },
      LocationManager.NETWORK_PROVIDER,
  ).filter(manager::isProviderEnabled)
  val latest = providers.mapNotNull { provider ->
    try {
      manager.getLastKnownLocation(provider)
    } catch (_: IllegalArgumentException) {
      null
    } catch (_: SecurityException) {
      null
    }
  }.maxByOrNull { it.elapsedRealtimeNanos }
  if (latest != null &&
      SystemClock.elapsedRealtimeNanos() - latest.elapsedRealtimeNanos <= TimeUnit.SECONDS.toNanos(30)) {
    return latest
  }
  for (provider in providers) {
    val location = suspendCancellableCoroutine<Location?> { continuation ->
      val signal = CancellationSignal()
      continuation.invokeOnCancellation { signal.cancel() }
      try {
        manager.getCurrentLocation(provider, signal, context.mainExecutor) {
          continuation.resume(it)
        }
      } catch (_: IllegalArgumentException) {
        continuation.resume(null)
      } catch (_: SecurityException) {
        continuation.resume(null)
      }
    }
    if (location != null) return location
  }
  return null
}
