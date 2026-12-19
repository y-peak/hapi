package app.hapi.companion.feature.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThinkingDotsTest {
    @Test fun highlightsMoveLeftToRight() {
        repeat(3) { i ->
            val phase = .30f + i * .19f
            assertEquals(i, (0..2).maxBy { dotLight(phase, it) })
        }
    }

    @Test fun loopIsContinuous() {
        repeat(3) { i ->
            assertEquals(dotLight(0f, i), dotLight(1f, i), .001f)
            for (frame in 0..100) assertTrue(dotLight(frame / 100f, i) in 0f..1f)
        }
    }
}
