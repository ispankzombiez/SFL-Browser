package com.sfl.browser.overview

import android.content.Context
import com.sfl.browser.data.Prefs
import com.sfl.browser.notify.SflApi
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import kotlin.math.floor

/**
 * One boost that changes what feeding a cow costs or yields, as the game
 * applies it. Everything here mirrors `getBoostedFoodQuantity` and
 * `handleFoodXP` in `sunflower-land/sunflower-land`:
 *
 *  - [quantityMul] scales how many feed units one feeding action eats. The
 *    game multiplies `REQUIRED_FOOD_QTY.Cow = 5` by every active boost in
 *    turn, so the total is the product of them all.
 *  - [xpMul] scales the XP one feeding gives.
 *  - [freeFeed] (Golden Cow) short-circuits the whole calculation: feeding
 *    costs nothing and the game feeds its favourite-food XP regardless of
 *    which column you would have picked.
 *
 * Beetles are excluded from every one of these boosts by the game itself
 * (`!isBeetle(food)` guards, and beetles are always fed one at a time with
 * `quantity = 1`), so a [FeedBoosts] only ever touches the crop feeds —
 * which is exactly what makes the feed-vs-beetle comparison shift.
 */
data class FeedBoost(
    /** Display name, skills suffixed with their rank: "Chonky Feed (rank 2)". */
    val label: String,
    /** Multiplier on feed units per feeding; 1.0 when it does not touch quantity. */
    val quantityMul: Double = 1.0,
    /** Multiplier on feed XP; 1.0 when it does not touch XP. */
    val xpMul: Double = 1.0,
    /** True for Golden Cow, where feeding is free outright. */
    val freeFeed: Boolean = false,
)

/** Every boost active on one farm, stacked into the multipliers the maths uses. */
data class FeedBoosts(val boosts: List<FeedBoost>) {
    /** The product of all quantity boosts, exactly as the game chains them. */
    val quantityMul: Double = boosts.fold(1.0) { acc, boost -> acc * boost.quantityMul }

    /** The product of all feed-XP boosts. */
    val xpMul: Double = boosts.fold(1.0) { acc, boost -> acc * boost.xpMul }

    /** True when Golden Cow makes feeding free. */
    val isFree: Boolean = boosts.any { it.freeFeed }

    companion object {
        /** No boosts: base rates, which is what the table shows by default. */
        val NONE = FeedBoosts(emptyList())
    }
}

/**
 * Pulls the feed boosts out of a `/community/farms/{id}` payload.
 *
 * Split from [CowFeedBoosts] — and free of Android — so the detection rules
 * can be unit tested against raw farm JSON. The checks mirror the game's own:
 *
 *  - Collectibles count only when *placed and ready*: `readyAt` in the past,
 *    coordinates set, not `used` (`isCollectibleBuilt`). Being in the
 *    inventory is not enough — an unplaced Dr Cow boosts nothing.
 *  - The Collie Shrine is a temporary collectible: active from `createdAt`
 *    for seven days plus any `extendedMs` bought while placed
 *    (`isTemporaryCollectibleActive`).
 *  - Wearables count when equipped by the main bumpkin or a farm hand
 *    (`isWearableActive`).
 *  - Skills are stored as `bumpkin.skills[name] = rank`; the rank is floored
 *    and clamped to 3 (`getSkillLevel`).
 *  - Honey Treat is a per-animal buff on a cow (`feedBuff`), which the game
 *    deletes once its harvests run out.
 */
object FarmBoosts {

    /** Every pet shrine, Collie included, expires seven days after placement. */
    private const val SHRINE_MS = 7L * 24 * 60 * 60 * 1000

    // Per-rank effects, indexed by rank - 1, from bumpkinSkills.ts.
    private val EFFICIENT_FEEDING = doubleArrayOf(0.95, 0.94, 0.925)
    private val DIET_BUFF = doubleArrayOf(0.75, 0.65, 0.5)
    private val DIET_DEBUFF = doubleArrayOf(1.5, 1.55, 1.65)
    private val CHONKY_FEED_COST = doubleArrayOf(1.5, 1.75, 2.0)
    private val CHONKY_FEED_XP = doubleArrayOf(2.0, 2.5, 3.0)

