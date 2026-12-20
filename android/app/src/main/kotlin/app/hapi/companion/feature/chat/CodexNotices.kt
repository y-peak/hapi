package app.hapi.companion.feature.chat

import app.hapi.protocol.chat.AgentEvent
import app.hapi.protocol.chat.AgentEventBlock
import app.hapi.protocol.chat.VisibleChatBlock
import app.hapi.protocol.wire.SessionSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonPrimitive

// Summary updates are confirmed by the Hub. The detail cache also contains
// optimistic picker writes, which can be rolled back after a failed request.
internal fun Flow<SessionSummary?>.codexModelChanges(): Flow<String> = flow {
    var previous: String? = null
    collect { summary ->
        val next = summary?.takeIf { it.active && it.metadata?.flavor == "codex" }
            ?.model?.takeIf { it.isNotBlank() }
        val old = previous
        previous = next
        if (old != null && next != null && old != next) emit("模型已切换 · $old → $next")
    }
}

internal fun AgentEvent.codexNoticeKind(): String? =
    if (this is AgentEvent.Message) (raw["customType"] as? JsonPrimitive)?.content else null

internal fun List<VisibleChatBlock>.containsModelNotice(message: String, since: Long) =
    takeLast(16).filterIsInstance<AgentEventBlock>().any { block ->
        block.createdAt >= since && block.event.codexNoticeKind() == "peak-codex-model" &&
            (block.event as? AgentEvent.Message)?.message == message
    }
