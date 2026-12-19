package app.openfriday.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/*
 * Friday's own buttons and switch. Screens import these in place of Material's, e.g.
 * `import app.openfriday.ui.common.GlossyButton as Button`, so every screen gets the same glossy look.
 */

private val Pill = RoundedCornerShape(50)

/** Main action: a vivid blue pill with a top sheen and a bright edge, like the colour tiles. */
@Composable
fun GlossyButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = Pill,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
    color: Color = TileColors.Blue,
    content: @Composable RowScope.() -> Unit,
) {
    val base = colors?.containerColor?.takeIf { it != Color.Unspecified && it.alpha > 0f } ?: color
    Surface(
        onClick = onClick, enabled = enabled, shape = shape, color = Color.Transparent, contentColor = Color.White,
        shadowElevation = if (enabled) 4.dp else 0.dp,
        border = BorderStroke(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.05f)))),
        modifier = modifier.defaultMinSize(minHeight = 48.dp).alpha(if (enabled) 1f else 0.45f),
    ) {
        Box(Modifier.clip(shape).background(Brush.verticalGradient(listOf(base.lift(0.22f), base, base.dim(0.18f)))), contentAlignment = Alignment.Center) {
            Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.22f), 0.5f to Color.Transparent)))
            ButtonRow(contentPadding, content)
        }
    }
}

/** Secondary action: frosted glass with a light edge, tinted by the screen. */
@Composable
fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = Pill,
    colors: ButtonColors? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val dark = MaterialTheme.colorScheme.isDark()
    val fg = colors?.contentColor?.takeIf { it != Color.Unspecified } ?: if (dark) Color.White else Color(0xFF14213D)
    Surface(
        onClick = onClick, enabled = enabled, shape = shape, contentColor = fg,
        color = if (dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.92f),
        border = border ?: BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.22f) else Color(0x22111827)),
        shadowElevation = if (dark) 0.dp else 2.dp,
        modifier = modifier.defaultMinSize(minHeight = 48.dp).alpha(if (enabled) 1f else 0.45f),
    ) { Box(contentAlignment = Alignment.Center) { ButtonRow(contentPadding, content) } }
}

@Composable
private fun ButtonRow(padding: PaddingValues, content: @Composable RowScope.() -> Unit) {
    ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)) {
        Row(Modifier.padding(padding), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically, content = content)
    }
}

/** A switch that reads on colour tiles as well as on glass: white thumb, blue (on) or translucent (off) track. */
@Composable
fun GlossySwitch(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    // Friday's own switch: a glossy pill track with a white knob that slides across.
    val onTile = LocalContentColor.current == Color.White
    val dark = MaterialTheme.colorScheme.isDark()
    val x by androidx.compose.animation.core.animateDpAsState(if (checked) 22.dp else 2.dp, label = "knob")
    val track: Brush = when {
        checked && onTile -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.38f)))
        checked -> Brush.verticalGradient(listOf(TileColors.Blue.lift(0.25f), TileColors.Blue, TileColors.Blue.dim(0.12f)))
        onTile || dark -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.16f), Color.White.copy(alpha = 0.10f)))
        else -> Brush.verticalGradient(listOf(Color(0x24111827), Color(0x18111827)))
    }
    Box(
        modifier.size(width = 52.dp, height = 32.dp).alpha(if (enabled) 1f else 0.45f).clip(Pill).background(track)
            .then(if (onCheckedChange != null) Modifier.toggleable(value = checked, enabled = enabled, role = androidx.compose.ui.semantics.Role.Switch, onValueChange = onCheckedChange) else Modifier),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.18f), 0.5f to Color.Transparent)))
        Surface(shape = androidx.compose.foundation.shape.CircleShape, color = Color.White, shadowElevation = 3.dp,
            modifier = Modifier.offset(x = x).size(28.dp)) {}
    }
}

