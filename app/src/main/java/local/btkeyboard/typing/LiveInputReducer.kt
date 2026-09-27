package local.btkeyboard.typing

import local.btkeyboard.bluetooth.charToHidKey

const val LIVE_COMMIT_LIMIT = 256

/**
 * Local composition for one Live session. This is not a copy of the Mac document.
 * [recentlySent] only exists so a follow-up autocorrect is not turned into remote deletes.
 */
data class LiveSession(
    val composition: String = "",
    val recentlySent: String = "",
    val note: String? = null,
)

sealed interface LiveCommand {
    data class SetComposing(val text: String) : LiveCommand
    data class Commit(val text: String) : LiveCommand
    data object FinishComposing : LiveCommand
    data class DeleteSurrounding(val beforeUnits: Int, val afterUnits: Int) : LiveCommand
    data object Backspace : LiveCommand
    data object Enter : LiveCommand
    data object Reset : LiveCommand
}

data class LiveOutbound(
    val session: LiveSession,
    val sendText: String = "",
    val remoteBackspaces: Int = 0,
    val remoteForwardDeletes: Int = 0,
    val remoteEnter: Boolean = false,
    val stageToSender: String? = null,
    val blockedMessage: String? = null,
)

fun LiveSession.reduce(command: LiveCommand, normalize: Boolean = true): LiveOutbound {
    return when (command) {
        is LiveCommand.SetComposing -> LiveOutbound(
            session = copy(composition = command.text, note = null),
        )
        is LiveCommand.Commit -> commit(command.text, normalize)
        LiveCommand.FinishComposing -> finish(normalize)
        is LiveCommand.DeleteSurrounding -> deleteSurrounding(command.beforeUnits, command.afterUnits)
        LiveCommand.Backspace -> toolbarBackspace()
        LiveCommand.Enter -> enter(normalize)
        LiveCommand.Reset -> LiveOutbound(session = LiveSession())
    }
}

private fun LiveSession.commit(raw: String, normalize: Boolean): LiveOutbound {
    val text = if (normalize) normalizeLive(raw) else raw
    if (text.isEmpty()) {
        return LiveOutbound(session = copy(composition = "", note = null))
    }
    if (text == recentlySent && composition.isEmpty()) {
        return LiveOutbound(session = copy(note = null))
    }
    if (composition.isEmpty() && recentlySent.isNotEmpty() && looksLikeRevision(recentlySent, text)) {
        return LiveOutbound(
            session = copy(note = "That change would edit text already sent. It was moved to Text Sender."),
            stageToSender = text,
            blockedMessage = "Already-sent text was not deleted on the Mac.",
        )
    }
    if (text.length > LIVE_COMMIT_LIMIT || text.contains('\n')) {
        return LiveOutbound(
            session = copy(composition = "", note = "Long or multiline text was moved to Text Sender."),
            stageToSender = text,
        )
    }
    val unsupported = firstUnsupported(text)
    if (unsupported != null) {
        return LiveOutbound(
            session = copy(composition = text, note = "“$unsupported” cannot be typed with a US English keyboard."),
            blockedMessage = "Unsupported text stayed on the phone.",
        )
    }
    return LiveOutbound(
        session = copy(composition = "", recentlySent = text, note = null),
        sendText = text,
    )
}

private fun LiveSession.finish(normalize: Boolean): LiveOutbound {
    if (composition.isEmpty()) return LiveOutbound(session = this)
    return commit(composition, normalize)
}

private fun LiveSession.enter(normalize: Boolean): LiveOutbound {
    val finished = if (composition.isEmpty()) {
        LiveOutbound(session = this)
    } else {
        finish(normalize)
    }
    if (finished.stageToSender != null || finished.blockedMessage != null) {
        return finished
    }
    return finished.copy(remoteEnter = true, session = finished.session.copy(recentlySent = ""))
}

private fun LiveSession.toolbarBackspace(): LiveOutbound {
    if (composition.isNotEmpty()) {
        return LiveOutbound(
            session = copy(composition = "", note = "Discarded unsent text."),
        )
    }
    return LiveOutbound(
        session = copy(recentlySent = "", note = null),
        remoteBackspaces = 1,
    )
}

private fun LiveSession.deleteSurrounding(before: Int, after: Int): LiveOutbound {
    if (before < 0 || after < 0) return LiveOutbound(session = this)
    if (composition.isNotEmpty()) {
        val dropBefore = before.coerceAtMost(composition.length)
        val dropAfter = after.coerceAtMost(composition.length - dropBefore)
        val next = composition.drop(dropBefore).dropLast(dropAfter)
        val leftoverBefore = (before - dropBefore).coerceAtLeast(0)
        val leftoverAfter = (after - dropAfter).coerceAtLeast(0)
        if (leftoverBefore > 0 || leftoverAfter > 0) {
            return LiveOutbound(
                session = copy(
                    composition = next,
                    note = "That delete reached past unsent text, so the Mac was not changed.",
                ),
                blockedMessage = "Remote delete was not sent.",
            )
        }
        return LiveOutbound(session = copy(composition = next, note = null))
    }
    if (recentlySent.isNotEmpty() && (before >= recentlySent.length || after > 0)) {
        return LiveOutbound(
            session = copy(note = "That delete would change text already sent. The Mac was not changed."),
            blockedMessage = "Remote delete was not sent.",
            stageToSender = null,
        )
    }
    return LiveOutbound(
        session = copy(recentlySent = "", note = null),
        remoteBackspaces = before,
        remoteForwardDeletes = after,
    )
}

private fun firstUnsupported(text: String): String? {
    var index = 0
    while (index < text.length) {
        val codePoint = text.codePointAt(index)
        val count = Character.charCount(codePoint)
        if (count != 1 || charToHidKey(text[index]) == null) {
            return text.substring(index, index + count)
        }
        index += count
    }
    return null
}

private fun normalizeLive(text: String): String {
    val builder = StringBuilder(text.length)
    text.forEach { char ->
        val normalized = normalizedChars(char)
        if (normalized != null) builder.append(normalized.joinToString("")) else builder.append(char)
    }
    return builder.toString()
}

private fun looksLikeRevision(sent: String, next: String): Boolean {
    if (next == sent) return false
    val distance = kotlin.math.abs(sent.length - next.length)
    return distance <= 3 && (sent.firstOrNull() == next.firstOrNull() || sent.length <= 12)
}
