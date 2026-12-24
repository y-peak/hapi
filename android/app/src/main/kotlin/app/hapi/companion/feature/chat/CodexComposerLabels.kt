package app.hapi.companion.feature.chat

import app.hapi.protocol.wire.CodexModelSummary

data class CodexComposerLabel(val name: String, val effort: String?, val fast: Boolean)

/** One per HubGraph. Only the caption is cached, never the options used for model changes. */
class CodexComposerLabels {
    private data class Entry(val id: String?, val row: CodexModelSummary?, val display: CodexComposerLabel)
    private val recent = LinkedHashMap<String, Entry>(64, 0.75f, true)

    @Synchronized
    internal fun resolve(
        sessionId: String,
        model: String?,
        effort: String?,
        tier: String?,
        hasDetail: Boolean,
        models: List<CodexModelSummary>?,
    ): CodexComposerLabel {
        val id = model?.trim()?.takeIf { it.isNotEmpty() }
        val previous = recent[sessionId]?.takeIf { it.id.equals(id, ignoreCase = true) }
        val row = if (models == null) previous?.row else SessionConfigSections.activeCodexModel(id, models)
        val name = if (id == null) "默认模型" else row?.displayName?.takeIf { it.isNotBlank() } ?: initialName(id)
        // Summaries carry the effort but omit serviceTier. A loaded detail can explicitly clear it.
        val fast = if (!hasDetail && previous != null) previous.display.fast else {
            val supported = row?.let { SessionConfigSections.advertisesFastTier(id, listOf(it)) } ?: (models == null)
            supported && SessionConfigSections.isFastServiceTier(tier ?: row?.defaultServiceTier)
        }
        val display = CodexComposerLabel(name, effort, fast)
        if (hasDetail || models != null) {
            recent[sessionId] = Entry(id, row, display)
            if (recent.size > 64) recent.remove(recent.keys.first())
        }
        return display
    }

    private fun initialName(id: String): String {
        if (!id.startsWith("gpt-")) return id
        val base = "GPT-" + id.removePrefix("gpt-")
        val suffix = base.substringAfterLast('-')
        return when (suffix) {
            "astra", "sol", "luna" -> base.dropLast(suffix.length) + suffix.replaceFirstChar { it.uppercase() }
            "terra" -> base.substringBeforeLast('-') + " Terra"
            "codex" -> base.dropLast(5) + "Codex"
            else -> base
        }
    }
}