/** Round glossy add button, used in place of Material's square FAB. */
@Composable
fun GlossyFab(onClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    GlossyButton(onClick = onClick, modifier = modifier.size(60.dp), shape = androidx.compose.foundation.shape.CircleShape, contentPadding = PaddingValues(0.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(LocalContentColor provides Color.White) { content() }
    }
}

/** Glossy pill with an icon and a label, used in place of Material's extended FAB. */
@Composable
fun GlossyExtendedFab(onClick: () -> Unit, modifier: Modifier = Modifier, expanded: Boolean = true, icon: @Composable () -> Unit, text: @Composable () -> Unit) {
    GlossyButton(onClick = onClick, modifier = modifier.height(58.dp), contentPadding = PaddingValues(start = 18.dp, end = 22.dp)) {
        icon()
        if (expanded) { androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 8.dp)); text() }
    }
}


/** Choice chip: glossy blue when picked, frosted glass otherwise. Used in place of Material's FilterChip. */
@Composable
fun GlossyFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val dark = MaterialTheme.colorScheme.isDark()
    val base = TileColors.Blue
    Surface(
        onClick = onClick, enabled = enabled, shape = Pill, color = Color.Transparent,
        contentColor = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, if (selected) Color.White.copy(alpha = 0.30f) else if (dark) Color.White.copy(alpha = 0.14f) else Color(0x1A111827)),
        modifier = modifier.padding(end = 6.dp, top = 4.dp, bottom = 4.dp).height(38.dp).alpha(if (enabled) 1f else 0.5f),
    ) {
        Row(
            Modifier.background(if (selected) Brush.verticalGradient(listOf(base.lift(0.2f), base, base.dim(0.15f))) else Brush.verticalGradient(listOf(glass(dark), glass(dark))))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
        ) {
            if (leadingIcon != null) { leadingIcon(); androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 6.dp)) }
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)) { label() }
        }
    }
}

/** Action or suggestion chip on frosted glass. Used in place of Material's AssistChip and SuggestionChip. */
@Composable
fun GlassChip(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
    shape: Shape = Pill,
) {
    val dark = MaterialTheme.colorScheme.isDark()
    Surface(
        onClick = onClick, enabled = enabled, shape = shape,
        color = if (dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.16f) else Color(0x1A111827)),
        modifier = modifier.padding(end = 6.dp, top = 4.dp, bottom = 4.dp).height(38.dp),
    ) {
        Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            if (leadingIcon != null) { leadingIcon(); androidx.compose.foundation.layout.Spacer(Modifier.padding(start = 6.dp)) }
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium)) { label() }
        }
    }
}

/** Text action as a small soft pill in the accent colour, used in place of Material's TextButton. */
@Composable
fun PillTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors? = null,
    contentPadding: PaddingValues? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val onTile = LocalContentColor.current == Color.White
    val accent = colors?.contentColor?.takeIf { it != Color.Unspecified } ?: if (onTile) Color.White else if (MaterialTheme.colorScheme.isDark()) Color(0xFF8FB2FF) else Color(0xFF2F6BF0)
    if (contentPadding == PaddingValues(0.dp)) {
        // Used as an inline link inside a row: just the text, no pill.
        Surface(onClick = onClick, enabled = enabled, color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface, modifier = modifier) {
            Row(verticalAlignment = Alignment.CenterVertically, content = content)
        }
        return
    }
    Surface(
        onClick = onClick, enabled = enabled, shape = Pill, contentColor = accent,
        color = accent.copy(alpha = if (onTile) 0.22f else 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.22f)),
        modifier = modifier.padding(horizontal = 2.dp).defaultMinSize(minHeight = 38.dp).alpha(if (enabled) 1f else 0.45f),
    ) {
        Box(contentAlignment = Alignment.Center) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)) {
                Row(Modifier.padding(contentPadding ?: PaddingValues(horizontal = 16.dp, vertical = 8.dp)), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically, content = content)
            }
        }
    }
}

