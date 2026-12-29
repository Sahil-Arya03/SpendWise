package moneytrack.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import moneytrack.app.capture.CaptureSources
import moneytrack.app.capture.NotificationCapture
import moneytrack.app.capture.Packages
import moneytrack.app.data.SaveResult
import moneytrack.app.data.SavedPlaceEntity
import moneytrack.app.data.Times
import moneytrack.app.location.Fix
import moneytrack.app.location.LocationSource
import moneytrack.app.location.PlaceTagger
import moneytrack.app.location.Places
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

class FakeLocation(
    private val fresh: suspend () -> Fix? = { awaitCancellation() },
    private val cached: Fix? = null,
) : LocationSource {
    var freshRequests = 0
    override suspend fun fresh(): Fix? { freshRequests++; return fresh.invoke() }
    override fun lastKnown(): Fix? = cached
}

@RunWith(AndroidJUnit4::class)
class Stage4LocationTest {
    private val t = TestDb()

    @After fun tearDown() = t.close()

    private val shop = Fix(12.9716, 77.5946, 0)
    private fun minutesOld(m: Long) = shop.copy(ageMillis = m * 60_000)

    private suspend fun savePayment(): Long =
        assertIs<SaveResult.Created>(t.repo.ingest(app("You paid ₹450 to Fresh Mart"))).expenseId

    // 1. Save before location
    @Test fun paymentIsSavedBeforeLocationIsAskedAndSurvivesABrokenProvider() = runBlocking {
        var seenWhenAsked: Pair<Int, Int>? = null
        val broken = FakeLocation(fresh = {
            seenWhenAsked = t.db.expenses().count() to t.db.alerts().count()
            throw IllegalStateException("location provider died")
        })
        val tagger = PlaceTagger(t.repo, t.db.settings(), broken)
        val capture = NotificationCapture(t.repo, CaptureSources(t.db.settings()), tagger::onSaved)

        val result = capture.handle(Packages.GOOGLE_PAY, "k1", Times.millis(T0), notification("Payment successful", "You paid ₹450.00 to Fresh Mart"))

        assertEquals(1 to 1, seenWhenAsked, "the expense and alert were already saved when location was asked for")
        val e = t.repo.expense(assertIs<SaveResult.Created>(result).expenseId)!!
        assertNull(e.latitude); assertNull(e.longitude); assertNull(e.placeId)
        assertEquals(1, broken.freshRequests)
    }

    @Test fun aProviderThatNeverAnswersLeavesThePlaceBlankAfterTwentySeconds() = runTest {
        val id = savePayment()
        val tagger = PlaceTagger(t.repo, t.db.settings(), FakeLocation())
        assertNull(tagger.tag(id))
        assertEquals(20_000, testScheduler.currentTime)
        assertNull(t.repo.expense(id)!!.latitude)
    }

    // 2. Fallback logic
    @Test fun afterTimeoutAFiveMinuteOldPositionIsUsed() = runTest {
        val id = savePayment()
        val home = t.db.settings().insertPlace(SavedPlaceEntity(name = "Market", latitude = 12.9718, longitude = 77.5944, radius = 100.0))
        val fix = PlaceTagger(t.repo, t.db.settings(), FakeLocation(cached = minutesOld(5))).tag(id)

        assertEquals(20_000, testScheduler.currentTime)
        assertNotNull(fix)
        val e = t.repo.expense(id)!!
        assertEquals(shop.latitude, e.latitude)
        assertEquals(shop.longitude, e.longitude)
        assertEquals(home, e.placeId)
    }

    @Test fun afterTimeoutAFifteenMinuteOldPositionIsNotUsed() = runTest {
        val id = savePayment()
        t.db.settings().insertPlace(SavedPlaceEntity(name = "Market", latitude = 12.9718, longitude = 77.5944, radius = 100.0))
        assertNull(PlaceTagger(t.repo, t.db.settings(), FakeLocation(cached = minutesOld(15))).tag(id))

        val e = t.repo.expense(id)!!
        assertNull(e.latitude); assertNull(e.longitude); assertNull(e.placeId)
    }

    @Test fun aFreshFixWinsOverTheCachedOne() = runTest {
        val id = savePayment()
        val fresh = Fix(13.0, 77.6, 0)
        PlaceTagger(t.repo, t.db.settings(), FakeLocation(fresh = { fresh }, cached = minutesOld(5))).tag(id)
        assertEquals(13.0, t.repo.expense(id)!!.latitude)
        assertTrue(testScheduler.currentTime < 20_000)
    }

    @Test fun aPlaceTheUserChoseIsNeverReplaced() = runTest {
        val id = savePayment()
        val office = t.db.settings().insertPlace(SavedPlaceEntity(name = "Office", latitude = 1.0, longitude = 1.0, radius = 50.0))
        t.repo.edit(id) { it.copy(placeId = office) }
        assertNull(PlaceTagger(t.repo, t.db.settings(), FakeLocation(fresh = { shop })).tag(id))
        assertEquals(office, t.repo.expense(id)!!.placeId)
        assertNull(t.repo.expense(id)!!.latitude)
    }

    @Test fun nearestSavedPlaceInsideItsRadius() {
        val places = listOf(
            SavedPlaceEntity(1, "Market", 12.9718, 77.5944, 100.0),
            SavedPlaceEntity(2, "Mall", 12.9716, 77.5947, 50.0),
            SavedPlaceEntity(3, "Far", 13.5, 78.0, 500.0),
        )
        assertEquals(2L, Places.nearest(places, shop)?.id)
        assertNull(Places.nearest(places, Fix(10.0, 70.0, 0)))
        assertEquals(111_195.0, Places.metres(0.0, 0.0, 1.0, 0.0), 1.0)
    }
}
