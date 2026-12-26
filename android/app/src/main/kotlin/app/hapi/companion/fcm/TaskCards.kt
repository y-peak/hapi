package app.hapi.companion.fcm

import android.animation.ValueAnimator
import android.app.PendingIntent
import android.content.Context
import android.widget.RemoteViews
import app.hapi.companion.R

/** System UI owns animation, so a waveform never triggers another notification or poll. */
internal object TaskCards {
    private data class Badge(val ink: Int, val background: Int, val symbol: Int)

    private fun badge(status: SyncStatus) = when (status) {
        SyncStatus.Running -> Badge(R.color.task_sky, R.drawable.task_sky, R.drawable.task_wave_1)
        SyncStatus.Reply -> Badge(R.color.task_iris, R.drawable.task_iris, R.drawable.ic_sym_chat_bubble)
        SyncStatus.Delayed -> Badge(R.color.task_amber, R.drawable.task_amber, R.drawable.ic_sym_refresh)
        SyncStatus.Approval -> Badge(R.color.task_amber, R.drawable.task_amber, R.drawable.ic_peak_shield)
        SyncStatus.Done -> Badge(R.color.task_mint, R.drawable.task_mint, R.drawable.ic_sym_check_circle)
        else -> Badge(R.color.task_gray, R.drawable.task_gray, R.drawable.ic_sym_refresh)
    }

    fun title(context: Context, line: SyncLine) = line.title.lineSequence().first().trim().take(100)
        .ifBlank { context.getString(R.string.peak_task_untitled) }

    fun single(context: Context, line: SyncLine, row: Boolean = false): RemoteViews {
        val style = badge(line.status)
        val ink = context.getColor(style.ink)
        val icon = if (line.status == SyncStatus.Running && ValueAnimator.areAnimatorsEnabled()) {
            RemoteViews(context.packageName, R.layout.peak_task_wave)
        } else {
            RemoteViews(context.packageName, R.layout.peak_task_icon).apply {
                setImageViewResource(R.id.task_symbol, style.symbol)
                setInt(R.id.task_symbol, "setColorFilter", ink)
            }
        }
        return RemoteViews(context.packageName, if (row) R.layout.peak_task_row else R.layout.peak_task_card).apply {
            setTextViewText(R.id.task_title, title(context, line))
            setTextViewText(R.id.task_state, context.getString(line.status.label))
            setTextColor(R.id.task_state, ink)
            setInt(R.id.task_badge, "setBackgroundResource", style.background)
            removeAllViews(R.id.task_icon)
            addView(R.id.task_icon, icon)
        }
    }

    fun summary(context: Context, lines: List<SyncLine>): String {
        val pending = lines.count { it.status == SyncStatus.Approval || it.status == SyncStatus.Reply }
        val running = lines.count { it.status == SyncStatus.Running }
        val other = lines.size - pending - running
        if (other == lines.size) return context.getString(lines.first().status.label)
        val text = context.getString(R.string.peak_task_summary, pending, running)
        return if (other == 0) text else text + " · " + context.getString(R.string.peak_task_other, other)
    }

    fun expanded(context: Context, lines: List<SyncLine>, open: (String) -> PendingIntent): RemoteViews {
        val visible = lines.sortedBy { it.status.ordinal }.take(4)
        return RemoteViews(context.packageName, R.layout.peak_task_group).apply {
            val count = context.getString(R.string.peak_task_count, lines.size)
            val more = if (lines.size > visible.size) " · " +
                context.getString(R.string.peak_task_more, lines.size - visible.size) else ""
            setTextViewText(R.id.task_heading, count + more)
            removeAllViews(R.id.task_rows)
            visible.forEach { line ->
                val item = single(context, line, row = true)
                item.setOnClickPendingIntent(R.id.task_card, open(line.id))
                addView(R.id.task_rows, item)
            }
        }
    }
}
