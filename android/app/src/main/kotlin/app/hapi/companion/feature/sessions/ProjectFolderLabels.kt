package app.hapi.companion.feature.sessions

import app.hapi.protocol.wire.SessionSummaryMetadata

/** Git uses forward slashes for Windows worktrees; keep POSIX filenames literal. */
internal fun projectFolderPath(meta: SessionSummaryMetadata?): String? {
    val path = meta?.worktree?.basePath?.takeIf { it.isNotBlank() }
        ?: meta?.path?.takeIf { it.isNotBlank() } ?: return null
    val windows = (path.length >= 3 && path[0].isLetter() && path[1] == ':' && path[2] in "/\\") || path.startsWith("\\\\")
    return if (windows) path.replace('\\', '/') else path
}

/** Compact labels until more path context is needed on the same machine. */
internal fun projectFolderLabels(paths: Set<String>): Map<String, String> {
    val parts = paths.associateWith { it.split('/', '\\').filter(String::isNotEmpty) }
    val labels = parts.mapValues { (path, segments) -> segments.takeLast(2).joinToString("/").ifEmpty { path } }.toMutableMap()
    for (collisions in paths.groupBy(labels::get).values.filter { it.size > 1 }) {
        for (path in collisions) {
            val segments = parts.getValue(path)
            labels[path] = (3..segments.size).firstNotNullOfOrNull { n ->
                val suffix = segments.takeLast(n)
                if (collisions.none { it != path && parts.getValue(it).takeLast(n) == suffix }) suffix.joinToString("/") else null
            } ?: path
        }
    }
    return labels
}

// Per-thread HAPI homes have different machine IDs even on the same indexed Mac.
internal const val INDEXED_MAC = "peak:local-mac"

internal fun folderKey(machine: String?, path: String?, indexed: Boolean): Pair<String?, String?> =
    if (indexed) INDEXED_MAC to path?.trimEnd('/') else machine to path

internal fun macFolderLabels(paths: Set<String>): Map<String, String> {
    val compact = projectFolderLabels(paths)
    val names = paths.associateWith { path ->
        when {
            Regex("""(?:^|/)\d{4}-\d{2}-\d{2}/new-chat$""").containsMatchIn(path) -> "日常对话"
            else -> path.substringAfterLast('/').ifBlank { path }
        }
    }
    val counts = names.values.groupingBy { it }.eachCount()
    return names.mapValues { (path, name) ->
        when {
            counts[name] == 1 -> name
            name == "日常对话" && path.endsWith("/new-chat") ->
                name + " · " + compact.getValue(path).removeSuffix("/new-chat")
            else -> compact.getValue(path)
        }
    }
}