    /** The feed boosts active on [farm] at time [now]. */
    fun parse(farm: JSONObject, now: Long): FeedBoosts {
        val boosts = mutableListOf<FeedBoost>()

        if (isBuilt(farm, "Golden Cow", now)) {
            boosts += FeedBoost("Golden Cow", freeFeed = true)
        }
        if (isBuilt(farm, "Dr Cow", now)) {
            boosts += FeedBoost("Dr Cow", quantityMul = 0.95)
        }
        if (isWorn(farm, "Infernal Bullwhip")) {
            boosts += FeedBoost("Infernal Bullwhip", quantityMul = 0.5)
        }
        if (isActiveShrine(farm, "Collie Shrine", now)) {
            boosts += FeedBoost("Collie Shrine", quantityMul = 0.95)
        }
        if (hasHoneyTreat(farm)) {
            boosts += FeedBoost("Honey Treat", quantityMul = 0.75)
        }

        rank(farm, "Efficient Feeding")?.let { r ->
            boosts += FeedBoost(
                "Efficient Feeding (rank $r)",
                quantityMul = EFFICIENT_FEEDING[r - 1],
            )
        }

        // Each diet skill cuts its own animal's feed and raises every other
        // animal's; for cows only Cow-Smart Nutrition is the good side.
        rank(farm, "Cow-Smart Nutrition")?.let { r ->
            boosts += FeedBoost(
                "Cow-Smart Nutrition (rank $r)",
                quantityMul = DIET_BUFF[r - 1],
            )
        }
        for (skill in listOf("Clucky Grazing", "Sheepwise Diet", "Swill Savvy")) {
            rank(farm, skill)?.let { r ->
                boosts += FeedBoost("$skill (rank $r)", quantityMul = DIET_DEBUFF[r - 1])
            }
        }

        rank(farm, "Chonky Feed")?.let { r ->
            boosts += FeedBoost(
                "Chonky Feed (rank $r)",
                quantityMul = CHONKY_FEED_COST[r - 1],
                xpMul = CHONKY_FEED_XP[r - 1],
            )
        }
        if (isWorn(farm, "Pig Onesie")) {
            boosts += FeedBoost("Pig Onesie", xpMul = 1.05)
        }

        return FeedBoosts(boosts)
    }

    /** Serialises boosts for the cache; the inverse of [decode]. */
    fun encode(boosts: FeedBoosts): String {
        val array = JSONArray()
        for (boost in boosts.boosts) {
            array.put(
                JSONObject()
                    .put("label", boost.label)
                    .put("q", boost.quantityMul)
                    .put("x", boost.xpMul)
                    .put("free", boost.freeFeed),
            )
        }
        return array.toString()
    }

    /** Reads back what [encode] wrote; anything malformed is "no boosts". */
    fun decode(raw: String?): List<FeedBoost> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                val label = item.optString("label")
                if (label.isEmpty()) return@mapNotNull null
                FeedBoost(
                    label = label,
                    quantityMul = item.optDouble("q", 1.0),
                    xpMul = item.optDouble("x", 1.0),
                    freeFeed = item.optBoolean("free", false),
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    // -------------------------------------------------- the game's checks

    /** `isCollectibleBuilt`: placed across every location, ready, not spent. */
    private fun isBuilt(farm: JSONObject, name: String, now: Long): Boolean =
        placed(farm, name).any { item ->
            item.optLong("readyAt", 0L) <= now &&
                item.optJSONObject("coordinates") != null &&
                !item.optBoolean("used", false)
        }

    /** `isTemporaryCollectibleActive`: inside the placement's expiry window. */
    private fun isActiveShrine(farm: JSONObject, name: String, now: Long): Boolean =
        placed(farm, name).any { item ->
            item.optLong("createdAt", 0L) + SHRINE_MS + item.optLong("extendedMs", 0L) > now
        }

    /** A collectible sits in `collectibles`, `home` or either interior floor. */
    private fun placed(farm: JSONObject, name: String): Sequence<JSONObject> = sequence {
        yieldAll(items(farm, name))
        farm.optJSONObject("home")?.let { yieldAll(items(it, name)) }
        val interior = farm.optJSONObject("interior")
        for (floor in listOf("ground", "level_one")) {
            val layer = interior?.optJSONObject(floor) ?: continue
            yieldAll(items(layer, name))
        }
    }

    private fun items(root: JSONObject, name: String): List<JSONObject> {
        val array = root.optJSONObject("collectibles")?.optJSONArray(name) ?: return emptyList()
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }
    }

    /** `isWearableActive`: worn by the main bumpkin or any farm hand. */
    private fun isWorn(farm: JSONObject, name: String): Boolean = equipped(farm).contains(name)

    private fun equipped(farm: JSONObject): Set<String> = buildSet {
        farm.optJSONObject("bumpkin")?.optJSONObject("equipped")?.let { addAll(names(it)) }
        val hands = farm.optJSONObject("farmHands")?.optJSONObject("bumpkins") ?: return@buildSet
        val ids = hands.keys()
        while (ids.hasNext()) {
            hands.optJSONObject(ids.next())?.optJSONObject("equipped")?.let { addAll(names(it)) }
        }
    }

