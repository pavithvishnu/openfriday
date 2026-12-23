package app.openfriday.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Category
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.LocalGasStation
import androidx.compose.material.icons.outlined.LocalGroceryStore
import androidx.compose.material.icons.outlined.MedicalServices
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.TrendingUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.openfriday.core.db.TransactionRow
import app.openfriday.parsing.Money
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** True when "Hide amounts" is on: every amount shows as ₹•••. */
val LocalHideAmounts = compositionLocalOf { false }

@Composable
fun money(paise: Long, showPaise: Boolean = false): String =
    if (LocalHideAmounts.current) "₹•••" else Money.formatInr(paise, showPaise)

private val zone get() = ZoneId.systemDefault()
val dayFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)
val dateTimeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)
val timeFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH)
fun Long.format(f: DateTimeFormatter): String = f.format(Instant.ofEpochMilli(this).atZone(zone))
fun Long.localDate() = Instant.ofEpochMilli(this).atZone(zone).toLocalDate()

fun iconFor(name: String?): ImageVector = when (name) {
    "restaurant" -> Icons.Outlined.Restaurant
    "local_grocery_store" -> Icons.Outlined.LocalGroceryStore
    "directions_car" -> Icons.Outlined.DirectionsCar
    "local_gas_station" -> Icons.Outlined.LocalGasStation
    "shopping_bag" -> Icons.Outlined.ShoppingBag
    "receipt_long" -> Icons.Outlined.ReceiptLong
    "home" -> Icons.Outlined.Home
    "account_balance" -> Icons.Outlined.AccountBalance
    "medical_services" -> Icons.Outlined.MedicalServices
    "movie" -> Icons.Outlined.Movie
    "flight" -> Icons.Outlined.Flight
    "school" -> Icons.Outlined.School
    "trending_up" -> Icons.Outlined.TrendingUp
    "swap_horiz" -> Icons.Outlined.SwapHoriz
    "payments" -> Icons.Outlined.Payments
    "label" -> Icons.Outlined.Label
    else -> Icons.Outlined.Category
}

@Composable
fun CategoryBadge(icon: String?, colour: Long?, size: Int = 40) {
    val c = Color(colour ?: 0xFFBDBDBD)
    Box(
        // Solid enough to see on the light theme too.
        Modifier.size(size.dp).clip(CircleShape).background(lerp(c, Color.Black, 0.18f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(iconFor(icon), contentDescription = null, tint = Color.White, modifier = Modifier.size((size * 0.55).dp))
    }
}

@Composable
fun SectionCard(
    title: String? = null,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth().let { if (onClick != null) it.clickable(onClick = onClick) else it },
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = app.openfriday.ui.common.glass(MaterialTheme.colorScheme.onSurface.red > 0.5f)),
        border = androidx.compose.foundation.BorderStroke(1.dp, if (MaterialTheme.colorScheme.onSurface.red > 0.5f) androidx.compose.ui.graphics.Color.White.copy(alpha = 0.10f) else androidx.compose.ui.graphics.Color(0x14111827)),
    ) {
        Column(Modifier.padding(20.dp)) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                Spacer(Modifier.height(8.dp))
            }
            content()
        }
    }
}

@Composable
fun TransactionItem(row: TransactionRow, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CategoryBadge(row.categoryIcon, row.categoryColour)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                row.merchantName ?: row.note ?: row.upiId ?: if (row.direction == "DEBIT") "Payment" else "Money received",
                style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val sub = listOfNotNull(row.categoryName, row.accountName ?: row.last4?.let { "••$it" }, row.occurredAt.format(timeFormat))
                .joinToString(" · ")
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        val credit = row.direction == "CREDIT"
        Text(
            (if (credit && !row.isTransfer) "+" else "") + money(row.amountPaise, showPaise = true),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            color = when {
                row.isTransfer -> MaterialTheme.colorScheme.onSurfaceVariant
                credit -> Color(0xFF2E7D32)
                else -> MaterialTheme.colorScheme.onSurface
            },
        )
    }
}

@Composable
fun BudgetBar(label: String, spentPaise: Long, limitPaise: Long, colour: Long? = null) {
    val fraction = if (limitPaise > 0) (spentPaise.toFloat() / limitPaise) else 0f
    val over = fraction >= 1f
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text("${money(spentPaise)} / ${money(limitPaise)}", style = MaterialTheme.typography.bodySmall,
                color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { fraction.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
            color = when {
                over -> MaterialTheme.colorScheme.error
                fraction >= 0.8f -> Color(0xFFF9A825)
                colour != null -> Color(colour)
                else -> MaterialTheme.colorScheme.primary
            },
            strokeCap = StrokeCap.Round,
            drawStopIndicator = {},
        )
    }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    // A soft frosted card with a glossy icon, instead of bare grey text.
    Tile(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(TileColors.Purple, TileColors.Blue))),
                contentAlignment = Alignment.Center,
            ) { androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Outlined.Lightbulb, null, Modifier.size(22.dp), tint = androidx.compose.ui.graphics.Color.White) }
            androidx.compose.foundation.layout.Spacer(Modifier.width(14.dp))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        }
    }
}
