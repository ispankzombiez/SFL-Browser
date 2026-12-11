package com.sfl.browser.overview

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.appbar.MaterialToolbar
import com.sfl.browser.R
import com.sfl.browser.data.MarketPrices
import com.sfl.browser.data.DeveloperAccess
import com.sfl.browser.ui.NativeFont
import com.sfl.browser.ui.PaletteActivity
import com.sfl.browser.ui.SystemBarInsets
import com.sfl.browser.ui.appColor
import com.sfl.browser.ui.applyPaletteBackground
import com.sfl.browser.ui.dp

/**
 * The cheapest way to level a cow, laid out as a spreadsheet.
 *
 * One row per level-up from 0 to 15, one column per way to feed a cow, and each
 * cell the FLOWER it costs to buy enough of that feed at today's floor price.
 * The cheapest option on every level row is highlighted green; the button under
 * the subtitle pulls a fresh marketplace snapshot.
 *
 * Above the table sits the "Feed boosts" panel: the boosts detected on the
 * player's own farm (Dr Cow, skills, wearables, Golden Cow…), fetched from
 * `/community/farms/{id}` and applied to the crop feeds in the maths — the
 * game never boosts Beetles, so the two sides of the comparison move apart.
 *
 * It shares its shell with the Overview and Timeline screens — the same
 * `activity_timer_screen` layout, so the toolbar, subtitle and swipe-to-refresh
 * all behave the same way. It deliberately does *not* extend
 * [TimerScreenActivity], which is wired to the farm timer feed this screen has
 * no use for.
 */
class CowFeedActivity : PaletteActivity() {

    private lateinit var container: LinearLayout
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var subtitle: TextView

    private var snapshot: MarketPrices.Snapshot? = null
    private var failure: MarketPrices.Failure? = null
    private var failureMessage: String? = null

    private var boosts: FeedBoosts = FeedBoosts.NONE
    private var boostsSeen = false
    private var boostsFailure: CowFeedBoosts.Failure? = null
    private var boostsMessage: String? = null
    private var chartZoom = 1f

    /** In-flight loads, so the spinner outlives whichever finishes last. */
    private var pending = 0

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateSubtitle()
            handler.postDelayed(this, 20_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!DeveloperAccess.available(this)) {
            finish()
            return
        }
        chartZoom = savedInstanceState?.getFloat(STATE_CHART_ZOOM, 1f) ?: 1f
        setContentView(R.layout.activity_timer_screen)
        SystemBarInsets.apply(window, findViewById(R.id.timerScreenRoot))

        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        toolbar.title = getString(R.string.cow_feed_title)
        toolbar.setNavigationOnClickListener { finish() }
        toolbar.overflowIcon = getDrawable(R.drawable.ic_menu)?.mutate()?.apply {
            setTint(appColor(this@CowFeedActivity, R.color.sfl_cream))
        }
        listOf(
            R.string.overview_title to OverviewActivity::class.java,
            R.string.timeline_title to TimelineActivity::class.java,
            R.string.farm_tasks_title to FarmTasksActivity::class.java,
        ).forEach { (label, activity) ->
            toolbar.menu.add(label).setOnMenuItemClickListener {
                startActivity(Intent(this, activity))
                finish()
                true
            }
        }

        subtitle = findViewById(R.id.txtSubtitle)
        subtitle.setText(R.string.cow_feed_subtitle)
        container = findViewById(R.id.container)
        swipe = findViewById(R.id.swipe)
        swipe.setColorSchemeColors(
            getColor(R.color.sfl_chip_soon),
            getColor(R.color.sfl_chip_ready),
            getColor(R.color.sfl_chip_later),
        )
        swipe.setOnRefreshListener { refresh() }

        // The update button lives outside the scrolling list so it is always
        // reachable, whatever the table's height.
        val root = findViewById<LinearLayout>(R.id.timerScreenRoot)
        val update = layoutInflater.inflate(R.layout.view_feed_update, root, false)
        root.addView(update, 2)
        update.findViewById<TextView>(R.id.btnUpdate).apply {
            contentDescription = getString(R.string.cd_update_prices)
            setOnClickListener { refresh() }
        }

