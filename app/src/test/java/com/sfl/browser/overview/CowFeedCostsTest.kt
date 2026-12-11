package com.sfl.browser.overview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.math.RoundingMode

class CowFeedCostsTest {

    private val prices = mapOf(
        CowFeedCosts.CORN to 0.01,
        CowFeedCosts.WHEAT to 0.02,
        CowFeedCosts.BARLEY to 0.03,
        CowFeedCosts.GREEN_BEETLE to 1.0,
        CowFeedCosts.BLUE_BEETLE to 3.0,
        CowFeedCosts.PINK_BEETLE to 8.0,
        CowFeedCosts.AMBER_BEETLE to 20.0,
    )

    private fun table(with: Map<String, Double> = prices, boosts: FeedBoosts = FeedBoosts.NONE) =
        CowFeedCosts.rows(with, boosts)

    private fun option(id: String) = CowFeedCosts.options.first { it.id == id }

    private fun CowFeedCosts.Row.cell(id: String) = cells.first { it.option.id == id }

    @Test
    fun twoReferenceRowsThenOneRowPerLevelUp() {
        val rows = table()
        assertEquals(17, rows.size)
        assertEquals("0 \u2192 1", rows[2].label)
        assertEquals("180 XP", rows[2].detail)
        assertEquals("14 \u2192 15", rows[16].label)
        assertEquals("960 XP", rows[16].detail)
        // The reference rows take their label from the activity, not from here.
        assertEquals("", rows[0].label)
        assertEquals("", rows[1].label)
    }

    @Test
    fun aCowEatsFiveUnitsPerFeedingAndBeetlesAreFedOneAtATime() {
        // Level 0 -> 1 needs 180 XP: Kernel Blend gives 60 a feeding, so three
        // feedings, five units each. The game's own test puts it the same way.
        val first = table()[2]
        assertEquals(15.0, first.cell("kernel_blend").units, 0.0)
        assertEquals(90.0, first.cell("hay").units, 0.0)
        assertEquals(45.0, first.cell("nutribarley").units, 0.0)
        assertEquals(30.0, first.cell("mixed_grain").units, 0.0)
        assertEquals(2.0, first.cell("green_beetle").units, 0.0)
        assertEquals(1.0, first.cell("blue_beetle").units, 0.0)
    }

    @Test
    fun unitAndFeedingRowsShowOneUnitAndOneFeeding() {
        val rows = table()
        assertEquals(1.0, rows[0].cell("kernel_blend").units, 0.0)
        assertEquals(5.0, rows[1].cell("kernel_blend").units, 0.0)
        assertEquals(1.0, rows[1].cell("amber_beetle").units, 0.0)
        // The unit row's column headers already name the unit.
        assertFalse(rows[0].showUnits)
        assertTrue(rows[1].showUnits)
    }

    @Test
    fun costIsUnitsTimesTheFloorPriceOfEveryIngredient() {
        val first = table()[2]
        assertEquals(0.15, first.cell("kernel_blend").cost!!, 1e-9)
        assertEquals(1.80, first.cell("hay").cost!!, 1e-9)
        assertEquals(1.35, first.cell("nutribarley").cost!!, 1e-9)
        // 30 wheat + 30 corn + 30 barley.
        assertEquals(1.80, first.cell("mixed_grain").cost!!, 1e-9)
        assertEquals(2.0, first.cell("green_beetle").cost!!, 1e-9)
        assertEquals(20.0, first.cell("amber_beetle").cost!!, 1e-9)
    }

    @Test
    fun eachLevelHighlightsItsOwnCheapestOption() {
        val rows = table()
        // At level 0 Kernel Blend is worth 60 XP a feeding and corn is cheap.
        assertSame(option("kernel_blend"), rows[2].cheapest)
        // From level 3 Kernel Blend drops to 10 XP while Hay jumps to 60.
        val levelFour = rows[5]
        assertEquals("3 \u2192 4", levelFour.label)
        assertEquals("360 XP", levelFour.detail)
        assertSame(option("hay"), levelFour.cheapest)
        assertEquals(0.60, levelFour.cell("hay").cost!!, 1e-9)
    }

