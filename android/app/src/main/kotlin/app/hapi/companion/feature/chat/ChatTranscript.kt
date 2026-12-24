package app.hapi.companion.feature.chat

import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.hapi.companion.R
import app.hapi.companion.feature.chat.blocks.HistoryActionsRow
import app.hapi.companion.ui.components.rememberTextShare
import app.hapi.companion.feature.chat.share.ShareTurnSelection
import app.hapi.data.store.ChatHistoryPagingState
import app.hapi.protocol.chat.AggregatedAssistantMeta
import app.hapi.protocol.chat.CliOutputBlock
import app.hapi.companion.feature.sessions.isAsyncQuestion
import app.hapi.protocol.chat.isAskUserQuestionToolName
import app.hapi.protocol.chat.isRequestUserInputToolName
import app.hapi.protocol.chat.ToolCallBlock
import app.hapi.protocol.chat.ToolGroupBlock
import app.hapi.protocol.chat.UserTextBlock
import app.hapi.protocol.chat.VisibleChatBlock
import app.hapi.protocol.chat.threadKey
import app.hapi.protocol.chat.visibleBlockRole
import app.hapi.protocol.wire.SessionReadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext

private data class TranscriptItem(val block: VisibleChatBlock) {
    val id: String get() = block.stableId
}

// Interactive tools stay outside tool groups. Only live request IDs can
// designate a reply row, even when an old snapshot still looks actionable.
internal fun ChatUiState.replyRow(): Int? {
    if (!header.active || pendingReplyIds.isEmpty()) return null
    var question: Int? = null
    for (i in blocks.indices.reversed()) {
        val tool = (blocks[i] as? ToolCallBlock)?.tool ?: continue
        val permission = tool.permission ?: continue
        if (permission.status != "pending" || permission.id !in pendingReplyIds ||
            permission.id in permissionOverrides) continue
        // A blocked command can still report thinking.
        val input = isAskUserQuestionToolName(tool.name) || isRequestUserInputToolName(tool.name) ||
            tool.name in setOf("ExitPlanMode", "exit_plan_mode", "CursorCreatePlan", "cursor_create_plan")
        if (!input) return i
        if (question == null && (!header.thinking || isAsyncQuestion(permission.id))) question = i
    }
    return question
}

/** Positive-order keys preserve the TOP reading anchor, including tall rows
 * whose bottom is still streaming. No prepend invokes scrollToItem. */