        NativeFont.apply(root)
        toolbar.post { NativeFont.apply(toolbar) }

        pending++
        MarketPrices.load(
            this,
            CowFeedCosts.marketKeys,
            onResult = { result -> runOnUiThread { onResult(result) } },
            onDone = { runOnUiThread { finishLoad() } },
        )
        pending++
        CowFeedBoosts.load(
            this,
            onResult = { result -> runOnUiThread { onBoosts(result) } },
            onDone = { runOnUiThread { finishLoad() } },
        )
        handler.post(ticker)
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (!DeveloperAccess.available(this)) finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putFloat(STATE_CHART_ZOOM, chartZoom)
        super.onSaveInstanceState(outState)
    }

    private fun refresh() {
        swipe.isRefreshing = true
        pending++
        MarketPrices.load(
            this,
            CowFeedCosts.marketKeys,
            onResult = { result -> runOnUiThread { onResult(result) } },
            onDone = { runOnUiThread { finishLoad() } },
        )
        pending++
        CowFeedBoosts.load(
            this,
            onResult = { result -> runOnUiThread { onBoosts(result) } },
            onDone = { runOnUiThread { finishLoad() } },
        )
    }

    /** One load finished; the spinner waits for all of them. */
    private fun finishLoad() {
        pending--
        if (pending <= 0) {
            pending = 0
            swipe.isRefreshing = false
        }
    }

    private fun onResult(result: MarketPrices.Result) {
        if (isDestroyed || isFinishing) return
        if (result.snapshot != null) snapshot = result.snapshot
        failure = if (result.refreshed) null else result.failure
        failureMessage = if (result.refreshed) null else result.message
        render()
        NativeFont.apply(container)
        updateSubtitle()

        // Only nag when there is nothing at all to show — a stale-but-full
        // table is not worth a toast.
        if (!result.refreshed && result.failure != null && snapshot == null) {
            Toast.makeText(this, failureText(result.failure, result.message), Toast.LENGTH_LONG).show()
        }
    }

    private fun failureText(failure: MarketPrices.Failure, message: String?): String = when (failure) {
        MarketPrices.Failure.NO_KEY -> getString(R.string.err_api_key_required)
        MarketPrices.Failure.BUSY -> getString(R.string.err_busy)
        MarketPrices.Failure.HTTP, MarketPrices.Failure.NETWORK ->
            getString(R.string.err_api_failed, message ?: "?")
    }

    private fun onBoosts(result: CowFeedBoosts.Result) {
        if (isDestroyed || isFinishing) return
        if (result.boosts != null) {
            boosts = result.boosts
            boostsSeen = true
        }
        boostsFailure = if (result.refreshed) null else result.failure
        boostsMessage = if (result.refreshed) null else result.message
        render()
        NativeFont.apply(container)
        updateSubtitle()

        // Same rule as prices: only nag when there is nothing at all to show.
        if (!result.refreshed && result.failure != null && result.boosts == null) {
            Toast.makeText(this, boostFailureText(result.failure, result.message), Toast.LENGTH_LONG).show()
        }
    }

    private fun boostFailureText(failure: CowFeedBoosts.Failure, message: String?): String = when (failure) {
        CowFeedBoosts.Failure.NO_KEY -> getString(R.string.err_api_key_required)
        CowFeedBoosts.Failure.NO_FARM -> getString(R.string.err_farm_id)
        CowFeedBoosts.Failure.BUSY -> getString(R.string.err_busy)
        CowFeedBoosts.Failure.HTTP, CowFeedBoosts.Failure.NETWORK ->
            getString(R.string.err_api_failed, message ?: "?")
    }

    private fun updateSubtitle() {
        val current = snapshot
        if (current == null || current.fetchedAt <= 0L) {
            subtitle.setText(R.string.cow_feed_subtitle)
            return
        }
        val age = System.currentTimeMillis() - current.fetchedAt
        val label = if (age < 15_000L) getString(R.string.just_now) else ago(age)
        subtitle.text = if (current.reportDate.isBlank()) {
            getString(R.string.refreshed_ago, label)
        } else {
            getString(R.string.cow_feed_report, label, current.reportDate)
        }
    }

    private fun ago(ageMs: Long): String {
        val minutes = ageMs / 60_000L
        return when {
            minutes < 1 -> getString(R.string.just_now)
            minutes < 60 -> "${minutes}m ago"
            else -> "${minutes / 60}h ${minutes % 60}m ago"
        }
    }

    // -------------------------------------------------------------- rendering

    private fun render() {
        container.removeAllViews()
        addBoostsPanel()
        val current = snapshot
        when {
            current == null -> addNotice(
                failure?.let { failureText(it, failureMessage) } ?: getString(R.string.cow_feed_empty),
            )

            current.prices.isEmpty() -> addNotice(getString(R.string.cow_feed_empty))
            else -> addTable(current)
        }
    }

    /** What the farm brings to the feeding table, one line per detected boost. */
    private fun addBoostsPanel() {
        val panel = layoutInflater.inflate(R.layout.view_feed_boosts, container, false)
        panel.findViewById<TextView>(R.id.txtSectionTitle).text =
            getString(R.string.cow_feed_boosts_title)
        val list = panel.findViewById<LinearLayout>(R.id.boostList)

        when {
            boosts.boosts.isNotEmpty() -> {
                boosts.boosts.forEach { list.addView(boostLine(boostText(it))) }
                list.addView(boostLine(getString(R.string.cow_feed_boosts_note)))
            }

            boostsSeen -> list.addView(boostLine(getString(R.string.cow_feed_boosts_none)))

            boostsFailure != null -> list.addView(
                boostLine(boostFailureText(boostsFailure!!, boostsMessage)),
            )

            else -> list.addView(boostLine(getString(R.string.cow_feed_boosts_pending)))
        }
        container.addView(panel)
    }

    private fun boostLine(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(getColor(R.color.sfl_ink))
        textSize = 12f
        setPadding(dp(2), dp(2), dp(2), dp(2))
    }

    private fun boostText(boost: FeedBoost): String = when {
        boost.freeFeed -> getString(R.string.cow_feed_boost_free, boost.label)

        boost.quantityMul != 1.0 && boost.xpMul != 1.0 -> getString(
            R.string.cow_feed_boost_both,
            boost.label,
            CowFeedCosts.formatMultiplier(boost.xpMul),
            CowFeedCosts.formatMultiplier(boost.quantityMul),
        )

        boost.quantityMul != 1.0 -> getString(
            R.string.cow_feed_boost_feed,
            boost.label,
            CowFeedCosts.formatMultiplier(boost.quantityMul),
        )

        else -> getString(
            R.string.cow_feed_boost_xp,
            boost.label,
            CowFeedCosts.formatMultiplier(boost.xpMul),
        )
    }

    private fun addTable(current: MarketPrices.Snapshot) {
        val panel = layoutInflater.inflate(R.layout.view_feed_table, container, false)
        panel.findViewById<TextView>(R.id.txtSectionTitle).text =
            getString(R.string.cow_feed_table_title)
        panel.findViewById<TextView>(R.id.txtFootnote).text = getString(R.string.cow_feed_legend)

        val table = panel.findViewById<LinearLayout>(R.id.table)
        val chart = panel.findViewById<ZoomChartView>(R.id.chartScroll)
        chart.onZoomChanged = { zoom -> chartZoom = zoom }
        chart.setZoom(chartZoom)
        table.addView(headerRow())
        for ((index, row) in CowFeedCosts.rows(current.prices, boosts).withIndex()) {
            when (index) {
                0 -> table.addView(dataRow(row, getString(R.string.cow_feed_row_unit), ""))
                1 -> table.addView(dataRow(row, getString(R.string.cow_feed_row_feeding), ""))
                else -> table.addView(dataRow(row, row.label, row.detail))
            }
        }
        container.addView(panel)
    }

    private fun headerRow(): LinearLayout = newRow().apply {
        addView(newCell(getString(R.string.cow_feed_col_level), "", LEVEL_WIDTH, Style.HEADER))
        for (option in CowFeedCosts.options) {
            addView(newCell(option.label, CowFeedCosts.recipeLabel(option), OPTION_WIDTH, Style.HEADER))
        }
    }

    private fun dataRow(row: CowFeedCosts.Row, label: String, detail: String): LinearLayout =
        newRow().apply {
            addView(newCell(label, detail, LEVEL_WIDTH, Style.LEVEL))
            for (cell in row.cells) {
                val style = when {
                    cell.cost == null -> Style.MISSING
                    row.minCost != null && cell.cost == row.minCost -> Style.CHEAP
                    else -> Style.CELL
                }
                val top = cell.cost?.let(CowFeedCosts::formatFlower) ?: "\u2014"
                val sub = when {
                    cell.cost == null -> getString(R.string.cow_feed_no_price)
                    cell.units <= 0.0 -> getString(R.string.cow_feed_free)
                    row.showUnits -> CowFeedCosts.unitsLabel(cell)
                    else -> ""
                }
                addView(newCell(top, sub, OPTION_WIDTH, style))
            }
        }

    private fun newRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT,
        )
    }

    /** How a cell is dressed: header and level chips, plain, cheapest, unpriced. */
    private enum class Style { HEADER, LEVEL, CELL, CHEAP, MISSING }

    private fun newCell(top: String, sub: String, widthDp: Int, style: Style): LinearLayout {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(widthDp), LinearLayout.LayoutParams.WRAP_CONTENT)
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(5), dp(6), dp(5))
        }
        val primary = TextView(this).apply {
            text = top
            textSize = 13f
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
        }
        val secondary = TextView(this).apply {
            text = sub
            textSize = 10f
            gravity = Gravity.CENTER
            maxLines = 2
            includeFontPadding = false
        }

        when (style) {
            Style.HEADER, Style.LEVEL -> {
                cell.setBackgroundResource(R.drawable.sfl_chip_default)
                primary.setTextColor(appColor(this, R.color.sfl_on_chip_default))
                primary.typeface = Typeface.DEFAULT_BOLD
                secondary.setTextColor(appColor(this, R.color.sfl_on_chip_default))
            }

            Style.CELL -> {
                cell.setBackgroundResource(R.drawable.bg_row)
                primary.setTextColor(appColor(this, R.color.sfl_ink))
                secondary.setTextColor(appColor(this, R.color.sfl_ink))
            }

            Style.CHEAP -> {
                applyPaletteBackground(cell, R.color.sfl_chip_ready, 4)
                primary.setTextColor(appColor(this, R.color.sfl_on_chip_ready))
                primary.typeface = Typeface.DEFAULT_BOLD
                secondary.setTextColor(appColor(this, R.color.sfl_on_chip_ready))
            }

            Style.MISSING -> {
                cell.setBackgroundResource(R.drawable.bg_row)
                primary.setTextColor(appColor(this, R.color.sfl_ink))
                primary.alpha = 0.5f
                secondary.setTextColor(appColor(this, R.color.sfl_ink))
                secondary.alpha = 0.5f
            }
        }

        cell.addView(primary)
        if (sub.isNotEmpty()) cell.addView(secondary)
        return cell
    }

    private fun addNotice(text: String) {
        val view = TextView(this).apply {
            this.text = text
            setTextColor(getColor(R.color.sfl_text_white))
            setShadowLayer(2f, 0f, 2f, getColor(R.color.sfl_page))
            textSize = 14f
            setPadding(dp(8), dp(24), dp(8), dp(24))
        }
        container.addView(view)
    }

    private companion object {
        const val STATE_CHART_ZOOM = "chartZoom"
        const val LEVEL_WIDTH = 76
        const val OPTION_WIDTH = 108
    }
}
