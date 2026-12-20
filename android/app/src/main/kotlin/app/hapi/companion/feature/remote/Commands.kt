package app.hapi.companion.feature.remote

import kotlin.math.min

internal data class Control(val kind: String, val label: String, val text: String? = null, val point: Pair<Float, Float>? = null)

internal fun parseControl(raw: String): Control? {
    val input = raw.trim()
    if (input.any { it.isISOControl() }) return null
    val query = Regex("^(?:请)?(?:帮我找一下|帮我找|找一下|查找)(.+)$").matchEntire(input)
        ?.groupValues?.get(1)?.trim()?.trimEnd('。')
    if (!query.isNullOrBlank() && query.length <= 120) return Control("suggest", "查找控件", query)
    val label = Regex("^(?:请|帮我)?(?:点击|点一下|点按|按一下)\\s*(.+)$").matchEntire(input)
        ?.groupValues?.get(1)?.trim(' ', '「', '」', '“', '”', '。')
    if (!label.isNullOrBlank() && label.length <= 80) return Control("pressLabel", "点击「$label」", label)
    if (input.startsWith("输入")) {
        val content = input.drop(2).trimStart(' ', '，', ',', '：', ':')
        return if (content.length in 1..2000) Control("type", "输入文字", content) else null
    }
    return when (input.trimEnd('。', '.', '！', '!', '，').lowercase().replace(" ", "")) {
        "向下滚动", "向下翻", "下翻", "下滚" -> Control("down", "向下滚动")
        "向上滚动", "向上翻", "上翻", "上滚" -> Control("up", "向上滚动")
        "回车", "按回车", "按下回车" -> Control("enter", "按回车")
        "取消", "按esc", "退出键" -> Control("escape", "按 Esc")
        "切换应用", "下一个应用" -> Control("next", "切换应用")
        "codex", "切换到codex", "打开codex", "回到codex", "切到codex" -> Control("codex", "切换到 Codex")
        "切到浏览器", "浏览器", "切换到浏览器", "打开浏览器" -> Control("browser", "切换到浏览器")
        "保存", "保存文件" -> Control("save", "按 ⌘S")
        "刷新", "刷新页面" -> Control("refresh", "按 ⌘R")
        else -> null
    }
}

internal fun screenPoint(
    x: Float, y: Float, width: Float, height: Float, aspect: Float, zoom: Float, dx: Float, dy: Float,
): Pair<Float, Float>? {
    val w = min(width, height * aspect) * zoom
    val h = w / aspect
    val a = (x - width / 2 - dx) / w + .5f
    val b = (y - height / 2 - dy) / h + .5f
    return if (a in 0f..1f && b in 0f..1f) a to b else null
}


// Only explicit action boundaries split a sequence. Never split dictated input.
internal fun nextAction(raw: String): Pair<Control, String>? {
    if (raw.trimStart().startsWith("输入")) return parseControl(raw)?.let { it to "" }
    val parts = raw.trim().removePrefix("先").split(Regex("[，,。 ]*(?:然后|接着|再帮我)[，, ]*"), limit = 2)
    val step = parseControl(parts.first()) ?: return null
    return step to parts.getOrNull(1).orEmpty()
}