@Composable
internal fun ChatTranscript(
    state: ChatUiState,
    paging: ChatHistoryPagingState,
    jumpToken: Long,
    jumpingLatest: Boolean,
    onViewport: (Boolean) -> Unit,
    onLayout: (Long, Boolean) -> Unit,
    onLoadOlder: () -> Unit,
    onJumpToLatest: () -> Unit,
    foreground: Boolean = true,
    onTailDisplayed: (Long?, SessionReadState?) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    readingState: TranscriptReadingState = rememberTranscriptReadingState(state.sessionId),
    messageAggregates: Map<String, AggregatedAssistantMeta> = emptyMap(),
    onShowMessageInfo: (VisibleChatBlock) -> Unit = {},
    onShareTurn: (VisibleChatBlock) -> Unit = {},
) {
    val rowState = rememberSaveableStateHolder()
    val stateKeys = remember(state.sessionId) { mutableSetOf<String>() }
    val rows = remember(state.blocks) { state.blocks.map(::TranscriptItem) }
    val responseFooters = remember(state.blocks, messageAggregates) {
        buildResponseFooters(state.blocks, messageAggregates)
    }
    val shareText = rememberTextShare()
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    // Restore intent with LazyListState, otherwise the first tail effect
    // overwrites a saved history position on navigation/activity recreation.
    var followsTail by readingState::followsTail
    var consumedJumpToken by rememberSaveable(state.sessionId) { mutableLongStateOf(0) }
    var correctingTail by remember(state.sessionId) { mutableStateOf(false) }
    var renderedHistoryVersion by remember(state.sessionId) { mutableLongStateOf(-1) }
    var renderedMessagesVersion by remember(state.sessionId) { mutableLongStateOf(-1) }
    val currentRows by rememberUpdatedState(rows)
    val rowIDs = remember(rows) { rows.mapTo(mutableSetOf()) { it.id } }
    val currentIDs by rememberUpdatedState(rowIDs)
    val currentState by rememberUpdatedState(state)
    var bypassedReply by rememberSaveable(state.sessionId) { mutableStateOf<String?>(null) }
    val target = remember(state.blocks, state.pendingReplyIds, state.permissionOverrides,
        state.header.active, state.header.thinking) { state.replyRow() }
    val replyRow by rememberUpdatedState(target?.takeUnless { rows[it].id == bypassedReply })
    val currentJumpToken by rememberUpdatedState(jumpToken)
    val reportViewport by rememberUpdatedState(onViewport)
    val reportLayout by rememberUpdatedState(onLayout)
    val reportTail by rememberUpdatedState(onTailDisplayed)
    val isForeground by rememberUpdatedState(foreground)
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val view = androidx.compose.ui.platform.LocalView.current

    LaunchedEffect(state.sessionId, listState) {
        var lastVersion = -1L
        var lastDisplayedRevision: Long? = null
        var readerWasScrolling = false
        var previousIDs = emptySet<String>()
        var previousVisibleHeight = 0
        var lastFollowing: Boolean? = null
        snapshotFlow {
            val info = listState.layoutInfo
            val current = currentRows
            val height = info.viewportEndOffset - info.viewportStartOffset
            // Wait until visible keys occupy their NEW indices. A same-size
            // bounded-window replacement is not identified by count alone.
            val matches = info.totalItemsCount == current.size &&
                info.visibleItemsInfo.all { item -> current.getOrNull(item.index)?.id == item.key }
            LayoutReport(
                version = currentState.historyVersion,
                readRevision = currentState.readThroughRevision.takeIf { isForeground &&
                    !currentState.isSyncingTail && currentState.warning == null && !currentState.requiresLatestReset },
                matches = matches && renderedHistoryVersion == currentState.historyVersion &&
                    renderedMessagesVersion == currentState.messagesVersion &&
                    height > 0 && (current.isEmpty() || info.visibleItemsInfo.isNotEmpty()),
                atBottom = !listState.canScrollForward,
                scrolling = listState.isScrollInProgress,
                ownScroll = correctingTail,
                following = followsTail,
                ids = currentIDs,
                visibleHeight = info.visibleItemsInfo.sumOf { it.size },
            )
        }.collect { report ->
            if (report.readRevision == null || !report.following || !report.atBottom || report.scrolling) {
                lastDisplayedRevision = null
            }
            if (!report.matches) return@collect
            if (report.scrolling && !report.ownScroll) {
                readerWasScrolling = true
                followsTail = false
            } else if (!report.scrolling && readerWasScrolling) {
                followsTail = report.atBottom
                readerWasScrolling = false
            }
            if (followsTail != lastFollowing) {
                lastFollowing = followsTail
                reportViewport(followsTail)
            }
            if (report.readRevision != null && followsTail && report.atBottom && !report.scrolling &&
                report.readRevision != lastDisplayedRevision) {
                lastDisplayedRevision = report.readRevision
                reportTail(report.readRevision, currentState.renderedReadState)
            }
            if (report.version != lastVersion) {
                val progress = report.ids.any { it !in previousIDs } ||
                    (report.ids == previousIDs && report.visibleHeight > previousVisibleHeight + 1)
                lastVersion = report.version
                reportLayout(report.version, progress)
            }
            previousIDs = report.ids
            previousVisibleHeight = report.visibleHeight
        }
    }

    LaunchedEffect(isDragged) {
        if (isDragged) {
            followsTail = false
            // Publish history mode at gesture start, before a live update can
            // use tail-mode trimming while the reader is moving away.
        }
    }
    LaunchedEffect(state.sessionId, jumpToken) {
        if (jumpToken > 0 && jumpToken != consumedJumpToken) followsTail = true
        // Tokens are scoped to the ViewModel; it may restart at zero after
        // process recreation. Rebase without treating zero as a jump.
        consumedJumpToken = jumpToken
    }

    // layoutInfo changes on every scroll frame. Reading it in composition
    // invalidates the ENTIRE transcript, even while browsing old messages.
    // Observe tail geometry in an effect instead; drop geometry observation
    // altogether while not following. collectLatest cancels our correction
    // immediately when a reader takes over the scroll.
    LaunchedEffect(state.sessionId, listState, owner, view) {
        snapshotFlow {
            if (!isForeground || !followsTail || isDragged) null else {
                val info = listState.layoutInfo
                val lastIndex = currentRows.lastIndex
                TailLayout(
                    lastIndex = lastIndex,
                    reply = replyRow,
                    itemCount = info.totalItemsCount,
                    viewportHeight = info.viewportSize.height,
                    lastHeight = info.visibleItemsInfo.lastOrNull()?.takeIf { it.index == lastIndex }?.size,
                    canScrollForward = listState.canScrollForward,
                    messagesVersion = currentState.messagesVersion,
                    jumpToken = currentJumpToken,
                )
            }
        }.collectLatest { tail ->
            if (tail == null || tail.lastIndex < 0 || tail.viewportHeight == 0 ||
                tail.itemCount != tail.lastIndex + 1 ||
                (tail.reply == null && !tail.canScrollForward && tail.lastHeight != null)) return@collectLatest
            // Geometry notifications can arrive during placement. Queue the
            // correction outside that pass; scrollToItem forces remeasurement.
            withContext(Dispatchers.Main) {
                // onStop can beat the next recomposition. Never force a lazy
                // list remeasure on a hidden window or on obsolete tail data.
                if (!isForeground || !view.isAttachedToWindow ||
                    !owner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ||
                    !followsTail || isDragged || currentRows.lastIndex != tail.lastIndex ||
                    replyRow != tail.reply || currentState.messagesVersion != tail.messagesVersion) return@withContext
                correctingTail = true
                try {
                    // The offset clamps to the end even for a multi-screen last message.
                    // Use the same scroll owner for both destinations. Answering
                    // restores live following; a manual drag always takes priority.
                    if (tail.reply != null) {
                        if (listState.firstVisibleItemIndex != tail.reply || listState.firstVisibleItemScrollOffset != 0) {
                            listState.scrollToItem(tail.reply)
                        }
                    } else {
                        listState.scrollToItem(tail.lastIndex, Int.MAX_VALUE)
                    }
                } finally {
                    correctingTail = false
                }
            }
        }
    }
    LaunchedEffect(rows) {
        val live = rows.mapTo(mutableSetOf()) { it.id }
        // Inspectors own their state; only retained transcript rows need leases here.
        val retained = live
        (stateKeys - retained).forEach(rowState::removeState)
        stateKeys.retainAll(retained)
        stateKeys.addAll(retained)
    }

    // A 200-message page can move the previous key outside LazyColumn's
    // nearby-key cache. Use the actual reading position at commit, not the
    // position when the request left. Do not interrupt an ongoing drag.
    val density = LocalDensity.current
    SideEffect {
        if (renderedHistoryVersion >= 0 && renderedHistoryVersion != state.historyVersion &&
            !followsTail && !listState.isScrollInProgress) {
            val first = listState.firstVisibleItemIndex
            val anchor = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == first }
            if (anchor != null && rows.getOrNull(first)?.id != anchor.key) {
                val index = rows.indexOfFirst { it.id == anchor.key }
                if (index > 0) {
                    // The former first message gains a neighbour. Keep its text
                    // fixed even if that changes its role-based leading gap.
                    val gapDelta = if (first != 0) 0 else with(density) {
                        val block = rows[index].block
                        transcriptRowGap(block, rows[index - 1].block).roundToPx() -
                            transcriptRowGap(block, null).roundToPx()
                    }
                    listState.requestScrollToItem(index, gapDelta - anchor.offset)
                }
            }
        }
    }

    Box(modifier.fillMaxSize()) {
        HistoryPull(
            list = listState,
            phase = paging.phase,
            enabled = foreground && state.hasMore && !state.isSyncingTail && !jumpingLatest,
            onLoad = {
                followsTail = false
                onLoadOlder()
            },
        ) { contentModifier ->
            LazyColumn(
                state = listState,
                modifier = contentModifier.fillMaxSize().testTag("chat-transcript").layout { measurable, constraints ->
                    // A same-key page can still resize rows. Reading the version
                    // here forces a measure/placement pass even for a hidden-only
                    // page; acknowledging composition alone is too early.
                    val version = state.historyVersion
                    val messagesVersion = state.messagesVersion
                    val placeable = measurable.measure(constraints)
                    layout(placeable.width, placeable.height) {
                        placeable.place(0, 0)
                        renderedHistoryVersion = version
                        renderedMessagesVersion = messagesVersion
                    }
                },
                contentPadding = PaddingValues(vertical = 10.dp),
                verticalArrangement = Arrangement.Bottom,
            ) {
                itemsIndexed(rows, key = { _, row -> row.id }, contentType = { _, row -> row.block.contentKind }) { index, row ->
                    rowState.SaveableStateProvider(row.id) {
                        val gap = transcriptRowGap(row.block, rows.getOrNull(index - 1)?.block)
                        val rowModifier = Modifier
                            .padding(top = gap)
                            .testTag("chat-row-" + row.id)
                        app.hapi.companion.ui.theme.ReadingColumn(modifier = rowModifier) {
                            // History actions ride under EVERY top-level row, not
                            // just text blocks: the latest completed boundary can
                            // head an assistant run with a tool group, reasoning,
                            // generated image, codex review, or cli output (web
                            // renders MessageActions on every message regardless
                            // of block kind). Sidechain children (ChatHost) never
                            // pass through here.
                            val historyRole = visibleBlockRole(row.block)
                            Column(
                                horizontalAlignment =
                                    if (historyRole == "user") Alignment.End else Alignment.Start,
                            ) {
                                ChatBlockCard(block = row.block, basePath = state.basePath, processSteps = state.processSteps[row.id])
                                val shareable = remember(row.block) {
                                    ShareTurnSelection.canAnchorShareTurn(row.block)
                                }
                                // One copy / share / details / time row closes each
                                // agent response, under its last block (web card join).
                                responseFooters[row.id]?.let { footer ->
                                    ResponseActions(
                                        footer,
                                        onShowDetails = onShowMessageInfo,
                                        // Resolved on tap: the turn may still be streaming.
                                        onShare = { turnShareText(currentState.blocks, row.id)?.let(shareText) },
                                        // The image share sits beside the text share; only for
                                        // blocks that can anchor a question-and-answer turn.
                                        onShareImage = if (shareable) ({ onShareTurn(row.block) }) else null,
                                    )
                                }
                                // Fork / rewind ride under every top-level row.
                                // Only user-role rows consume the local id
                                // (fork-at-message / rewind native points);
                                // assistant gating keys off the block key alone.
                                HistoryActionsRow(
                                    role = historyRole,
                                    localId = when (val block = row.block) {
                                        is UserTextBlock -> block.localId
                                        is CliOutputBlock -> block.localId
                                        else -> null
                                    },
                                    blockKey = row.block.threadKey,
                                    modifier =
                                        if (historyRole == "user") Modifier.padding(end = 4.dp) else Modifier,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (!followsTail || state.requiresLatestReset || jumpingLatest) {
            Surface(
                shape = androidx.compose.foundation.shape.CircleShape,
                tonalElevation = 4.dp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
            ) {
                TextButton(
                    onClick = {
                        bypassedReply = target?.let { rows[it].id }
                        onJumpToLatest()
                    }, enabled = !jumpingLatest,
                    modifier = Modifier.testTag("chat-latest"),
                ) {
                    if (jumpingLatest) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.chat_back_to_latest))
                }
            }
        }
    }
}

private data class LayoutReport(
    val version: Long,
    val readRevision: Long?,
    val matches: Boolean,
    val atBottom: Boolean,
    val scrolling: Boolean,
    val ownScroll: Boolean,
    val following: Boolean,
    val ids: Set<String>,
    val visibleHeight: Int,
)

private data class TailLayout(
    val reply: Int?,
    val lastIndex: Int,
    val itemCount: Int,
    val viewportHeight: Int,
    val lastHeight: Int?,
    val canScrollForward: Boolean,
    val messagesVersion: Long,
    val jumpToken: Long,
)

/** Presentation-only rhythm (iOS `TranscriptRowRole`); independent of grouping and IDs. */
internal enum class TranscriptRowRole { User, Tool, Content }

internal val VisibleChatBlock.rowRole: TranscriptRowRole
    get() = when (this) {
        is UserTextBlock -> TranscriptRowRole.User
        is ToolCallBlock, is ToolGroupBlock -> TranscriptRowRole.Tool
        else -> TranscriptRowRole.Content
    }

/**
 * Gap above a transcript row: tight between consecutive tools or user
 * prompts, generous around a user turn, 12dp otherwise (and after history).
 */
internal fun transcriptRowGap(block: VisibleChatBlock, previous: VisibleChatBlock?): Dp {
    val role = block.rowRole
    val before = previous?.rowRole ?: return 12.dp
    return when {
        role == TranscriptRowRole.User -> if (before == TranscriptRowRole.User) 8.dp else 24.dp
        before == TranscriptRowRole.User -> 16.dp
        role == TranscriptRowRole.Tool && before == TranscriptRowRole.Tool -> 8.dp
        else -> 12.dp
    }
}
