package app.hapi.companion.feature.chat.preview

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviewAndroidTest {
    // Device ICU rejects unmatched closing braces that the JVM accepts.
    @Test fun markerCompilesAndOpensOnAndroid() {
        val input = """visualize{"path":"/tmp/example.html"}"""
        assertEquals("/tmp/example.html", previewParts(input).single().page?.path)
    }
}
