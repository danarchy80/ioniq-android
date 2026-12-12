package com.ioniq.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp

data class SegmentedRadii(
    val topStart: Int,
    val topEnd: Int,
    val bottomEnd: Int,
    val bottomStart: Int
)

fun segmentedCornerRadii(
    index: Int,
    count: Int,
    outerDp: Int = 28,
    innerDp: Int = 8
): SegmentedRadii {
    if (count <= 1) return SegmentedRadii(outerDp, outerDp, outerDp, outerDp)
    val clamped = index.coerceIn(0, count - 1)
    return when (clamped) {
        0 -> SegmentedRadii(topStart = outerDp, topEnd = outerDp, bottomEnd = innerDp, bottomStart = innerDp)
        count - 1 -> SegmentedRadii(topStart = innerDp, topEnd = innerDp, bottomEnd = outerDp, bottomStart = outerDp)
        else -> SegmentedRadii(innerDp, innerDp, innerDp, innerDp)
    }
}

@Composable
fun segmentedItemShape(
    index: Int,
    count: Int,
    outerDp: Int = 28,
    innerDp: Int = 8
): RoundedCornerShape = remember(index, count, outerDp, innerDp) {
    val r = segmentedCornerRadii(index, count, outerDp, innerDp)
    RoundedCornerShape(
        topStart = r.topStart.dp,
        topEnd = r.topEnd.dp,
        bottomEnd = r.bottomEnd.dp,
        bottomStart = r.bottomStart.dp
    )
}

val IoniqExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp)
)
