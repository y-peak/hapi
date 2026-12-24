package app.hapi.companion.feature.chat

import app.hapi.protocol.chat.getInputStringAny
import app.hapi.protocol.wire.ApprovePermissionRequest
import app.hapi.protocol.wire.Session
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal fun approveBody(requestId: String, action: PermissionAction, flavor: String?, session: Session?): ApprovePermissionRequest {
    val request = session?.agentState?.requests?.get(requestId)
    val toolName = request?.tool
    val codexUx = ChatViewModel.isCodexPermissionUx(flavor, toolName)
    return when (action) {
        PermissionAction.Allow ->
            if (codexUx) ApprovePermissionRequest(decision = "approved")
            else ApprovePermissionRequest()

        PermissionAction.AllowForSession ->
            if (flavor == "claude") {
                val command = if (toolName == "Bash") {
                    getInputStringAny(request?.arguments, listOf("command", "cmd"))
                } else {
                    null
                }
                val toolIdentifier = if (toolName == "Bash" && command != null) {
                    "Bash($command)"
                } else {
                    toolName ?: ""
                }
                ApprovePermissionRequest(allowTools = listOf(toolIdentifier))
            } else {
                ApprovePermissionRequest(decision = "approved_for_session")
            }

        PermissionAction.AllowAllEdits -> ApprovePermissionRequest(mode = "acceptEdits")

        is PermissionAction.FlatAnswers -> ApprovePermissionRequest(
            answers = buildJsonObject {
                action.answers.forEach { (key, values) ->
                    put(key, JsonArray(values.map(::JsonPrimitive)))
                }
            },
        )

        is PermissionAction.NestedAnswers -> ApprovePermissionRequest(
            answers = buildJsonObject {
                action.answers.forEach { (key, values) ->
                    put(
                        key,
                        buildJsonObject {
                            put("answers", buildJsonArray { values.forEach { add(JsonPrimitive(it)) } })
                        },
                    )
                }
            },
        )

        PermissionAction.Deny, PermissionAction.Abort ->
            error("deny actions do not build approve bodies")
    }
}
