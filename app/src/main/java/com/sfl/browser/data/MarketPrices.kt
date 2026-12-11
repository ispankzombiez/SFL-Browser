package com.sfl.browser.data

import android.content.Context
import com.sfl.browser.notify.SflApi
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.Executors

/**
 * Floor price of a handful of marketplace items, cached so the Cow feed screen
 * paints straight away instead of blocking on the network.
 *
 * One request covers everything: `type=marketplaceActivity` returns the whole
 * catalogue's snapshot (floor, listing count, last sale) in a single response,
 * which is the same trick [com.sfl.browser.notify.PriceQuoteBatch] uses for
 * price alerts. We keep only the keys the table asks about — a full report is
 * hundreds of kilobytes.
 */
object MarketPrices {

    /** Why a refresh did not produce anything newer. */
    enum class Failure { NO_KEY, BUSY, NETWORK, HTTP }

    /** What a caller gets back: always the best data we have, plus why not newer. */
    class Result(
        val snapshot: Snapshot?,
        val refreshed: Boolean,
        val failure: Failure? = null,
        val message: String? = null,
    )

    /** One pull's worth of prices: key -> FLOWER per unit, plus when we got it. */
    class Snapshot(
        val prices: Map<String, Double>,
        val fetchedAt: Long,
        /** UTC day the report belongs to; the live report is today's. */
        val reportDate: String,
    )

    private const val PREFS = "market_prices"
    private const val K_PRICES = "floors"
    private const val K_FETCHED = "fetchedAt"
    private const val K_DATE = "reportDate"

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "market-prices").apply { isDaemon = true }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The last successful pull, or null if we have never made one. */
    fun cached(context: Context): Snapshot? {
        val stored = prefs(context)
        val fetchedAt = stored.getLong(K_FETCHED, 0L)
        if (fetchedAt <= 0L) return null
        val raw = stored.getString(K_PRICES, null) ?: return null
        val prices = try {
            val json = JSONObject(raw)
            val out = LinkedHashMap<String, Double>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                out[key] = json.getDouble(key)
            }
            out
        } catch (_: Exception) {
            return null
        }
        return Snapshot(prices, fetchedAt, stored.getString(K_DATE, "") ?: "")
    }

    /**
     * Serve the cache immediately on [onResult], then refresh on a background
     * thread and deliver a second, fresher result. [onDone] runs once the
     * attempt has concluded either way.
     */
    fun load(
        context: Context,
        keys: Collection<String>,
        onResult: (Result) -> Unit,
        onDone: () -> Unit = {},
    ) {
        val app = context.applicationContext
        onResult(Result(cached(app), refreshed = false))

        executor.execute {
            try {
                onResult(fetch(app, keys))
            } finally {
                onDone()
            }
        }
    }

    /** Runs on [executor]. */
    private fun fetch(context: Context, keys: Collection<String>): Result {
        val cached = cached(context)
        if (!Prefs.hasApiKey(context)) {
            return Result(cached, refreshed = false, failure = Failure.NO_KEY)
        }

        // SflApi paces us itself: if the poll worker just hit this endpoint it
        // sleeps out the gap rather than asking the server for trouble.
        return when (val response = SflApi.getData(context, "/community/data?type=marketplaceActivity")) {
            is SflApi.ApiResult.Success -> {
                val snapshot = MarketReport.parse(response.body, keys, System.currentTimeMillis())
                    ?: return Result(cached, refreshed = false, failure = Failure.HTTP, message = "no report payload")
                save(context, snapshot)
                Result(snapshot, refreshed = true)
            }

            SflApi.ApiResult.Throttled -> Result(cached, refreshed = false, failure = Failure.BUSY)
            SflApi.ApiResult.NoKey -> Result(cached, refreshed = false, failure = Failure.NO_KEY)
            is SflApi.ApiResult.HttpError ->
                Result(cached, refreshed = false, failure = Failure.HTTP, message = "HTTP ${response.code}")
            is SflApi.ApiResult.Failure ->
                Result(cached, refreshed = false, failure = Failure.NETWORK, message = response.message)
        }
    }

    private fun save(context: Context, snapshot: Snapshot) {
        val json = JSONObject()
        for ((key, value) in snapshot.prices) json.put(key, value)
        prefs(context).edit()
            .putString(K_PRICES, json.toString())
            .putLong(K_FETCHED, snapshot.fetchedAt)
            .putString(K_DATE, snapshot.reportDate)
            .apply()
    }
}

/**
 * Pulls the floor prices we care about out of a marketplace activity report.
 *
 * Split from [MarketPrices] so the parsing — which report day wins, what a
 * missing listing means — can be unit tested without an Android runtime.
 *
 * `reports` is keyed by UTC day. We want today's live report, falling back to
 * the newest day present when today has not been written yet.
 */
object MarketReport {

    /** Floors for [keys], or null when the payload is not a report at all. */
    fun parse(body: JSONObject, keys: Collection<String>, now: Long): MarketPrices.Snapshot? {
        val reports = body.optJSONObject("reports") ?: return null
        val today = LocalDate.now(ZoneOffset.UTC).toString()
        val date = when {
            reports.has(today) -> today
            else -> reports.keys().asSequence()
                .filter { runCatching { LocalDate.parse(it) }.isSuccess }
                .maxOrNull() ?: return null
        }
        val items = reports.optJSONObject(date)?.optJSONObject("items") ?: return null

        val prices = LinkedHashMap<String, Double>()
        for (key in keys) {
            // A key with no entry has never traded and is not listed; an entry
            // without `floor` has trade history but an empty order book. Either
            // way there is nothing to buy at a known price.
            val floor = items.optJSONObject(key)?.optDouble("floor", Double.NaN) ?: Double.NaN
            if (floor.isFinite() && floor >= 0) prices[key] = floor
        }
        return MarketPrices.Snapshot(prices, now, date)
    }
}
