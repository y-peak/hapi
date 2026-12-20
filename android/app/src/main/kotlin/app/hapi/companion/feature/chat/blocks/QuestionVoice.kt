package app.hapi.companion.feature.chat.blocks

import androidx.compose.runtime.staticCompositionLocalOf

/** A take stays bound to the original request and page, even when focus moves. */
internal class QuestionVoice {
    private val fields = mutableMapOf<String, (String) -> Unit>()
    var focused: String? = null
        private set

    fun register(key: String, insert: (String) -> Unit) {
        fields[key] = insert
    }

    fun unregister(key: String) {
        fields.remove(key)
        focus(key, false)
    }

    fun focus(key: String, active: Boolean) {
        if (active) focused = key else if (focused == key) focused = null
    }

    fun insert(key: String, text: String): Boolean {
        val field = fields[key] ?: return false
        field(text)
        return true
    }
}

internal class QuestionMic(val fields: QuestionVoice, val available: Boolean, val start: (String) -> Unit)
internal val LocalQuestionMic = staticCompositionLocalOf<QuestionMic?> { null }
