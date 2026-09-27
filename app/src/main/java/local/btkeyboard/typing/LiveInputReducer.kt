package local.btkeyboard.typing

import local.btkeyboard.bluetooth.charToHidKey

const val LIVE_COMMIT_LIMIT = 256

/**
 * One Live session. This is not a copy of the Mac document.
 * [composition] is the phone keyboard's current word. [streamed] is the part of that
 * word already typed on the Mac, so letters go out as they are composed.
 * [recentlySent] is the last word after the phone keyboard finished it. A later
 * autocorrect of that finished word is not turned into remote deletes.
 */
data class LiveSession(
    val composition: String = "",
    val streamed: String = "",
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
        is LiveCommand.SetComposing -> compose(command.text, normalize)
        is LiveCommand.Commit -> commit(command.text, normalize)
        LiveCommand.FinishComposing -> finish(normalize)
        is LiveCommand.DeleteSurrounding -> deleteSurrounding(command.beforeUnits, command.afterUnits, normalize)
        LiveCommand.Backspace -> toolbarBackspace()
        LiveCommand.Enter -> enter(normalize)
        LiveCommand.Reset -> LiveOutbound(session = LiveSession())
    }
}

private fun LiveSession.compose(raw: String, normalize: Boolean): LiveOutbound {
    if (raw.isEmpty()) {
        return LiveOutbound(
            session = copy(composition = "", streamed = "", note = null),
            remoteBackspaces = streamed.length,
        )
    }
    if (raw.contains('\n') || raw.length > LIVE_COMMIT_LIMIT) {
        if (streamed.isEmpty()) {
            val staged = if (normalize) normalizeLive(raw) else raw
            return LiveOutbound(
                session = copy(composition = "", streamed = "", note = "Long or multiline text was moved to Text Sender."),
                stageToSender = staged,
            )
        }
        return LiveOutbound(session = copy(composition = raw, note = "The rest of that text stayed on the phone."))
    }
    val normalized = if (normalize) normalizeLive(raw) else raw
    val target = sendablePrefix(normalized)
    val unsupported = firstUnsupported(normalized)
    val delta = diffStream(streamed, target)
    return LiveOutbound(
        session = copy(
            composition = raw,
            streamed = target,
            note = unsupported?.let { "“$it” cannot be typed with a US English keyboard." },
        ),
        sendText = delta.send,
        remoteBackspaces = delta.backspaces,
    )
}

private fun LiveSession.commit(raw: String, normalize: Boolean): LiveOutbound {
    val text = if (normalize) normalizeLive(raw) else raw
    if (streamed.isNotEmpty()) return closeStream(text)
    if (text.isEmpty()) {
        return LiveOutbound(session = copy(composition = "", streamed = "", note = null))
    }
    if (text == recentlySent && composition.isEmpty()) {
        return LiveOutbound(session = copy(note = null))
    }
    if (composition.isEmpty() && recentlySent.isNotEmpty() &&
        text.startsWith(recentlySent) && text.length == recentlySent.length + 1
    ) {
        return LiveOutbound(
            session = copy(composition = "", streamed = "", recentlySent = text, note = null),
            sendText = text.substring(recentlySent.length),
        )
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
            session = copy(composition = "", streamed = "", note = "Long or multiline text was moved to Text Sender."),
            stageToSender = text,
        )
    }
    val unsupported = firstUnsupported(text)
    if (unsupported != null) {
        return LiveOutbound(
            session = copy(composition = text, streamed = "", note = "“$unsupported” cannot be typed with a US English keyboard."),
            blockedMessage = "Unsupported text stayed on the phone.",
        )
    }
    return LiveOutbound(
        session = copy(composition = "", streamed = "", recentlySent = text, note = null),
        sendText = text,
    )
}

private fun LiveSession.closeStream(text: String): LiveOutbound {
    if (text.isEmpty()) {
        return LiveOutbound(
            session = copy(composition = "", streamed = "", recentlySent = "", note = null),
            remoteBackspaces = streamed.length,
        )
    }
    if (text.length > LIVE_COMMIT_LIMIT || text.contains('\n') || firstUnsupported(text) != null) {
        return LiveOutbound(
            session = copy(composition = text, note = "That change stayed on the phone."),
            blockedMessage = "Already-sent text was not deleted on the Mac.",
        )
    }
    val delta = diffStream(streamed, text)
    return LiveOutbound(
        session = copy(composition = "", streamed = "", recentlySent = text, note = null),
        sendText = delta.send,
        remoteBackspaces = delta.backspaces,
    )
}

private fun LiveSession.finish(normalize: Boolean): LiveOutbound {
    if (composition.isEmpty() && streamed.isEmpty()) return LiveOutbound(session = this)
    val flushed = compose(composition, normalize)
    if (flushed.stageToSender != null) return flushed
    val sent = flushed.session.streamed
    if (sent.isEmpty()) return flushed
    return flushed.copy(
        session = flushed.session.copy(composition = "", streamed = "", recentlySent = sent, note = null),
    )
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
    if (composition.isNotEmpty() || streamed.isNotEmpty()) {
        return LiveOutbound(
            session = copy(
                composition = "",
                streamed = "",
                note = if (streamed.isEmpty()) "Discarded unsent text." else null,
            ),
            remoteBackspaces = streamed.length,
        )
    }
    return LiveOutbound(
        session = copy(recentlySent = "", note = null),
        remoteBackspaces = 1,
    )
}

private fun LiveSession.deleteSurrounding(before: Int, after: Int, normalize: Boolean): LiveOutbound {
    if (before < 0 || after < 0) return LiveOutbound(session = this)
    if (composition.isNotEmpty() || streamed.isNotEmpty()) {
        // The phone field has no caret inside the composition. The caret is at the end,
        // so "before" removes characters from the end. "after" would pass the caret.
        val dropBefore = before.coerceAtMost(composition.length)
        val next = composition.dropLast(dropBefore)
        val leftoverBefore = before - dropBefore
        val blocked = leftoverBefore > 0 || after > 0
        if (streamed.isEmpty()) {
            return LiveOutbound(
                session = copy(
                    composition = next,
                    note = if (blocked) "That delete reached past unsent text, so the Mac was not changed." else null,
                ),
                blockedMessage = if (blocked) "Remote delete was not sent." else null,
            )
        }
        val target = sendablePrefix(if (normalize) normalizeLive(next) else next)
        val delta = diffStream(streamed, target)
        return LiveOutbound(
            session = copy(
                composition = next,
                streamed = target,
                note = if (blocked) "That delete reached past unsent text, so the Mac was not changed." else null,
            ),
            sendText = delta.send,
            remoteBackspaces = delta.backspaces,
            blockedMessage = if (blocked) "Remote delete was not sent." else null,
        )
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

private data class KeyDelta(val backspaces: Int, val send: String)

private fun diffStream(streamed: String, target: String): KeyDelta {
    val common = streamed.commonPrefixWith(target).length
    return KeyDelta(
        backspaces = streamed.length - common,
        send = target.substring(common),
    )
}

private fun sendablePrefix(text: String): String {
    var index = 0
    val result = StringBuilder()
    while (index < text.length) {
        val codePoint = text.codePointAt(index)
        val count = Character.charCount(codePoint)
        if (count != 1 || charToHidKey(text[index]) == null) break
        result.append(text[index])
        index += count
    }
    return result.toString()
}

private fun looksLikeRevision(sent: String, next: String): Boolean {
    if (next == sent || sent.length < 2 || next.length < 2) return false
    val distance = kotlin.math.abs(sent.length - next.length)
    return distance <= 3 && sent.first() == next.first()
}
