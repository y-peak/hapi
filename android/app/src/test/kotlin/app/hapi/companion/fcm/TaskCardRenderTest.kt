package app.hapi.companion.fcm

import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.hapi.companion.R
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TaskCardRenderTest {
    @Test @Config(qualifiers = "zh-rCN-notnight-xhdpi")
    fun light() = render(false)

    @Test @Config(qualifiers = "zh-rCN-night-xhdpi")
    fun dark() = render(true)

    private fun render(dark: Boolean) {
        val app = RuntimeEnvironment.getApplication()
        val parent = LinearLayout(app).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(if (dark) 0xff202637.toInt() else 0xfffafaff.toInt())
            setPadding(32, 24, 32, 24)
        }
        val lines = listOf(SyncLine("a", "小说策划与正文创作", SyncStatus.Running),
            SyncLine("b", "App 开发与产品优化", SyncStatus.Approval),
            SyncLine("c", "情报系统开发与维护", SyncStatus.Reply))
        for (status in SyncStatus.entries) {
            val card = TaskCards.single(app, lines.first().copy(status = status)).apply(app, parent)
            parent.addView(card)
            (card.layoutParams as LinearLayout.LayoutParams).bottomMargin = 24
        }
        parent.addView(TaskCards.expanded(app, lines) {
            PendingIntent.getActivity(app, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        }.apply(app, parent))
        val density = app.resources.displayMetrics.density
        parent.measure(View.MeasureSpec.makeMeasureSpec((300 * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        parent.layout(0, 0, parent.measuredWidth, parent.measuredHeight)
        val image = Bitmap.createBitmap(parent.width, parent.height, Bitmap.Config.ARGB_8888)
        parent.draw(Canvas(image))
        val out = File("build/outputs/roborazzi/task-${if (dark) "dark" else "light"}.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        for (i in SyncStatus.entries.indices) {
            val card = parent.getChildAt(i)
            assertTrue(card.height <= 48 * density, "height ${card.height / density} dp")
            val state = card.findViewById<TextView>(R.id.task_state)
            assertTrue(state.width > 0 && state.layout.getEllipsisCount(0) == 0)
        }
    }
}
