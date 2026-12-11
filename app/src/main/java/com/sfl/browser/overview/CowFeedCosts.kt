package com.sfl.browser.overview

import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

/**
 * What it costs to push a cow to its next level, option by option.
 *
 * The numbers are lifted from the game repo (`sunflower-land/sunflower-land`):
 *
 *  - `ANIMAL_LEVELS.Cow` — the XP each level starts at. Level 15 is the top.
 *  - `ANIMAL_FOOD_EXPERIENCE.Cow` — XP one feeding gives, indexed by the cow's
 *    *current* level. It moves around: Kernel Blend is worth 60 at levels 0–2
 *    and 10 from level 3 on, Hay flips the other way.
 *  - `BEETLE_FEEDING_XP` — flat XP per Beetle, the same at every level.
 *  - `REQUIRED_FOOD_QTY.Cow = 5` — each feed in a batch consumes five units.
 *    A game action can feed a batch of several feeds, determined by the XP
 *    remaining and the favourite food's XP. Beetles are fed one at a time.
 *
 * The four mixed feeds are not tradeable, so they are priced through the crop
 * their recipe asks for — 1 Corn, 1 Wheat, 1 Barley, or one of each — using the
 * marketplace floor for that crop. The Beetles are tradeable in their own right
 * and are priced directly.
 *
 * [rows] also takes a [FeedBoosts]: the player's Dr Cow, skills, wearables and
 * so on, which the game applies to the crop feeds only. Beetles are excluded
 * from every boost by the game itself, so a boost stack always shifts the
 * feed-vs-beetle balance rather than moving both sides together.
 *
 * Nothing here touches Android, so the maths can be unit tested.
 */
object CowFeedCosts {

    /** XP at which each level starts; the index is the level. */
    val levelXp = intArrayOf(
        0, 180, 360, 720, 1080, 1440, 1980, 2520, 3060, 3600,
        4320, 5040, 5760, 6480, 7200, 8160,
    )

    const val MAX_LEVEL = 15

    /** Units of feed one feeding action eats. Beetles override this with 1. */
    const val UNITS_PER_FEEDING = 5

    // Marketplace keys (collection-id) for everything the table buys.
    const val CORN = "collectibles-216"
    const val WHEAT = "collectibles-210"
    const val BARLEY = "collectibles-257"
    const val GREEN_BEETLE = "collectibles-3084"
    const val BLUE_BEETLE = "collectibles-3085"
    const val PINK_BEETLE = "collectibles-3086"
    const val AMBER_BEETLE = "collectibles-3087"

    /** One way to feed a cow, and the market key(s) that pay for it. */
    class Option(
        val id: String,
        val label: String,
        /** Marketplace key -> how many of it one unit of this option needs. */
        val recipe: List<Pair<String, Int>>,
        /** XP one feeding gives, indexed by the cow's current level. */
        val xp: IntArray,
        /** Units one feeding eats. */
        val units: Int,
        /** What the units are called in a cell. */
        val unit: String,
        /** True when the unit noun needs an -s. */
        val pluralUnit: Boolean = false,
        /**
         * True for the Beetles, which the game never boosts: one per feeding,
         * flat XP, and exempt from every feed-quantity and feed-XP modifier.
         */
        val isBeetle: Boolean = false,
    ) {
        val marketKeys: List<String> = recipe.map { it.first }
    }

    private val kernelBlendXp = intArrayOf(
        60, 60, 60, 10, 10, 10, 10, 10, 10, 10, 10, 10, 10, 10, 10, 10,
    )
    private val hayXp = intArrayOf(
        10, 10, 10, 60, 60, 60, 20, 20, 20, 20, 20, 20, 20, 20, 20, 20,
    )
    private val nutriBarleyXp = intArrayOf(
        20, 20, 20, 20, 20, 20, 60, 60, 60, 60, 30, 30, 30, 30, 30, 30,
    )
    private val mixedGrainXp = intArrayOf(
        30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 80, 80, 80, 80, 80, 80,
    )

