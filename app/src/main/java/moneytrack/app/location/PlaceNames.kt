package moneytrack.app.location

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import java.io.IOException
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import moneytrack.app.data.ExpenseRepository
import moneytrack.app.data.SettingKeys
import moneytrack.app.data.SettingsDao

fun interface PlaceLookup {
    /** A short name such as "MG Road, Bengaluru", or null if the spot has none. Throws when the lookup cannot be reached. */
    suspend fun nameOf(latitude: Double, longitude: Double): String?
}

/**
 * Android's own address lookup. The app needs no internet permission for it, but the phone's lookup
 * service (usually Google's) goes online and is sent the coordinates.
 */
class PlatformPlaceLookup(private val context: Context) : PlaceLookup {
    override suspend fun nameOf(latitude: Double, longitude: Double): String? {
        if (!Geocoder.isPresent()) throw IOException("This phone has no address lookup")
        val geocoder = Geocoder(context, Locale.getDefault())
        val found = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            suspendCancellableCoroutine { cont ->
                geocoder.getFromLocation(latitude, longitude, 1, object : Geocoder.GeocodeListener {
                    override fun onGeocode(addresses: MutableList<Address>) { if (cont.isActive) cont.resume(addresses.toList()) }
                    override fun onError(errorMessage: String?) { if (cont.isActive) cont.resumeWithException(IOException(errorMessage ?: "Address lookup failed")) }
                })
            }
        } else {
            @Suppress("DEPRECATION")
            withContext(Dispatchers.IO) { geocoder.getFromLocation(latitude, longitude, 1).orEmpty() }
        }
        return found.firstOrNull()?.let(::shortName)
    }

    companion object {
        /** Street or neighbourhood, then town. */
        fun shortName(a: Address): String? {
            val street = a.thoroughfare?.takeUnless { it.isBlank() || it.startsWith("Unnamed", ignoreCase = true) }
            return listOf(street ?: a.subLocality, a.locality ?: a.subAdminArea ?: a.adminArea)
                .filterNot { it.isNullOrBlank() }.distinct().joinToString(", ").ifEmpty { null }
        }
    }
}

/** Gives expenses the name of the area they happened in. Failing only leaves the name for later. */
class PlaceNames(
    private val repository: ExpenseRepository,
    private val settings: SettingsDao,
    private val lookup: PlaceLookup,
    private val timeoutMillis: Long = 10_000,
) {
    private val filling = Mutex()

    /**
     * Names one expense. Returns false when the lookup could not be reached, so it can be tried again.
     * Spots the user named, and spots named before, are never sent to the lookup.
     */
    suspend fun name(expenseId: Long): Boolean {
        if (settings.setting(SettingKeys.PLACE_LOOKUP) == "false") return true
        val e = repository.expense(expenseId) ?: return true
        val lat = e.latitude ?: return true
        val lon = e.longitude ?: return true
        if (e.placeId != null || e.areaName != null) return true
        val name = repository.knownArea(lat, lon) ?: try {
            // The name is wrapped so that "no name here" and "timed out" stay different.
            (withTimeoutOrNull(timeoutMillis) { listOf(lookup.nameOf(lat, lon)) } ?: return false).single()
        } catch (stop: CancellationException) {
            throw stop
        } catch (_: Exception) {
            return false
        }
        if (name != null) repository.attachArea(expenseId, name)
        return true
    }

    /** Names expenses saved while the phone was offline or before names existed. Stops at the first failure. */
    suspend fun fillMissing() = filling.withLock {
        for (id in repository.withoutPlaceName()) if (!name(id)) break
    }
}
