package com.ioniq.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ioniq.ui.theme.JetBrainsMono
import com.ioniq.ui.theme.segmentedItemShape
import kotlin.math.cos
import kotlin.math.sin

// ─────────────────── IoniqCard ───────────────────
// M3 tonal surface card: surfaceContainer fill, outlineVariant border.

@Composable
fun IoniqCard(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    cornerSize: Dp = 24.dp,
    shape: Shape = RoundedCornerShape(cornerSize),
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
            .padding(contentPadding),
        content = content
    )
}

// ─────────────────── Status pill (M3 chip) ───────────────────

@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    pulsing: Boolean = false
) {
    val animatedColor by animateColorAsState(
        color,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "pillColor"
    )
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(animatedColor.copy(alpha = 0.14f))
            .border(1.dp, animatedColor.copy(alpha = 0.38f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(12.dp),
                tint = animatedColor
            )
            Spacer(Modifier.width(5.dp))
        } else {
            val alpha = if (pulsing) {
                val t = rememberInfiniteTransition(label = "pill")
                val a by t.animateFloat(
                    initialValue = 0.35f, targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
                    label = "alpha"
                )
                a
            } else 1f
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(animatedColor.copy(alpha = alpha))
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = animatedColor
        )
    }
}

// ─────────────────── Section header ───────────────────

@Composable
fun SectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(4.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            title.uppercase(),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = ChipLabel,
            letterSpacing = 2.sp,
            modifier = Modifier.weight(1f)
        )
        trailing?.invoke()
    }
}

// ─────────────────── Metric tile ───────────────────

@Composable
fun MetricTile(
    label: String,
    value: String,
    unit: String = "",
    tint: Color,
    modifier: Modifier = Modifier,
    fraction: Float? = null
) {
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val fillFraction by animateFloatAsState(
        targetValue = (fraction ?: 0.35f).coerceIn(0.02f, 1f),
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "metricBar"
    )
    val animatedTint by animateColorAsState(
        targetValue = tint,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "metricTint"
    )
    IoniqCard(
        modifier = modifier,
        contentPadding = PaddingValues(14.dp),
        cornerSize = 20.dp
    ) {
        Column {
            Text(
                label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = ChipLabel,
                letterSpacing = 1.5.sp
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    value,
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = ChipValue
                )
                if (unit.isNotEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        unit,
                        style = MaterialTheme.typography.labelSmall,
                        color = ChipNeutral,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(trackColor)
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fillFraction)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(animatedTint)
                )
            }
        }
    }
}

// ─────────────────── SOC ring gauge ───────────────────

@Composable
fun SocRing(
    soc: Float?,
    ringColor: Color,
    modifier: Modifier = Modifier,
    size: Int = 200,
    showCenterLabel: Boolean = true,
    centerContent: (@Composable () -> Unit)? = null
) {
    val fraction by animateFloatAsState(
        targetValue = ((soc ?: 0f) / 100f).coerceIn(0f, 1f),
        animationSpec = MaterialTheme.motionScheme.slowSpatialSpec(),
        label = "socArc"
    )
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    Box(modifier = modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = size * 0.065f
            val r = (this.size.minDimension - stroke) / 2f
            val center = Offset(this.size.width / 2f, this.size.height / 2f)
            // Track
            drawCircle(
                color = trackColor,
                radius = r,
                center = center,
                style = Stroke(width = stroke)
            )
            // Glow underlay
            drawArc(
                color = ringColor.copy(alpha = 0.22f),
                startAngle = -90f,
                sweepAngle = 360f * fraction,
                useCenter = false,
                topLeft = Offset(center.x - r, center.y - r),
                size = androidx.compose.ui.geometry.Size(r * 2f, r * 2f),
                style = Stroke(width = stroke + 14f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            )
            // Progress arc
            drawArc(
                color = ringColor,
                startAngle = -90f,
                sweepAngle = 360f * fraction,
                useCenter = false,
                topLeft = Offset(center.x - r, center.y - r),
                size = androidx.compose.ui.geometry.Size(r * 2f, r * 2f),
                style = Stroke(width = stroke, cap = androidx.compose.ui.graphics.StrokeCap.Round)
            )
        }
        if (centerContent != null) {
            centerContent()
        } else if (showCenterLabel) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    "${(soc?.toInt() ?: 0)}%",
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold,
                    fontSize = (size * 0.22f).sp,
                    color = ringColor
                )
                Text(
                    "STATE OF CHARGE",
                    style = MaterialTheme.typography.labelSmall,
                    color = ChipLabel,
                    letterSpacing = 2.sp
                )
            }
        }
    }
}

// ─────────────────── Cell balance bar ───────────────────

