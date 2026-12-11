package com.sfl.browser.overview

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CowFeedBoostsTest {

    private val now = 1_700_000_000_000L
    private val day = 24L * 60 * 60 * 1000

    private fun parse(farm: JSONObject) = FarmBoosts.parse(farm, now)

    /** A minimal farm: everything the parser walks, but empty of content. */
    private fun base() = JSONObject(
        """
        {
          "bumpkin": { "equipped": {}, "skills": {} },
          "farmHands": { "bumpkins": {} },
          "collectibles": {},
          "barn": { "animals": {} }
        }
        """.trimIndent(),
    )

    private fun JSONObject.placed(name: String, vararg items: JSONObject): JSONObject {
        val array = org.json.JSONArray()
        items.forEach { array.put(it) }
        getJSONObject("collectibles").put(name, array)
        return this
    }

    private fun item(
        readyAt: Long = now - 1_000,
        coordinates: Boolean = true,
        used: Boolean = false,
        createdAt: Long = now - 1_000,
    ) = JSONObject().apply {
        put("readyAt", readyAt)
        put("createdAt", createdAt)
        if (coordinates) put("coordinates", JSONObject().put("x", 1).put("y", 2))
        if (used) put("used", true)
    }

    @Test
    fun anEmptyFarmHasNoBoosts() {
        val boosts = parse(base())
        assertTrue(boosts.boosts.isEmpty())
        assertEquals(1.0, boosts.quantityMul, 0.0)
        assertEquals(1.0, boosts.xpMul, 0.0)
        assertFalse(boosts.isFree)
    }

    @Test
    fun aPlacedDrCowCutsFeedByFivePercent() {
        val boosts = parse(base().placed("Dr Cow", item()))
        assertEquals(1, boosts.boosts.size)
        assertEquals("Dr Cow", boosts.boosts[0].label)
        assertEquals(0.95, boosts.quantityMul, 0.0)
        assertFalse(boosts.isFree)
    }

    @Test
    fun anUnplacedDrCowBoostsNothing() {
        // Owning it in the bag is not the same as having it on the farm.
        val farm = base().put("inventory", JSONObject().put("Dr Cow", "1"))
        assertTrue(parse(farm).boosts.isEmpty())
    }

    @Test
    fun aGoldenCowMakesFeedFree() {
        val boosts = parse(base().placed("Golden Cow", item()))
        assertTrue(boosts.isFree)
        assertTrue(boosts.boosts[0].freeFeed)
    }

    @Test
    fun aCollectibleStillBuildingOrSpentIsIgnored() {
        assertTrue(parse(base().placed("Dr Cow", item(readyAt = now + 60_000))).boosts.isEmpty())
        assertTrue(parse(base().placed("Dr Cow", item(used = true))).boosts.isEmpty())
        assertTrue(parse(base().placed("Dr Cow", item(coordinates = false))).boosts.isEmpty())
    }

    @Test
    fun wearablesCountWhenEquippedByAnyone() {
        val farm = base()
        farm.getJSONObject("bumpkin").put(
            "equipped",
            JSONObject().put("hat", "Pig Onesie"),
        )
        farm.getJSONObject("farmHands").put(
            "bumpkins",
            JSONObject().put(
                "2",
                JSONObject().put("equipped", JSONObject().put("tool", "Infernal Bullwhip")),
            ),
        )
        val boosts = parse(farm)
        assertEquals(2, boosts.boosts.size)
        assertEquals(0.5, boosts.quantityMul, 0.0)
        assertEquals(1.05, boosts.xpMul, 0.0)
    }

    @Test
    fun skillsApplyTheirRank() {
        val farm = base()
        farm.getJSONObject("bumpkin").put("skills", JSONObject().put("Efficient Feeding", 2))
        val boosts = parse(farm)
        assertEquals("Efficient Feeding (rank 2)", boosts.boosts[0].label)
        assertEquals(0.94, boosts.quantityMul, 0.0)
    }

    @Test
    fun cowSmartNutritionFeedsCowsLessAndOtherDietsFeedThemMore() {
        val farm = base()
        farm.getJSONObject("bumpkin").put(
            "skills",
            JSONObject()
                .put("Cow-Smart Nutrition", 1)
                .put("Clucky Grazing", 3),
        )
        val boosts = parse(farm)
        // 0.75 from the cow's own diet skill, then x1.65 from the chicken one.
        assertEquals(0.75 * 1.65, boosts.quantityMul, 1e-12)
        assertEquals(2, boosts.boosts.size)
    }

    @Test
    fun chonkyFeedBoostsXpAndCostTogether() {
        val farm = base()
        farm.getJSONObject("bumpkin").put("skills", JSONObject().put("Chonky Feed", 2))
        val boost = parse(farm).boosts.single()
        assertEquals(1.75, boost.quantityMul, 0.0)
        assertEquals(2.5, boost.xpMul, 0.0)
    }

    @Test
    fun skillRanksAreFlooredAndCapped() {
        val farm = base()
        farm.getJSONObject("bumpkin").put("skills", JSONObject().put("Chonky Feed", 2.9))
        val floored = parse(farm).boosts.single()
        assertEquals("Chonky Feed (rank 2)", floored.label)
        assertEquals(2.5, floored.xpMul, 0.0)

        val capped = base()
        capped.getJSONObject("bumpkin").put("skills", JSONObject().put("Chonky Feed", 9))
        assertEquals(3.0, parse(capped).boosts.single().xpMul, 0.0)

        val absent = base()
        absent.getJSONObject("bumpkin").put("skills", JSONObject().put("Chonky Feed", 0))
        assertTrue(parse(absent).boosts.isEmpty())
    }

    @Test
    fun collieShrineLastsSevenDaysFromPlacement() {
        val active = base().placed("Collie Shrine", item(createdAt = now - 6 * day))
        assertEquals(0.95, parse(active).quantityMul, 0.0)

        val expired = base().placed("Collie Shrine", item(createdAt = now - 8 * day))
        assertTrue(parse(expired).boosts.isEmpty())

        // Time bought while placed extends the window.
        val extended = base().placed(
            "Collie Shrine",
            JSONObject().put("createdAt", now - 8 * day).put("extendedMs", 2 * day),
        )
        assertEquals(0.95, parse(extended).quantityMul, 0.0)
    }

    @Test
    fun honeyTreatCountsWhileChargesRemain() {
        fun barnWithBuff(name: String, harvests: Int) = JSONObject().put(
            "animals",
            JSONObject().put(
                "cow-1",
                JSONObject().put(
                    "feedBuff",
                    JSONObject().put("name", name).put("harvestsRemaining", harvests),
                ),
            ),
        )

        val active = base().put("barn", barnWithBuff("Honey Treat", 2))
        assertEquals(0.75, parse(active).quantityMul, 0.0)

        val spent = base().put("barn", barnWithBuff("Honey Treat", 0))
        assertTrue(parse(spent).boosts.isEmpty())

        val otherTreat = base().put("barn", barnWithBuff("Salt Lick", 3))
        assertTrue(parse(otherTreat).boosts.isEmpty())
    }

    @Test
    fun boostsSurviveTheCacheRoundTrip() {
        val boosts = FeedBoosts(
            listOf(
                FeedBoost("Golden Cow", freeFeed = true),
                FeedBoost("Dr Cow", quantityMul = 0.95),
                FeedBoost("Chonky Feed (rank 2)", quantityMul = 1.75, xpMul = 2.5),
            ),
        )
        val decoded = FarmBoosts.decode(FarmBoosts.encode(boosts))
        assertEquals(boosts.boosts, decoded)

        assertTrue(FarmBoosts.decode(null).isEmpty())
        assertTrue(FarmBoosts.decode("not json").isEmpty())
        // Entries without a label are dropped rather than shown nameless.
        assertTrue(FarmBoosts.decode("""[{"q":0.5}]""").isEmpty())
    }
}
