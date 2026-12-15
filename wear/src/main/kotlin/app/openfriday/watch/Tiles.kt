package app.openfriday.watch

import androidx.concurrent.futures.SuspendToFutureAdapter
import androidx.wear.protolayout.ActionBuilders
import androidx.wear.protolayout.ColorBuilders.argb
import androidx.wear.protolayout.DimensionBuilders.dp
import androidx.wear.protolayout.DimensionBuilders.expand
import androidx.wear.protolayout.DimensionBuilders.sp
import androidx.wear.protolayout.LayoutElementBuilders
import androidx.wear.protolayout.ModifiersBuilders
import androidx.wear.protolayout.ResourceBuilders
import androidx.wear.protolayout.TimelineBuilders
import androidx.wear.tiles.RequestBuilders
import androidx.wear.tiles.TileBuilders
import androidx.wear.tiles.TileService
import app.openfriday.wearproto.WatchSummary
import app.openfriday.wearproto.compactRupees
import com.google.common.util.concurrent.ListenableFuture

private const val RES_VERSION = "1"
private const val WHITE = 0xFFFFFFFF.toInt()
private const val GREY = 0xFFB0BEC5.toInt()
private const val GREEN = 0xFF81C784.toInt()
private const val RED = 0xFFE57373.toInt()
private const val ACCENT = 0xFF80DEEA.toInt()

private fun text(t: String, size: Float, color: Int = WHITE, bold: Boolean = false): LayoutElementBuilders.LayoutElement =
    LayoutElementBuilders.Text.Builder()
        .setText(t)
        .setMaxLines(1)
        .setFontStyle(
            LayoutElementBuilders.FontStyle.Builder()
                .setSize(sp(size))
                .setColor(argb(color))
                .setWeight(if (bold) LayoutElementBuilders.FONT_WEIGHT_BOLD else LayoutElementBuilders.FONT_WEIGHT_NORMAL)
                .build(),
        ).build()

private fun spacer(h: Float) = LayoutElementBuilders.Spacer.Builder().setHeight(dp(h)).build()

private fun openApp(packageName: String, screen: String) = ModifiersBuilders.Modifiers.Builder()
    .setClickable(
        ModifiersBuilders.Clickable.Builder()
            .setId("open_$screen")
            .setOnClick(
                ActionBuilders.LaunchAction.Builder()
                    .setAndroidActivity(
                        ActionBuilders.AndroidActivity.Builder()
                            .setPackageName(packageName)
                            .setClassName(MainActivity::class.java.name)
                            .addKeyToExtraMapping(MainActivity.EXTRA_SCREEN, ActionBuilders.AndroidStringExtra.Builder().setValue(screen).build())
                            .build(),
                    ).build(),
            ).build(),
    ).build()

private fun tile(root: LayoutElementBuilders.LayoutElement): TileBuilders.Tile =
    TileBuilders.Tile.Builder()
        .setResourcesVersion(RES_VERSION)
        .setFreshnessIntervalMillis(30 * 60_000L)
        .setTileTimeline(TimelineBuilders.Timeline.fromLayoutElement(root))
        .build()

private fun centred(modifiers: ModifiersBuilders.Modifiers, vararg items: LayoutElementBuilders.LayoutElement): LayoutElementBuilders.LayoutElement {
    val col = LayoutElementBuilders.Column.Builder().setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
    items.forEach { col.addContent(it) }
    return LayoutElementBuilders.Box.Builder()
        .setWidth(expand()).setHeight(expand())
        .setHorizontalAlignment(LayoutElementBuilders.HORIZONTAL_ALIGN_CENTER)
        .setVerticalAlignment(LayoutElementBuilders.VERTICAL_ALIGN_CENTER)
        .setModifiers(modifiers)
        .addContent(col.build())
        .build()
}

abstract class SummaryTileService : TileService() {
    abstract fun layout(s: WatchSummary?): LayoutElementBuilders.LayoutElement

    override fun onTileRequest(requestParams: RequestBuilders.TileRequest): ListenableFuture<TileBuilders.Tile> =
        SuspendToFutureAdapter.launchFuture { tile(layout(SummaryStore.load(this@SummaryTileService))) }

    @Deprecated("Kept for older tile renderers")
    override fun onTileResourcesRequest(requestParams: RequestBuilders.ResourcesRequest): ListenableFuture<ResourceBuilders.Resources> =
        SuspendToFutureAdapter.launchFuture { ResourceBuilders.Resources.Builder().setVersion(RES_VERSION).build() }
}

/** Spent today, budget left, steps and the next bill. Tap to add an expense. */
class TodayTileService : SummaryTileService() {
    override fun layout(s: WatchSummary?): LayoutElementBuilders.LayoutElement {
        val open = openApp(packageName, "add")
        if (s == null) return centred(open, text("Openfriday", 16f, bold = true), spacer(4f), text("Open the phone app to sync", 12f, GREY))
        val hide = s.hideAmounts
        val left = s.budgetLeftPaise
        return centred(
            open,
            text("Spent today", 12f, GREY),
            text(compactRupees(s.spentTodayPaise, hide), 26f, bold = true),
            spacer(2f),
            text(if (left != null) "${compactRupees(left, hide)} left this month" else "${compactRupees(s.monthSpentPaise, hide)} this month", 13f, if (left != null && left < 0) RED else WHITE),
            spacer(6f),
            text(s.steps?.let { "%,d / %,d steps".format(it, s.stepsGoal) } ?: "Steps: no data", 13f, ACCENT),
            s.nextBillName?.let { text("Next: ${it.take(14)}" + (s.nextBillPaise?.let { p -> " " + compactRupees(p, hide) } ?: ""), 12f, GREY) } ?: spacer(0f),
            spacer(6f),
            text("+ Add expense", 13f, ACCENT, bold = true),
        )
    }
}

/** Net worth and today's change. */
class PortfolioTileService : SummaryTileService() {
    override fun layout(s: WatchSummary?): LayoutElementBuilders.LayoutElement {
        val open = openApp(packageName, "home")
        val nw = s?.netWorthPaise ?: return centred(open, text("Net worth", 14f, GREY), text("Add holdings on the phone", 12f, GREY))
        val change = s.netWorthDayChangePaise ?: 0
        return centred(
            open,
            text("Net worth", 13f, GREY),
            text(compactRupees(nw, s.hideAmounts), 28f, bold = true),
            spacer(4f),
            text((if (change >= 0) "▲ " else "▼ ") + compactRupees(kotlin.math.abs(change), s.hideAmounts) + " today", 14f, if (change >= 0) GREEN else RED),
        )
    }
}