    @Test
    fun referenceRowsAreNeverHighlighted() {
        val rows = table()
        assertNull(rows[0].cheapest)
        assertNull(rows[1].cheapest)
    }

    @Test
    fun anItemWithNoListingIsUnpriceableAndNeverTheCheapest() {
        val withoutBarley = prices - CowFeedCosts.BARLEY
        val first = table(withoutBarley)[2]
        assertNull(first.cell("nutribarley").cost)
        assertNull(first.cell("mixed_grain").cost)
        // Everything else still prices, so the row still has a winner.
        assertSame(option("kernel_blend"), first.cheapest)
    }

    @Test
    fun aRowWithNoPricesAtAllHighlightsNothing() {
        val first = table(emptyMap())[2]
        first.cells.forEach { assertNull(it.cost) }
        assertNull(first.cheapest)
    }

    @Test
    fun feedXpMatchesTheGameTable() {
        val kernel = option("kernel_blend").xp
        assertEquals(60, kernel[0])
        assertEquals(60, kernel[2])
        assertEquals(10, kernel[3])

        val hay = option("hay").xp
        assertEquals(10, hay[2])
        assertEquals(60, hay[3])
        assertEquals(20, hay[6])

        val barley = option("nutribarley").xp
        assertEquals(60, barley[9])
        assertEquals(30, barley[10])

        val mixed = option("mixed_grain").xp
        assertEquals(30, mixed[9])
        assertEquals(80, mixed[10])
    }

    /** Simulate getFeedBatchSize and feedAnimal using the game's decimal arithmetic. */
    private fun gameBatches(level: Int, food: CowFeedCosts.Option, boosts: FeedBoosts): List<Int> {
        val cropFeeds = CowFeedCosts.options.filterNot { it.isBeetle }
        val xpMultiplier = boosts.boosts.fold(BigDecimal.ONE) { value, boost ->
            value.multiply(BigDecimal.valueOf(boost.xpMul))
        }
        val favouriteXp = BigDecimal.valueOf(cropFeeds.maxOf { it.xp[level] }.toLong())
            .multiply(xpMultiplier)
        val chosenXp = BigDecimal.valueOf(food.xp[level].toLong()).let {
            if (food.isBeetle) it else it.multiply(xpMultiplier)
        }
        var remaining = BigDecimal.valueOf((CowFeedCosts.levelXp[level + 1] - CowFeedCosts.levelXp[level]).toLong())
        val batches = mutableListOf<Int>()
        while (remaining.signum() > 0) {
            val batch = if (food.isBeetle) 1 else
                remaining.divide(favouriteXp, 0, RoundingMode.CEILING).intValueExact()
            batches += batch
            remaining = remaining.subtract(chosenXp.multiply(BigDecimal.valueOf(batch.toLong())))
        }
        return batches
    }

    @Test
    fun favouriteFeedsChangeAtTheCorrectLevels() {
        val expected = listOf(
            "kernel_blend", "kernel_blend", "kernel_blend",
            "hay", "hay", "hay",
            "nutribarley", "nutribarley", "nutribarley", "nutribarley",
            "mixed_grain", "mixed_grain", "mixed_grain", "mixed_grain", "mixed_grain",
        )
        val crops = CowFeedCosts.options.filterNot { it.isBeetle }
        for (level in 0 until CowFeedCosts.MAX_LEVEL) {
            assertEquals(expected[level], crops.maxByOrNull { it.xp[level] }!!.id)
        }
    }

    @Test
    fun batchesUseFavouriteXpButAwardTheChosenFoodsXp() {
        // Level 0: favourite Kernel Blend earns 60 XP; Hay earns 10 XP.
        // The game starts both with a three-feed batch and recalculates after
        // each Hay action, until 18 Hay feeds have earned the required 180 XP.
        assertEquals(listOf(3), gameBatches(0, option("kernel_blend"), FeedBoosts.NONE))
        assertEquals(
            listOf(3, 3, 2, 2, 2, 1, 1, 1, 1, 1, 1),
            gameBatches(0, option("hay"), FeedBoosts.NONE),
        )
        assertEquals(listOf(1, 1), gameBatches(0, option("green_beetle"), FeedBoosts.NONE))
    }