    /** Beetles ignore the level: the XP is the same from 0 to 15. */
    private fun flatXp(value: Int) = IntArray(MAX_LEVEL + 1) { value }

    val options: List<Option> = listOf(
        Option(
            "kernel_blend", "Kernel Blend", listOf(CORN to 1),
            kernelBlendXp, UNITS_PER_FEEDING, "corn",
        ),
        Option(
            "hay", "Hay", listOf(WHEAT to 1),
            hayXp, UNITS_PER_FEEDING, "wheat",
        ),
        Option(
            "nutribarley", "NutriBarley", listOf(BARLEY to 1),
            nutriBarleyXp, UNITS_PER_FEEDING, "barley",
        ),
        Option(
            "mixed_grain", "Mixed Grain",
            listOf(WHEAT to 1, CORN to 1, BARLEY to 1),
            mixedGrainXp, UNITS_PER_FEEDING, "each",
        ),
        Option(
            "green_beetle", "Green Beetle", listOf(GREEN_BEETLE to 1),
            flatXp(100), 1, "beetle", pluralUnit = true, isBeetle = true,
        ),
        Option(
            "blue_beetle", "Blue Beetle", listOf(BLUE_BEETLE to 1),
            flatXp(200), 1, "beetle", pluralUnit = true, isBeetle = true,
        ),
        Option(
            "pink_beetle", "Pink Beetle", listOf(PINK_BEETLE to 1),
            flatXp(400), 1, "beetle", pluralUnit = true, isBeetle = true,
        ),
        Option(
            "amber_beetle", "Amber Beetle", listOf(AMBER_BEETLE to 1),
            flatXp(800), 1, "beetle", pluralUnit = true, isBeetle = true,
        ),
    )

    /** Every marketplace key the table needs a floor price for. */
    val marketKeys: List<String> = options.flatMap { it.marketKeys }.distinct()

    /** One cell of the spreadsheet: an option, how many units it needs, what that costs. */
    class Cell(val option: Option, val units: Double, val cost: Double?)

    /** One line of the spreadsheet. [cheapest] is set on level rows only. */
    class Row(
        val label: String,
        val detail: String,
        val cells: List<Cell>,
        val cheapest: Option?,
        /** False for the "1 unit" row, whose column headers already name the unit. */
        val showUnits: Boolean = true,
        /**
         * The winning cost on a level row, null on the reference rows and when
         * nothing is priced. Cells at exactly this cost are highlighted, so a
         * tie — or Golden Cow's wall of zeroes — lights up every winner.
         */
        val minCost: Double? = null,
    )

    /**
     * The whole table for the given marketplace floors (key -> FLOWER per
     * unit), with [boosts] applied to the crop feeds.
     *
     * Two reference rows come first — the cost of one unit, then of one
     * feed (already discounted by any feed-quantity boost) — followed
     * by one row per level-up from 0 to 15. The cheapest priced option on each
     * level row is named in [Row.cheapest] and every cell at that price is
     * marked in [Row.minCost]; rows with no priced option at all highlight
     * nothing. With Golden Cow active every level row costs zero: the game
     * feeds for free off its favourite food, so no units are consumed at all.
     */
    fun rows(prices: Map<String, Double>, boosts: FeedBoosts = FeedBoosts.NONE): List<Row> {
        val rows = mutableListOf<Row>()

        rows += Row("", "", options.map { Cell(it, 1.0, cost(it, 1.0, prices)) }, null, showUnits = false)
        rows += Row(
            "", "",
            options.map { Cell(it, unitsPerFeeding(it, boosts), cost(it, unitsPerFeeding(it, boosts), prices)) },
            null,
        )

        for (level in 0 until MAX_LEVEL) {
            val xpNeeded = levelXp[level + 1] - levelXp[level]
            val cells = options.map { option ->
                if (boosts.isFree) {
                    // Golden Cow: free, and the game banks favourite-food XP
                    // whatever you feed — nothing from this column is bought.
                    return@map Cell(option, 0.0, 0.0)
                }
                val perFeeding = boostedXp(option, level, boosts)
                // The game batches crop feed using favourite-food XP and
                // recalculates the batch after each action. Each available
                // crop feed earns at most favourite-food XP, so that batch can
                // never exceed the number of chosen feeds needed. Repeating
                // batches therefore consumes ceil(remaining / chosen XP),
                // exactly as below. Beetles are applied one at a time.
                // The epsilon corrects tiny floating-point errors.
                val feedings = if (perFeeding > 0) {
                    ceil(xpNeeded / perFeeding - 1e-9).toInt()
                } else {
                    0
                }
                val units = feedings * unitsPerFeeding(option, boosts)
                Cell(option, units, cost(option, units, prices))
            }
            val minCost = cells.asSequence()
                .filter { it.cost != null }
                .minOfOrNull { it.cost!! }
            val cheapest = minCost?.let { min -> cells.first { it.cost == min }.option }
            rows += Row("${level} \u2192 ${level + 1}", "$xpNeeded XP", cells, cheapest, minCost = minCost)
        }
        return rows
    }

