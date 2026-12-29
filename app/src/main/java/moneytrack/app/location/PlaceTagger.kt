package moneytrack.app.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import moneytrack.app.data.EditableField
import moneytrack.app.data.ExpenseRepository
import moneytrack.app.data.ExpenseStatus
import moneytrack.app.data.SaveResult
import moneytrack.app.data.SavedPlaceEntity
import moneytrack.app.data.SettingsDao

/** A position and how old it is. */
data class Fix(val latitude: Double, val longitude: Double, val ageMillis: Long)

interface LocationSource {
    /** A new fix, or null if none can be had. May take a while; the caller sets the time limit. */
    suspend fun fresh(): Fix?

    /** The newest position the phone already knows, however old. */
    fun lastKnown(): Fix?
}

/** The phone's own location service. Works offline from GPS and needs no Google services. */
class PlatformLocationSource(private val context: Context) : LocationSource {
    private val manager = context.getSystemService(LocationManager::class.java)

    private val providers: List<String>
        get() = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
            add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }.filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }

    private fun allowed() =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    override suspend fun fresh(): Fix? {
        if (!allowed()) return null
        val provider = providers.firstOrNull() ?: return null
        return suspendCancellableCoroutine { cont ->
            val signal = CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            manager.getCurrentLocation(provider, signal, context.mainExecutor) { location -> if (cont.isActive) cont.resume(location?.toFix()) }
        }
    }

    @SuppressLint("MissingPermission")
    override fun lastKnown(): Fix? {
        if (!allowed()) return null
        return providers.mapNotNull { manager.getLastKnownLocation(it)?.toFix() }.minByOrNull { it.ageMillis }
    }

    private fun Location.toFix() = Fix(latitude, longitude, (SystemClock.elapsedRealtimeNanos() - elapsedRealtimeNanos) / 1_000_000)
}

/**
 * Asks for the location once, after a live payment is already saved. If no fresh fix comes within
 * [timeoutMillis], a position the phone knew less than [maxAgeMillis] ago is used; otherwise the
 * place is left blank. A failure here can never lose the payment, because it is saved first.
 */
class PlaceTagger(
    private val repository: ExpenseRepository,
    private val settings: SettingsDao,
    private val source: LocationSource,
    private val timeoutMillis: Long = 20_000,
    private val maxAgeMillis: Long = 10 * 60_000,
    private val names: PlaceNames? = null,
) {
    suspend fun onSaved(result: SaveResult) {
        when (result) {
            is SaveResult.Created, is SaveResult.Merged, is SaveResult.OwnTransfer -> tag(result.expenseId!!)
            else -> Unit
        }
    }

    /** Returns the fix that was attached, or null when the place stays blank. */
    suspend fun tag(expenseId: Long): Fix? {
        val e = repository.expense(expenseId) ?: return null
        if (e.latitude != null || EditableField.PLACE in e.edited || e.status == ExpenseStatus.REJECTED) return null
        val fix = attempt { withTimeoutOrNull(timeoutMillis) { source.fresh() } }
            ?: attempt { source.lastKnown() }?.takeIf { it.ageMillis < maxAgeMillis }
            ?: return null
        repository.attachLocation(expenseId, fix.latitude, fix.longitude, Places.nearest(settings.places(), fix)?.id)
        names?.name(expenseId)
        return fix
    }

    /** A broken location provider is treated as no fix. Cancellation still stops the caller. */
    private inline fun <T> attempt(block: () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
}

object Places {
    /** The closest saved place whose circle contains [fix]. */
    fun nearest(places: List<SavedPlaceEntity>, fix: Fix): SavedPlaceEntity? =
        places.map { it to metres(it.latitude, it.longitude, fix.latitude, fix.longitude) }
            .filter { (place, distance) -> distance <= place.radius }
            .minByOrNull { it.second }?.first

    fun metres(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val p1 = Math.toRadians(lat1)
        val p2 = Math.toRadians(lat2)
        val h = sin((p2 - p1) / 2).pow(2) + cos(p1) * cos(p2) * sin(Math.toRadians(lon2 - lon1) / 2).pow(2)
        return 2 * 6_371_000.0 * asin(sqrt(h))
    }
}