@Composable
fun CellBalanceBar(
    minMv: Int?,
    maxMv: Int?,
    modifier: Modifier = Modifier,
    segments: Int = 32
) {
    Row(
        modifier = modifier.fillMaxWidth().height(10.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val lo = minMv ?: 0
        val hi = maxMv ?: 0
        for (i in 0 until segments) {
            val t = if (segments <= 1) 0f else i / (segments - 1f)
            val mv = if (minMv != null && maxMv != null) {
                (lo + (hi - lo) * t).toInt()
            } else null
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .clip(RoundedCornerShape(2.dp))
                    .background(cellColor(mv).copy(alpha = if (mv == null) 0.25f else 1f))
            )
        }
    }
}

// ─────────────────── Radar scan visualizer ───────────────────

@Composable
fun RadarSweep(
    modifier: Modifier = Modifier,
    size: Int = 220,
    active: Boolean = true
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant
    val beamColor = MaterialTheme.colorScheme.primary
    val angle = if (active) {
        val transition = rememberInfiniteTransition(label = "radar")
        val animated by transition.animateFloat(
            initialValue = 0f, targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing)),
            label = "sweep"
        )
        animated
    } else 0f
    // Blip positions (angle°, radius fraction)
    val blips = listOf(35f to 0.62f, 140f to 0.45f, 250f to 0.75f, 310f to 0.35f)

    Box(modifier = modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = Offset(this.size.width / 2f, this.size.height / 2f)
            val rMax = this.size.minDimension / 2f - 4f

            // Concentric rings
            for (f in listOf(1f, 0.66f, 0.33f)) {
                drawCircle(
                    color = gridColor.copy(alpha = 0.9f),
                    radius = rMax * f,
                    center = c,
                    style = Stroke(width = 1.5f)
                )
            }
            // Cross hairs
            drawLine(gridColor.copy(alpha = 0.6f), Offset(c.x - rMax, c.y), Offset(c.x + rMax, c.y), 1f)
            drawLine(gridColor.copy(alpha = 0.6f), Offset(c.x, c.y - rMax), Offset(c.x, c.y + rMax), 1f)

            if (active) {
                // Rotating sweep beam
                rotate(degrees = angle, pivot = c) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            0.0f to beamColor.copy(alpha = 0.0f),
                            0.85f to beamColor.copy(alpha = 0.0f),
                            1.0f to beamColor.copy(alpha = 0.55f)
                        ),
                        startAngle = -60f,
                        sweepAngle = 60f,
                        useCenter = true
                    )
                    drawLine(
                        color = beamColor.copy(alpha = 0.9f),
                        start = c,
                        end = Offset(c.x + rMax, c.y),
                        strokeWidth = 2.5f
                    )
                }

                // Detected blips
                blips.forEach { (aDeg, rFrac) ->
                    val rad = Math.toRadians(aDeg.toDouble()).toFloat()
                    val p = Offset(c.x + rMax * rFrac * cos(rad), c.y + rMax * rFrac * sin(rad))
                    drawCircle(beamColor.copy(alpha = 0.35f), radius = 10f, center = p)
                    drawCircle(beamColor, radius = 4f, center = p)
                }
            }
            // Hub
            drawCircle(beamColor.copy(alpha = if (active) 0.25f else 0.15f), radius = 14f, center = c)
            drawCircle(beamColor.copy(alpha = if (active) 1f else 0.55f), radius = 6f, center = c)
        }
    }
}

// ─────────────────── Energy progress row ───────────────────

@Composable
fun EnergyRow(
    label: String,
    value: String,
    tint: Color,
    fraction: Float
) {
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val fillFraction by animateFloatAsState(
        targetValue = fraction.coerceIn(0.02f, 1f),
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "energyRow"
    )
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = ChipLabel, letterSpacing = 1.5.sp)
            Text(
                value,
                fontFamily = JetBrainsMono,
                fontWeight = FontWeight.SemiBold,
                fontSize = 16.sp,
                color = ChipValue
            )
        }
        Spacer(Modifier.height(6.dp))
        Box(
            Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(trackColor)
        ) {
            Box(
                Modifier
                    .fillMaxWidth(fillFraction)
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(tint)
            )
        }
    }
}

// ─────────────────── Tire tile (TPMS) ───────────────────

@Composable
fun TireTile(
    label: String,
    psi: Float?,
    temp: Float?,
    modifier: Modifier = Modifier
) {
    MetricTile(
        label = if (temp != null) "$label · ${"%.0f".format(temp)}°C" else label,
        value = psi?.let { "%.1f".format(it) } ?: "—",
        unit = "psi",
        tint = when {
            psi == null -> ChipNeutral
            psi < 30f || psi > 42f -> ChipBad
            psi < 32f -> ChipWarn
            else -> ChipGood
        },
        modifier = modifier,
        fraction = psi?.let { ((it - 25f) / 20f).coerceIn(0f, 1f) }
    )
}

// ─────────────────── Cell heatmap ───────────────────

