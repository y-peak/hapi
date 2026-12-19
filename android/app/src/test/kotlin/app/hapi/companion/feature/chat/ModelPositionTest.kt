package app.hapi.companion.feature.chat

import androidx.compose.ui.unit.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ModelPositionTest {
    @Test fun alignsToCardNotModelLabel() {
        val card = IntRect(16, 702, 362, 792)
        val pos = ModelPosition(card, 10, 40)
        val size = IntSize(284, 112)
        val anchor = IntRect(160, 743, 282, 791)
        val result = pos.calculatePosition(anchor, IntSize(378, 820), LayoutDirection.Ltr, size)
        assertEquals(78, result.x)
        assertEquals(692, result.y + size.height)
    }

    @Test fun keyboardAttachmentsAndExpandedModelListStayAboveComposer() {
        for (top in listOf(310, 440, 700)) for (height in listOf(112, 250)) {
            val card = IntRect(12, top, 348, 792)
            val pos = ModelPosition(card, 10, 40)
            val result = pos.calculatePosition(IntRect.Zero, IntSize(360, 820), LayoutDirection.Ltr, IntSize(284, height))
            assertTrue(result.y >= 40)
            assertEquals(top - 10, result.y + height)
            assertEquals(348, result.x + 284)
        }
    }
}