    /** Units one feed in a batch consumes: 5, adjusted by feed boosts. */
    private fun unitsPerFeeding(option: Option, boosts: FeedBoosts): Double =
        if (option.isBeetle) option.units.toDouble() else option.units * boosts.quantityMul

    /** XP one feeding gives for [option] at [level]; boosts never touch Beetles. */
    private fun boostedXp(option: Option, level: Int, boosts: FeedBoosts): Double =
        if (option.isBeetle) option.xp[level].toDouble() else option.xp[level] * boosts.xpMul

    /** Total FLOWER to buy [units] of [option], or null when any ingredient has no price. */
    private fun cost(option: Option, units: Double, prices: Map<String, Double>): Double? {
        var total = 0.0
        for ((key, perUnit) in option.recipe) {
            val price = prices[key] ?: return null
            total += price * perUnit * units
        }
        return total
    }

    /**
     * "15 corn", "4.75 corn", "1 beetle", "free" — what a cell's number is
     * counting. A boost stack can split the game's five-unit feeding into
     * fractions, and Golden Cow consumes nothing at all.
     */
    fun unitsLabel(cell: Cell): String {
        if (cell.units <= 0.0) return "free"
        val option = cell.option
        val noun = if (option.pluralUnit && cell.units != 1.0) "${option.unit}s" else option.unit
        return "${formatUnits(cell.units)} $noun"
    }

    /** "15", "4.75", "7.125" — units stay whole until a boost splits them. */
    fun formatUnits(value: Double): String {
        val rounded = round(value * 1e6) / 1e6
        return if (rounded == floor(rounded)) rounded.toLong().toString() else rounded.toString()
    }

    /** "\u00d70.95", "\u00d73" — how a boost multiplies a number, for the boost list. */
    fun formatMultiplier(value: Double): String {
        val text = if (value == floor(value)) value.toLong().toString() else value.toString()
        return "\u00d7$text"
    }

    /** What one unit of an option is made of, for the column header. */
    fun recipeLabel(option: Option): String {
        val parts = option.recipe
        if (parts.size > 1) return "1 of each crop"
        val (key, quantity) = parts.first()
        val name = when (key) {
            CORN -> "corn"
            WHEAT -> "wheat"
            BARLEY -> "barley"
            else -> if (option.pluralUnit) "beetle" else key
        }
        return "$quantity $name"
    }

    /**
     * FLOWER with as many decimals as the number needs, trimmed of the ones it
     * does not: a barley-heavy row can be a fraction of a FLOWER, a long
     * level-up can run into the thousands.
     */
    fun formatFlower(value: Double): String {
        if (!value.isFinite()) return "\u2014"
        val decimals = when {
            value >= 10_000 -> 0
            value >= 1_000 -> 1
            value >= 1 -> 3
            value >= 0.01 -> 4
            else -> 6
        }
        val text = String.format(Locale.US, "%,.${decimals}f", value)
        val parts = text.split('.')
        if (parts.size != 2) return text
        val fraction = parts[1].trimEnd('0')
        return if (fraction.isEmpty()) parts[0] else "${parts[0]}.$fraction"
    }
}
