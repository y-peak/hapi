package app.hapi.companion.feature.chat

import app.hapi.protocol.chat.NormalizedMessage
import app.hapi.protocol.chat.normalizeDecryptedMessage
import app.hapi.protocol.window.MessageStatus
import app.hapi.protocol.window.MessageWindowState
import app.hapi.protocol.window.WindowMessage

internal class QueuedPreview(val text: String, val attachmentNames: List<String>)

internal fun queuedPreview(row: WindowMessage): QueuedPreview {
    val normalized = normalizeDecryptedMessage(row.wire) as? NormalizedMessage.User
        ?: return QueuedPreview("", emptyList())
    return QueuedPreview(
        text = normalized.text.trim(),
        attachmentNames = normalized.attachments?.map { it.filename } ?: emptyList(),
    )
}

internal fun buildQueuedRows(
    window: MessageWindowState,
    opPending: Boolean,
    thinking: Boolean,
): List<QueuedRowUi> {
    val queued = window.messages.filter { it.isQueuedForInvocation }
    // Web `sortQueuedMessages`: immediate first (submission order), then
    // scheduled by fire time.
    val sorted = queued.sortedWith(
        compareBy<WindowMessage> { it.wire.scheduledAt != null }
            .thenBy { it.wire.scheduledAt ?: it.createdAt },
    )
    return sorted.map { row ->
        val preview = queuedPreview(row)
        val hasServerEcho = row.localId == null || row.id != row.localId
        val canAct = hasServerEcho && !opPending
        QueuedRowUi(
            id = row.id,
            localId = row.localId,
            text = preview.text,
            attachmentNames = preview.attachmentNames,
            scheduledAt = row.wire.scheduledAt,
            canAct = canAct,
            canSteer = canAct && thinking && row.wire.scheduledAt == null
                && row.status != MessageStatus.Indeterminate,
            indeterminate = row.status == MessageStatus.Indeterminate,
            receipt = when {
                row.wire.scheduledAt != null -> null
                row.status == MessageStatus.Indeterminate -> DeliveryReceipt(DeliveryStage.Unconfirmed)
                row.isOptimistic && row.status == MessageStatus.Sending -> DeliveryReceipt(DeliveryStage.Sending)
                else -> DeliveryReceipt(DeliveryStage.Hub)
            },
        )
    }
}
