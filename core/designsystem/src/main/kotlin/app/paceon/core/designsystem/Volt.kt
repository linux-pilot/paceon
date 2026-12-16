package app.paceon.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A card's soft corners with one tight corner: marks a highlighted card. */
val HighlightShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomEnd = 24.dp, bottomStart = 8.dp)

enum class TileStyle { PLAIN, ACCENT, HIGHLIGHT }

@Composable
private fun TileStyle.container(): Color = when (this) {
    TileStyle.PLAIN -> MaterialTheme.colorScheme.surfaceContainer
    TileStyle.ACCENT -> MaterialTheme.colorScheme.primaryContainer
    TileStyle.HIGHLIGHT -> MaterialTheme.colorScheme.tertiaryContainer
}

/** The rounded surface everything sits on: 24 dp corners on the container colour. */
@Composable
fun PaceonCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(24.dp),
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val inner: @Composable () -> Unit = { Column(Modifier.padding(contentPadding), content = content) }
    if (onClick != null) {
        Surface(onClick = onClick, modifier = modifier, shape = shape, color = color, content = inner)
    } else {
        Surface(modifier = modifier, shape = shape, color = color, content = inner)
    }
}

/** A number with its unit set smaller beside it, e.g. "24.6 km". */
@Composable
fun BigValue(value: String, unit: String?, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier, unitColor: Color = Color.Unspecified) {
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Text(value, style = style, maxLines = 1)
        if (!unit.isNullOrEmpty()) {
            Text(
                unit,
                Modifier.padding(start = 4.dp, bottom = (style.fontSize.value * 0.12f).dp),
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = DisplayFont, fontWeight = FontWeight.Bold),
                color = unitColor,
                maxLines = 1,
            )
        }
    }
}

/** One statistic on a tile: small label above a big Space Grotesk value. */
@Composable
fun StatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    unit: String? = null,
    style: TileStyle = TileStyle.PLAIN,
    large: Boolean = false,
) {
    val plain = style == TileStyle.PLAIN
    val muted = if (plain) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified
    Surface(
        modifier.semantics(mergeDescendants = true) {},
        shape = if (style == TileStyle.PLAIN) RoundedCornerShape(24.dp) else HighlightShape,
        color = style.container(),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BigValue(
                value,
                unit,
                if (large) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium,
                unitColor = muted,
            )
        }
    }
}

/** A tilted pill for a win: a record, a total. Decorative tilt only; it reads as plain text. */
@Composable
fun Sticker(
    text: String,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.primaryContainer,
    content: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    tilt: Float = -4f,
) {
    Surface(modifier.rotate(tilt), shape = CircleShape, color = container, contentColor = content) {
        Text(text, Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** Upper-case caption over a group. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(LocalConfiguration.current.locales[0]),
        modifier,
        style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 1.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Segmented choice in a rounded track: the chosen option is a filled pill. */
@Composable
fun <T> PillTabs(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(modifier, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(4.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { option ->
                val on = option == selected
                Box(
                    Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(CircleShape)
                        .background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .selectable(selected = on, role = Role.Tab, onClick = { onSelect(option) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label(option),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** A round icon button on a filled circle; 48 dp to keep the touch target. */
@Composable
fun CircleIconButton(
    painter: Painter,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: Color = MaterialTheme.colorScheme.onSurface,
    size: Dp = 48.dp,
    enabled: Boolean = true,
) {
    Surface(onClick = onClick, modifier = modifier.size(size), enabled = enabled, shape = CircleShape, color = container, contentColor = content) {
        Box(contentAlignment = Alignment.Center) { Icon(painter, contentDescription, Modifier.size(22.dp)) }
    }
}

/** The main call to action: a tall accent pill. */
@Composable
fun AccentButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    height: Dp = 56.dp,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Button(
        onClick = onClick,
        modifier = modifier.height(height),
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
        contentPadding = PaddingValues(horizontal = 24.dp),
    ) {
        Text(text, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        trailing?.let {
            Row(Modifier.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically, content = it)
        }
    }
}

/** A tab's top bar: a big lower-case title (the look's voice) and round action buttons. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LargeTitleBar(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = {
            Text(
                title.lowercase(LocalConfiguration.current.locales[0]),
                style = MaterialTheme.typography.headlineLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        actions = {
            Row(Modifier.padding(end = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = actions)
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
    )
}

/** A titled group of settings or fields on a rounded card. */
@Composable
fun CardSection(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    PaceonCard(modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionLabel(title)
            content()
        }
    }
}