    @Test
    fun tableTotalsMatchRepeatedGameBatchesAtEveryLevel() {
        val stacks = listOf(
            FeedBoosts.NONE,
            boosts(FeedBoost("Pig Onesie", xpMul = 1.05)),
            boosts(FeedBoost("Chonky Feed", quantityMul = 1.5, xpMul = 2.0)),
            boosts(FeedBoost("Chonky Feed", quantityMul = 1.75, xpMul = 2.5), FeedBoost("Pig Onesie", xpMul = 1.05)),
            boosts(FeedBoost("Chonky Feed", quantityMul = 2.0, xpMul = 3.0), FeedBoost("Dr Cow", quantityMul = 0.95)),
        )
        for (stack in stacks) {
            val rows = table(boosts = stack)
            for (level in 0 until CowFeedCosts.MAX_LEVEL) {
                for (food in CowFeedCosts.options) {
                    val feedCount = gameBatches(level, food, stack).sum()
                    val unitsPerFeed = if (food.isBeetle) 1.0 else 5.0 * stack.quantityMul
                    assertEquals("level $level, ${food.id}", feedCount * unitsPerFeed,
                        rows[level + 2].cell(food.id).units, 1e-8)
                }
            }
        }
    }

    @Test
    fun preferredFeedIsNotNecessarilyTheCheapest() {
        val cheapWheat = prices + (CowFeedCosts.WHEAT to 0.0001)
        val first = table(cheapWheat)[2]
        assertSame(option("hay"), first.cheapest)
        assertEquals(90.0, first.cell("hay").units, 0.0)
    }

    @Test
    fun theTableBuysSevenMarketplaceItems() {
        assertEquals(
            listOf(
                CowFeedCosts.CORN, CowFeedCosts.WHEAT, CowFeedCosts.BARLEY,
                CowFeedCosts.GREEN_BEETLE, CowFeedCosts.BLUE_BEETLE,
                CowFeedCosts.PINK_BEETLE, CowFeedCosts.AMBER_BEETLE,
            ),
            CowFeedCosts.marketKeys,
        )
    }

    @Test
    fun cellLabelsReadLikeAQuantity() {
        val first = table()[2]
        assertEquals("15 corn", CowFeedCosts.unitsLabel(first.cell("kernel_blend")))
        assertEquals("1 beetle", CowFeedCosts.unitsLabel(table()[1].cell("blue_beetle")))
        assertEquals("2 beetles", CowFeedCosts.unitsLabel(first.cell("green_beetle")))
        assertEquals("30 each", CowFeedCosts.unitsLabel(first.cell("mixed_grain")))
    }

    @Test
    fun columnHeadersNameTheIngredientBehindEachColumn() {
        assertEquals("1 corn", CowFeedCosts.recipeLabel(option("kernel_blend")))
        assertEquals("1 wheat", CowFeedCosts.recipeLabel(option("hay")))
        assertEquals("1 barley", CowFeedCosts.recipeLabel(option("nutribarley")))
        assertEquals("1 of each crop", CowFeedCosts.recipeLabel(option("mixed_grain")))
        assertEquals("1 beetle", CowFeedCosts.recipeLabel(option("amber_beetle")))
    }

    // ------------------------------------------------------------- boosts

    private fun boosts(vararg list: FeedBoost) = FeedBoosts(list.toList())

    @Test
    fun feedQuantityBoostsShrinkTheUnitsAndTheBill() {
        // Infernal Bullwhip halves the five-unit feeding: 3 feedings of 2.5.
        val whip = boosts(FeedBoost("Infernal Bullwhip", quantityMul = 0.5))
        val first = table(boosts = whip)[2]
        assertEquals(7.5, first.cell("kernel_blend").units, 1e-9)
        assertEquals(0.075, first.cell("kernel_blend").cost!!, 1e-9)
        // The feeding reference row shows the discounted batch too.
        assertEquals(2.5, table(boosts = whip)[1].cell("kernel_blend").units, 1e-9)
        // Beetles are fed one at a time no matter what is equipped.
        assertEquals(2.0, first.cell("green_beetle").units, 0.0)
        assertEquals(2.0, first.cell("green_beetle").cost!!, 1e-9)
    }

