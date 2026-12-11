package com.sfl.browser.data

import com.sfl.browser.overview.CowFeedCosts
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class MarketReportTest {

    private val today = LocalDate.now(ZoneOffset.UTC).toString()

    private fun report(days: Map<String, JSONObject>): JSONObject {
        val reports = JSONObject()
        for ((date, items) in days) reports.put(date, JSONObject().put("items", items))
        return JSONObject().put("reports", reports)
    }

    private fun item(floor: Double?) = JSONObject().apply {
        put("listingCount", if (floor == null) 0 else 4)
        if (floor != null) put("floor", floor)
    }

    @Test
    fun takesTodaysFloorsForTheRequestedKeysOnly() {
        val items = JSONObject()
            .put("collectibles-216", item(0.01))
            .put("collectibles-210", item(0.02))
            .put("collectibles-415", item(259.0)) // never asked for

        val snapshot = MarketReport.parse(
            report(mapOf(today to items)),
            listOf("collectibles-216", "collectibles-210"),
            now = 1_700_000_000_000,
        )

        assertNotNull(snapshot)
        assertEquals(mapOf("collectibles-216" to 0.01, "collectibles-210" to 0.02), snapshot!!.prices)
        assertEquals(today, snapshot.reportDate)
        assertEquals(1_700_000_000_000L, snapshot.fetchedAt)
    }

    @Test
    fun fallsBackToTheNewestReportWhenTodayHasNotBeenWritten() {
        val items = JSONObject().put("collectibles-257", item(0.03))
        val snapshot = MarketReport.parse(
            report(
                linkedMapOf(
                    "2026-03-05" to items,
                    "2026-01-01" to JSONObject(),
                ),
            ),
            listOf("collectibles-257"),
            now = 1L,
        )

        assertNotNull(snapshot)
        assertEquals("2026-03-05", snapshot!!.reportDate)
        assertEquals(0.03, snapshot.prices["collectibles-257"]!!, 1e-9)
    }

    @Test
    fun ignoresDaysThatAreNotDates() {
        val snapshot = MarketReport.parse(
            report(
                linkedMapOf(
                    "yesterday" to JSONObject(),
                    "2026-03-05" to JSONObject().put("collectibles-3084", item(1.5)),
                ),
            ),
            listOf("collectibles-3084"),
            now = 1L,
        )

        assertEquals("2026-03-05", snapshot!!.reportDate)
        assertEquals(1.5, snapshot.prices["collectibles-3084"]!!, 1e-9)
    }

    @Test
    fun anItemWithNothingOnTheMarketHasNoPrice() {
        val items = JSONObject()
            .put("collectibles-3087", item(null)) // listed history, empty book
            .put("collectibles-3086", JSONObject().put("latestSale", 8.0)) // never listed

        val snapshot = MarketReport.parse(
            report(mapOf(today to items)),
            listOf("collectibles-3087", "collectibles-3086"),
            now = 1L,
        )

        assertNotNull(snapshot)
        assertEquals(emptyMap<String, Double>(), snapshot!!.prices)
    }

    @Test
    fun aReportWithoutTheReportsWrapperIsNotAReport() {
        assertNull(MarketReport.parse(JSONObject().put("flowerPrice", 0.13), CowFeedCosts.marketKeys, 1L))
        assertNull(MarketReport.parse(JSONObject(), CowFeedCosts.marketKeys, 1L))
    }

    @Test
    fun everyKeyTheCowTableBuysIsExtractedFromARealSizedReport() {
        val items = JSONObject()
        for (key in CowFeedCosts.marketKeys) items.put(key, item(0.5))

        val snapshot = MarketReport.parse(report(mapOf(today to items)), CowFeedCosts.marketKeys, 1L)

        assertNotNull(snapshot)
        assertEquals(CowFeedCosts.marketKeys.size, snapshot!!.prices.size)
        assertEquals(CowFeedCosts.marketKeys.toSet(), snapshot.prices.keys)
    }
}
