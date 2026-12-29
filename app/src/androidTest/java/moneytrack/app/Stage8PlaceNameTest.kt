package moneytrack.app

import android.location.Address
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import moneytrack.app.data.MoneyDatabase
import moneytrack.app.data.SavedPlaceEntity
import moneytrack.app.data.SettingEntity
import moneytrack.app.data.SettingKeys
import moneytrack.app.location.Fix
import moneytrack.app.location.PlaceLookup
import moneytrack.app.location.PlaceNames
import moneytrack.app.location.PlaceTagger
import moneytrack.app.location.PlatformPlaceLookup
import moneytrack.app.ui.placeLabel
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class Stage8PlaceNameTest {
    private val t = TestDb()
    private var asked = 0
    private var online = true
    private val names = PlaceNames(t.repo, t.db.settings(), PlaceLookup { _, _ ->
        asked++
        if (online) "MG Road, Bengaluru" else throw IOException("offline")
    })

    @After fun tearDown() = t.close()

    private suspend fun pay(rupees: Int, lat: Double? = 12.9716, lon: Double = 77.5946): Long {
        val id = t.repo.ingest(app("You paid ₹$rupees to Fresh Mart", at = T0.plusHours(rupees.toLong()))).expenseId!!
        if (lat != null) t.repo.attachLocation(id, lat, lon, null)
        return id
    }

    @Test fun aLivePaymentGetsItsAreaName() = runBlocking {
        val id = pay(1, lat = null)
        PlaceTagger(t.repo, t.db.settings(), FakeLocation(fresh = { Fix(12.9716, 77.5946, 0) }), names = names).tag(id)
        assertEquals("MG Road, Bengaluru", placeLabel(t.repo.expense(id)!!, null))
    }

    @Test fun offlineKeepsTheLocationAndTheNameIsFilledInLater() = runBlocking {
        val first = pay(1); val second = pay(2, lat = 13.5)
        online = false
        names.fillMissing()
        assertEquals(1, asked, "it stops at the first failure")
        assertEquals("Place not named yet", placeLabel(t.repo.expense(first)!!, null))
        online = true
        names.fillMissing()
        for (id in listOf(first, second)) assertEquals("MG Road, Bengaluru", t.repo.expense(id)!!.areaName)
    }

    @Test fun aLookupThatNeverAnswersIsGivenUp() = runTest {
        val id = pay(1)
        assertFalse(PlaceNames(t.repo, t.db.settings(), PlaceLookup { _, _ -> awaitCancellation() }).name(id))
        assertEquals(10_000, testScheduler.currentTime)
        assertNull(t.repo.expense(id)!!.areaName)
    }

    @Test fun coordinatesAreNotSentWhenTurnedOffOrAlreadyKnown() = runBlocking {
        val id = pay(1)
        t.db.settings().putSetting(SettingEntity(SettingKeys.PLACE_LOOKUP, "false"))
        names.fillMissing()
        assertEquals(0, asked)
        t.db.settings().putSetting(SettingEntity(SettingKeys.PLACE_LOOKUP, "true"))
        names.name(id)
        val sameSpot = pay(2, lat = 12.97165)
        names.name(sameSpot)
        assertEquals(1, asked, "a spot named before is not looked up again")
        assertEquals("MG Road, Bengaluru", t.repo.expense(sameSpot)!!.areaName)
        val saved = pay(3, lat = 14.0)
        t.repo.savePlace("Home", 14.0, 77.5946, 100.0)
        names.name(saved)
        assertEquals(1, asked, "a spot the user named is not looked up")
    }

    @Test fun namingAPlaceCoversNearbyPaymentsButNotOnesTheUserSet() = runBlocking {
        val here = pay(1); val near = pay(2, lat = 12.9718); val far = pay(3, lat = 13.5); val chosen = pay(4)
        val office = t.db.settings().insertPlace(SavedPlaceEntity(name = "Office", latitude = 1.0, longitude = 1.0, radius = 50.0))
        t.repo.edit(chosen) { it.copy(placeId = office) }
        names.name(here)

        t.repo.namePlaceOf(here, " City Cafe ", 100.0)

        val cafe = t.db.settings().places().single { it.name == "City Cafe" }
        assertEquals(cafe.id, t.repo.expense(here)!!.placeId)
        assertEquals(cafe.id, t.repo.expense(near)!!.placeId)
        assertNull(t.repo.expense(far)!!.placeId)
        assertEquals(office, t.repo.expense(chosen)!!.placeId)
        assertEquals("City Cafe", placeLabel(t.repo.expense(here)!!, cafe), "the user's name wins over the area name")
    }

    @Test fun addressesBecomeShortNames() {
        fun address(block: Address.() -> Unit) = PlatformPlaceLookup.shortName(Address(Locale.ENGLISH).apply(block))
        assertEquals("MG Road, Bengaluru", address { thoroughfare = "MG Road"; subLocality = "Ashok Nagar"; locality = "Bengaluru" })
        assertEquals("Ashok Nagar, Bengaluru", address { thoroughfare = "Unnamed Road"; subLocality = "Ashok Nagar"; locality = "Bengaluru" })
        assertEquals("Karnataka", address { adminArea = "Karnataka" })
        assertNull(address { })
    }

    /** Puts the database back to version 1, as on a phone with the earlier app, then opens it again. */
    @Test fun anExistingDatabaseIsUpgradedWithoutLosingAnything() = runBlocking {
        val id = pay(1)
        val before = t.repo.expense(id)!!
        t.db.openHelper.writableDatabase.apply {
            execSQL("ALTER TABLE expense DROP COLUMN areaName")
            execSQL("ALTER TABLE import_snapshot DROP COLUMN before_areaName")
            execSQL("PRAGMA user_version = 1")
        }
        t.db.close()
        val upgraded = MoneyDatabase.open(context, t.key, t.name)
        try {
            assertEquals(before, upgraded.expenses().get(id))
            upgraded.expenses().setArea(id, "MG Road")
            assertEquals("MG Road", upgraded.expenses().get(id)!!.areaName)
            assertTrue(upgraded.openHelper.readableDatabase.version == 2)
        } finally {
            upgraded.close()
        }
    }
}
