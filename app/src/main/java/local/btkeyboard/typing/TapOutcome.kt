package local.btkeyboard.typing

/** What the last tap actually finished, including a tap cancelled after the down report. */
enum class TapOutcome {
    None,
    Completed,
    DownFailed,
    ReleaseUncertain,
}
