package com.ioniq.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class IoniqShapesTest {

    @Test
    fun singleItemGetsFullOuterCornersOnAllSides() {
        assertEquals(
            SegmentedRadii(topStart = 28, topEnd = 28, bottomEnd = 28, bottomStart = 28),
            segmentedCornerRadii(index = 0, count = 1)
        )
    }

    @Test
    fun twoItemStackGetsOuterTopAndOuterBottomWithTightInnerSeam() {
        assertEquals(
            SegmentedRadii(topStart = 28, topEnd = 28, bottomEnd = 8, bottomStart = 8),
            segmentedCornerRadii(index = 0, count = 2)
        )
        assertEquals(
            SegmentedRadii(topStart = 8, topEnd = 8, bottomEnd = 28, bottomStart = 28),
            segmentedCornerRadii(index = 1, count = 2)
        )
    }

    @Test
    fun threePlusItemsGiveMiddleItemsInnerCornersOnAllSides() {
        assertEquals(
            SegmentedRadii(topStart = 8, topEnd = 8, bottomEnd = 8, bottomStart = 8),
            segmentedCornerRadii(index = 1, count = 3)
        )
        assertEquals(
            SegmentedRadii(topStart = 8, topEnd = 8, bottomEnd = 28, bottomStart = 28),
            segmentedCornerRadii(index = 2, count = 3)
        )
    }
}