    private fun names(map: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val keys = map.keys()
        while (keys.hasNext()) {
            val value = map.optString(keys.next(), "")
            if (value.isNotEmpty()) out += value
        }
        return out
    }

    /** `getSkillLevel`: the rank stored under the skill's name, 1..3. */
    private fun rank(farm: JSONObject, skill: String): Int? {
        val stored = farm.optJSONObject("bumpkin")?.optJSONObject("skills")?.optDouble(skill, 0.0)
            ?: return null
        if (!stored.isFinite()) return null
        return floor(stored).toInt().coerceIn(0, 3).takeIf { it in 1..3 }
    }

    /** A cow carrying a Honey Treat still has charges left on its `feedBuff`. */
    private fun hasHoneyTreat(farm: JSONObject): Boolean {
        val animals = farm.optJSONObject("barn")?.optJSONObject("animals") ?: return false
        val ids = animals.keys()
        while (ids.hasNext()) {
            val buff = animals.optJSONObject(ids.next())?.optJSONObject("feedBuff") ?: continue
            if (buff.optString("name") == "Honey Treat" &&
                buff.optInt("harvestsRemaining", 0) > 0
            ) {
                return true
            }
        }
        return false
    }
}

/**
 * The farm's feed boosts, cached so the Cow feed screen paints straight away
 * and refreshed alongside the marketplace prices.
 *
 * Follows the [MarketPrices] shape: serve [cached] on the calling thread, then
 * fetch `GET /community/farms/{id}` on a background thread. The payload is the
 * whole game state, but only the boost fields are read and only the boost list
 * is persisted — a farm response is hundreds of kilobytes.
 */
object CowFeedBoosts {

    /** Why a refresh did not produce anything newer. */
    enum class Failure { NO_KEY, NO_FARM, BUSY, NETWORK, HTTP }

    /** What a caller gets back: always the best data we have, plus why not newer. */
    class Result(
        val boosts: FeedBoosts?,
        val refreshed: Boolean,
        val failure: Failure? = null,
        val message: String? = null,
    )

    private const val PREFS = "cow_feed_boosts"
    private const val K_BOOSTS = "boosts"
    private const val K_FETCHED = "fetchedAt"

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "cow-feed-boosts").apply { isDaemon = true }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** The last successful pull, or null if we have never made one. */
    fun cached(context: Context): FeedBoosts? {
        val stored = prefs(context)
        if (stored.getLong(K_FETCHED, 0L) <= 0L) return null
        return FeedBoosts(FarmBoosts.decode(stored.getString(K_BOOSTS, null)))
    }

    /**
     * Serve the cache immediately on [onResult], then refresh on a background
     * thread and deliver a second, fresher result. [onDone] runs once the
     * attempt has concluded either way.
     */
    fun load(
        context: Context,
        onResult: (Result) -> Unit,
        onDone: () -> Unit = {},
    ) {
        val app = context.applicationContext
        onResult(Result(cached(app), refreshed = false))

        executor.execute {
            try {
                onResult(fetch(app))
            } finally {
                onDone()
            }
        }
    }

    /** Runs on [executor]. */
    private fun fetch(context: Context): Result {
        val cached = cached(context)
        if (!Prefs.hasApiKey(context)) {
            return Result(cached, refreshed = false, failure = Failure.NO_KEY)
        }
        val farmId = Prefs.farmId(context)
        if (farmId.isBlank()) {
            return Result(cached, refreshed = false, failure = Failure.NO_FARM)
        }

        // SflApi paces us itself: the marketplace pull that shares this screen
        // just ran, so this sleeps out the gap rather than risking a 429.
        return when (val response = SflApi.get(context, "/community/farms/$farmId")) {
            is SflApi.ApiResult.Success -> {
                val farm = response.body.optJSONObject("farm")
                    ?: return Result(cached, refreshed = false, failure = Failure.HTTP, message = "no farm payload")
                val boosts = FarmBoosts.parse(farm, System.currentTimeMillis())
                save(context, boosts)
                Result(boosts, refreshed = true)
            }

            SflApi.ApiResult.Throttled -> Result(cached, refreshed = false, failure = Failure.BUSY)
            SflApi.ApiResult.NoKey -> Result(cached, refreshed = false, failure = Failure.NO_KEY)
            is SflApi.ApiResult.HttpError ->
                Result(cached, refreshed = false, failure = Failure.HTTP, message = "HTTP ${response.code}")
            is SflApi.ApiResult.Failure ->
                Result(cached, refreshed = false, failure = Failure.NETWORK, message = response.message)
        }
    }

    private fun save(context: Context, boosts: FeedBoosts) {
        prefs(context).edit()
            .putString(K_BOOSTS, FarmBoosts.encode(boosts))
            .putLong(K_FETCHED, System.currentTimeMillis())
            .apply()
    }
}