    @Test
    fun chonkyFeedTradesBiggerFeedingsForFewerOfThem() {
        // Rank 1: XP x2 but feed x1.5. Hay at level 0 goes 10 -> 20 XP a
        // feeding, so 18 feedings become 9 — each eating 7.5 wheat, not 5.
        val chonky = boosts(FeedBoost("Chonky Feed (rank 1)", quantityMul = 1.5, xpMul = 2.0))
        val first = table(boosts = chonky)[2]
        assertEquals(67.5, first.cell("hay").units, 1e-9)
        assertEquals(1.35, first.cell("hay").cost!!, 1e-9)
        // Chonky Feed never applies to a Beetle: still 2 green, 2.0 FLOWER.
        assertEquals(2.0, first.cell("green_beetle").units, 0.0)
        assertEquals(2.0, first.cell("green_beetle").cost!!, 1e-9)
    }

    @Test
    fun anXpBoostAloneCanTipTheFeedings() {
        // Pig Onesie is +5% XP only: Kernel Blend at level 3 goes 10 -> 10.5,
        // which turns an exact 36 feedings into 35.
        val onesie = boosts(FeedBoost("Pig Onesie", xpMul = 1.05))
        assertEquals(180.0, table()[5].cell("kernel_blend").units, 0.0)
        assertEquals(175.0, table(boosts = onesie)[5].cell("kernel_blend").units, 1e-9)
    }

    @Test
    fun aDietDebuffThatMissesCowsMakesThemHungrier() {
        // Clucky Grazing is a chicken skill: at rank 1 it debuffs cows x1.5.
        val clucky = boosts(FeedBoost("Clucky Grazing (rank 1)", quantityMul = 1.5))
        val first = table(boosts = clucky)[2]
        assertEquals(22.5, first.cell("kernel_blend").units, 1e-9)
        assertEquals(0.225, first.cell("kernel_blend").cost!!, 1e-9)
    }

    @Test
    fun goldenCowMakesEveryLevelFreeAndEveryCellAWinner() {
        val golden = boosts(FeedBoost("Golden Cow", freeFeed = true))
        val rows = table(boosts = golden)
        for (row in rows.drop(2)) {
            assertEquals(0.0, row.minCost!!, 0.0)
            row.cells.forEach { cell ->
                assertEquals(0.0, cell.cost!!, 0.0)
                assertEquals(0.0, cell.units, 0.0)
                // Every cell ties at zero, so minCost marks them all.
                assertEquals(row.minCost!!, cell.cost!!, 0.0)
            }
        }
        // The reference rows still price the goods themselves.
        assertEquals(0.01, rows[0].cell("kernel_blend").cost!!, 1e-9)
        assertNull(rows[0].minCost)
        assertNull(rows[0].cheapest)
    }

    @Test
    fun fractionalUnitsAndFreeFeedingReadCleanly() {
        val split = CowFeedCosts.Cell(option("kernel_blend"), 4.75, 0.0475)
        assertEquals("4.75 corn", CowFeedCosts.unitsLabel(split))
        val free = CowFeedCosts.Cell(option("hay"), 0.0, 0.0)
        assertEquals("free", CowFeedCosts.unitsLabel(free))
    }

    @Test
    fun multipliersFormatForTheBoostList() {
        assertEquals("\u00d70.95", CowFeedCosts.formatMultiplier(0.95))
        assertEquals("\u00d72.5", CowFeedCosts.formatMultiplier(2.5))
        assertEquals("\u00d73", CowFeedCosts.formatMultiplier(3.0))
    }

    @Test
    fun flowerFormatsToThePrecisionItNeeds() {
        assertEquals("15,000", CowFeedCosts.formatFlower(15_000.0))
        assertEquals("1,000.5", CowFeedCosts.formatFlower(1_000.5))
        assertEquals("12", CowFeedCosts.formatFlower(12.0))
        assertEquals("1.5", CowFeedCosts.formatFlower(1.5))
        assertEquals("0.15", CowFeedCosts.formatFlower(0.15))
        assertEquals("0.001234", CowFeedCosts.formatFlower(0.001234))
        assertEquals("\u2014", CowFeedCosts.formatFlower(Double.NaN))
    }
}