@Composable
fun CellHeatmap(
    cells: List<Int>,
    modifier: Modifier = Modifier,
    columns: Int = 12
) {
    if (cells.isEmpty()) return
    val minMv = cells.min()
    val maxMv = cells.max()
    val minIdx = cells.indexOf(minMv)
    val maxIdx = cells.indexOf(maxMv)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        cells.chunked(columns).forEachIndexed { rowIdx, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEachIndexed { colIdx, mv ->
                    val idx = rowIdx * columns + colIdx
                    val ring = when (idx) {
                        minIdx -> ChipBad
                        maxIdx -> ChipAccent
                        else -> null
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(16.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(cellColor(mv).copy(alpha = 0.85f))
                            .then(
                                if (ring != null) Modifier.border(1.5.dp, ring, RoundedCornerShape(3.dp))
                                else Modifier
                            )
                    )
                }
                repeat(columns - row.size) {
                    Box(Modifier.weight(1f).height(16.dp))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                "WEAKEST #${minIdx + 1} · ${minMv} mV",
                style = MaterialTheme.typography.labelSmall, color = ChipBad
            )
            Text(
                "STRONGEST #${maxIdx + 1} · ${maxMv} mV",
                style = MaterialTheme.typography.labelSmall, color = ChipAccent
            )
        }
    }
}

// ─────────────────── Icon button pill (header gear) ───────────────────

@Composable
fun IconPillButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
            .size(40.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = ChipValue,
            modifier = Modifier.size(20.dp)
        )
    }
}

// ────────────────────────────────────────────────────────────
// M3 Expressive shared primitives (consumed by Tasks 4, 5, 6)
// ────────────────────────────────────────────────────────────

enum class ExpressiveBadgeShape { SOFT_BURST, COOKIE_9, SUNNY, PILL }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveShapeBadge(
    icon: ImageVector,
    tint: Color,
    badgeShape: ExpressiveBadgeShape = ExpressiveBadgeShape.COOKIE_9,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier
) {
    val polygon = when (badgeShape) {
        ExpressiveBadgeShape.SOFT_BURST -> MaterialShapes.SoftBurst
        ExpressiveBadgeShape.COOKIE_9 -> MaterialShapes.Cookie9Sided
        ExpressiveBadgeShape.SUNNY -> MaterialShapes.Sunny
        ExpressiveBadgeShape.PILL -> MaterialShapes.Pill
    }
    val shape = polygon.toShape()
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(tint.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.48f)
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveLoadingState(
    message: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        ContainedLoadingIndicator(
            modifier = Modifier.size(56.dp),
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            indicatorColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = ChipLabel
        )
    }
}

@Composable
fun SegmentedCardItem(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = segmentedItemShape(index = index, count = count)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(contentPadding),
        content = content
    )
}

@Composable
fun <T> ExpressiveConnectedToggleRow(
    options: List<T>,
    selected: T,
    labelFor: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val interactionSources = remember(options) {
        List(options.size) { MutableInteractionSource() }
    }
    ButtonGroup(
        overflowIndicator = {},
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
    ) {
        options.forEachIndexed { index, option ->
            val interactionSource = interactionSources[index]
            customItem(
                buttonGroupContent = {
                    val shapes = if (options.size == 1) {
                        ToggleButtonDefaults.shapesFor(ToggleButtonDefaults.size)
                    } else when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    }
                    ToggleButton(
                        checked = option == selected,
                        onCheckedChange = { onSelect(option) },
                        enabled = enabled,
                        shapes = shapes,
                        interactionSource = interactionSource,
                        modifier = Modifier
                            .weight(1f)
                            .animateWidth(interactionSource)
                    ) {
                        Text(
                            text = labelFor(option),
                            maxLines = 1,
                            fontWeight = if (option == selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                },
                menuContent = {}
            )
        }
    }
}

@Composable
fun ExpressiveActionPair(
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String,
    onSecondary: () -> Unit,
    modifier: Modifier = Modifier,
    primaryIcon: ImageVector? = null,
    secondaryIcon: ImageVector? = null,
    enabled: Boolean = true
) {
    val primaryInteraction = remember { MutableInteractionSource() }
    val secondaryInteraction = remember { MutableInteractionSource() }
    ButtonGroup(
        overflowIndicator = {},
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        customItem(
            buttonGroupContent = {
                FilledTonalButton(
                    onClick = onPrimary,
                    enabled = enabled,
                    shapes = ButtonDefaults.shapes(),
                    interactionSource = primaryInteraction,
                    modifier = Modifier
                        .weight(1f)
                        .animateWidth(primaryInteraction)
                ) {
                    if (primaryIcon != null) {
                        Icon(primaryIcon, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(primaryLabel, maxLines = 1)
                }
            },
            menuContent = {}
        )
        customItem(
            buttonGroupContent = {
                OutlinedButton(
                    onClick = onSecondary,
                    enabled = enabled,
                    shapes = ButtonDefaults.shapes(),
                    interactionSource = secondaryInteraction,
                    modifier = Modifier
                        .weight(1f)
                        .animateWidth(secondaryInteraction)
                ) {
                    if (secondaryIcon != null) {
                        Icon(secondaryIcon, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(secondaryLabel, maxLines = 1)
                }
            },
            menuContent = {}
        )
    }
}