/** Glossy radio dot, used in place of Material's RadioButton. */
@Composable
fun GlossyRadio(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val dark = MaterialTheme.colorScheme.isDark()
    Box(
        modifier.size(40.dp).then(if (onClick != null) Modifier.clip(androidx.compose.foundation.shape.CircleShape).clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(22.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(if (selected) Brush.verticalGradient(listOf(TileColors.Blue.lift(0.25f), TileColors.Blue)) else Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent)))
                .then(Modifier.border(2.dp, if (selected) Color.White.copy(alpha = 0.4f) else if (dark) Color.White.copy(alpha = 0.45f) else Color(0x55111827), androidx.compose.foundation.shape.CircleShape)),
            contentAlignment = Alignment.Center,
        ) { if (selected) Box(Modifier.size(9.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color.White)) }
    }
}

/** Rounded frosted text field, used in place of Material's OutlinedTextField. */
@Composable
fun GlassField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: androidx.compose.ui.text.TextStyle = androidx.compose.material3.LocalTextStyle.current,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    prefix: (@Composable () -> Unit)? = null,
    suffix: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: androidx.compose.ui.text.input.VisualTransformation = androidx.compose.ui.text.input.VisualTransformation.None,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    keyboardActions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
) {
    val dark = MaterialTheme.colorScheme.isDark()
    val fill = if (dark) Color.White.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.92f)
    androidx.compose.material3.OutlinedTextField(
        value, onValueChange, modifier, enabled, readOnly, textStyle, label, placeholder, leadingIcon, trailingIcon, prefix, suffix, supportingText,
        isError, visualTransformation, keyboardOptions, keyboardActions, singleLine, maxLines, minLines,
        shape = RoundedCornerShape(18.dp),
        colors = androidx.compose.material3.OutlinedTextFieldDefaults.colors(
            focusedContainerColor = fill, unfocusedContainerColor = fill, disabledContainerColor = fill.copy(alpha = fill.alpha * 0.5f),
            unfocusedBorderColor = if (dark) Color.White.copy(alpha = 0.16f) else Color(0x22111827),
            focusedBorderColor = TileColors.Blue,
        ),
    )
}

/** Marks content that already sits on a frosted card, so list rows inside it stay plain rather than becoming cards. */
val LocalOnCard = androidx.compose.runtime.compositionLocalOf { false }

/** List row: a frosted card of its own when on the backdrop, a plain row inside a card. Used in place of Material's ListItem. */
@Composable
fun GlassListItem(
    headlineContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    overlineContent: (@Composable () -> Unit)? = null,
    supportingContent: (@Composable () -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
    colors: androidx.compose.material3.ListItemColors? = null,
    tonalElevation: androidx.compose.ui.unit.Dp = 0.dp,
    shadowElevation: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val clear = androidx.compose.material3.ListItemDefaults.colors(containerColor = Color.Transparent)
    if (LocalOnCard.current) {
        androidx.compose.material3.ListItem(headlineContent, modifier, overlineContent, supportingContent, leadingContent, trailingContent, colors ?: clear)
        return
    }
    val dark = MaterialTheme.colorScheme.isDark()
    Surface(
        shape = RoundedCornerShape(22.dp), color = glass(dark),
        border = BorderStroke(1.dp, if (dark) Color.White.copy(alpha = 0.10f) else Color(0x14111827)),
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
    ) {
        androidx.compose.material3.ListItem(headlineContent, modifier, overlineContent, supportingContent, leadingContent, trailingContent, clear)
    }
}

/** Snackbars as dark frosted pills, so they don't flash light grey over the dark screens. */
@Composable
fun FridaySnackbarHost(state: androidx.compose.material3.SnackbarHostState) {
    // Sits above the floating tab bar on tab screens.
    androidx.compose.material3.SnackbarHost(state, Modifier.padding(bottom = LocalBarInset.current)) { data ->
        androidx.compose.material3.Snackbar(
            data, Modifier.padding(horizontal = 16.dp, vertical = 8.dp), shape = RoundedCornerShape(20.dp),
            containerColor = Color(0xF01B2433), contentColor = Color.White, actionColor = Color(0xFF8FB2FF),
        )
    }
}
