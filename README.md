# Bluetooth Keyboard

This Android app turns the phone into a Bluetooth HID keyboard. Pasted text is sent to a paired Mac as individual key-down and key-up reports on the HID interrupt channel. It does not paste through the clipboard, it does not send Command-V, and it does not use an accessibility service, ADB, or a network connection.

Classic Bluetooth HID (`BluetoothHidDevice`) is the public API that makes macOS treat the phone as a hardware keyboard. Android does not offer a public API for the BLE HID-over-GATT device role, and USB gadget mode needs root. Those paths cannot meet the constraints of this app.

## Requirements

- Android 9 or newer (API 28). `BluetoothHidDevice` was added in that release.
- A phone whose firmware implements the HID Device profile. That varies by model and Android build. If Enable Keyboard Mode says the profile is unsupported, this app cannot create a keyboard on that phone. A timeout or a failed registration is a different, retryable error.
- A Mac with Bluetooth. No companion app is installed on the Mac.
- The phone stays on this app's screen while it is registered and while it is typing. Android unregisters a HID device app that leaves the foreground.

## Project structure

```
app/src/main/java/local/btkeyboard/
  MainActivity.kt                 permissions, discoverable prompt, screen-on while typing
  bluetooth/
    BluetoothHidManager.kt        profile proxy, registerApp, connect, sendReport
    HidCallbackBridge.java        host callbacks, including null device or report bytes
    HidKeyboardDescriptor.kt      boot keyboard report descriptor
    HidKeyboardMapper.kt          US ANSI character to modifier + usage ID
    HidReport.kt                  8-byte report layout
    HidHostProtocol.kt            GET_REPORT, SET_REPORT, and LED interrupt replies
    HidState.kt                   connection state shown by the UI
    MacChords.kt                  Command shortcuts and navigation
  typing/
    HidTapper.kt                  key-down, hold, all-zero release, pinned host
    HidTypingEngine.kt            checkpoints, pause, resume, cancel
    TypingTimingEngine.kt         fixed, random, and natural timing
    NaturalTypingTimingEngine.kt  WPM rhythm, drift, jitter, punctuation pauses
    LiveInputReducer.kt           committed live input, no speculative deletes
    TypingSettings.kt             mode, delays, and natural settings
    TextNormalizer.kt             curly quotes, dashes, ellipsis, nbsp
  ui/                             Keyboard (Live and Text Sender), Devices, Settings
  viewmodel/KeyboardViewModel.kt
  storage/PreferencesRepository.kt
app/src/test/java/local/btkeyboard/   JVM tests for reports, mapping, timing, and policy
```

## How the HID descriptor works

`HidKeyboardDescriptor` is the USB HID boot keyboard descriptor from HID 1.11, without a Report ID item.

The descriptor tells the host that this is a Generic Desktop Keyboard (`Usage Page 0x01`, `Usage 0x06`) and describes one input report of 8 bytes:

| Bytes | Contents |
| --- | --- |
| 0 | Eight modifier bits, usages `E0`–`E7` (Left Control through Right GUI). Left Shift is bit 1, value `0x02`. |
| 1 | Constant reserved byte. |
| 2–7 | Six keyboard usage slots. This app puts one key in byte 2 and leaves the other five at zero. |

There is also an 8-bit output report for the keyboard LEDs (Num Lock through Kana, plus padding). macOS writes that when Caps Lock changes. The app accepts it and does not need to act on it.

`BluetoothHidDevice.SUBCLASS1_KEYBOARD` (`0x40`) tells the host this collection is a boot keyboard. Boot protocol reports are this fixed 8-byte layout, so the descriptor deliberately has no `0x85` Report ID item. `sendReport` is called with report id `0`, and the byte array is the 8 report bytes with no leading id.

The key-array logical maximum is `0x65` (101). That range includes the arrow keys (`0x4F`–`0x52`). A maximum of `0x65` is the boot-keyboard value; a smaller maximum would make macOS drop those keys.

Outgoing interrupt traffic uses the best-effort QoS settings from the platform HID keyboard sample (800 bytes/s, 9-byte bucket, 11250 µs latency). Incoming QoS is left null because the host only sends the LED byte.

## ASCII to HID mapping

USB HID usage IDs are not Unicode scalars and they are not Android `KeyEvent` codes. `charToHidKey` maps one US ANSI key:

- `a`–`z` are usages `0x04`–`0x1D` with no modifier. Lowercase `a` is `04 00 00 00 00 00 00 00` after the modifier and reserved bytes: `[0x00, 0x00, 0x04, 0x00, 0x00, 0x00, 0x00, 0x00]`.
- `A`–`Z` use the same usages with Left Shift (`0x02`). `A` is `[0x02, 0x00, 0x04, 0x00, 0x00, 0x00, 0x00, 0x00]`.
- Digits `1`–`9` are `0x1E`–`0x26`, and `0` is `0x27`.
- Shifted digits follow the US keyboard: `!` is Shift+`1`, `#` is Shift+`3`, and so on through `)`.
- Space is `0x2C`, Enter is `0x28`, Tab is `0x2B`, Escape is `0x29`, Backspace is `0x2A`.
- Punctuation uses the unshifted or shifted US key. `?` is Shift+`/`. `<` and `>` are included so pasted comparisons type.
- Newline (`\n`, or a CRLF pair) is one Enter. A bare `\r` is also Enter.

Each character is its own report. The engine never packs several letters into the six key slots.

For one character the wire sequence is:

1. Key-down report (modifier byte, reserved `0x00`, usage in the first slot).
2. Wait the key-hold time (default 8 ms).
3. Eight zero bytes, which releases every modifier and every slot.
4. Wait the inter-character delay.

Three timing styles are available and can be compared on the Type and Settings screens:

- **Fixed** uses one inter-character delay (the speed field) and one key-hold time.
- **Random** picks a new delay between the minimum and the maximum, inclusive, for every character.
- **Natural** (the default for a new install) paces keys around a words-per-minute target. One word is five characters, including spaces, so 60 WPM is a 200 ms baseline. A short-term rhythm eases between nearby speeds instead of drawing an unrelated delay for every key, with a small jitter, slightly longer gaps at spaces, and longer pauses at punctuation, newlines, and paragraph breaks. An occasional extra pause can be turned off. Natural mode does not insert typos. The characters that are sent match the normalized source text.

Pause keeps the current natural rhythm and continues at the same character. Stop does not rewind to the start: it keeps the checkpoint and offers **Send remaining** and **Start over**. Disconnect and leaving the app cancel the coroutine and attempt a zero report. That is an interruption, not a pause, and typing does not start again until you choose Send remaining. A new run starts a fresh rhythm. Developer tools, under Settings, can generate a timing preview for a fixed sample without transmitting it.

The Keyboard screen has two workspaces. **Live** sends text as the phone keyboard commits it. Tap the field that says “Tap to type” and the phone keyboard opens. The buttons under that field send editing keys to the Mac; they do not open the phone keyboard. **Text Sender** holds a draft. **Send Now** types that draft at a fixed 8 ms hold and 20 ms gap. **Type Naturally** uses the natural rhythm (Careful 45, Normal 65, Fast 85, or Custom). Paste Android edits the draft. Paste on Mac sends Command-V to the computer. Copy does not write the Android clipboard.

Characters that are not on a US keyboard are not sent as their code point. With normalization on (the default):

- `‘` and `’` become `'`
- `“` and `”` become `"`
- en dash and em dash become `-`
- `…` becomes three `.` keystrokes
- non-breaking space becomes a normal space

Anything still unsupported follows the selected policy. A new install asks you to review those characters before a transfer. Stored choices of skip, replace with `?`, or stop are kept. Emoji and non-Latin letters are unsupported on purpose. There is no macOS Unicode hex input in this version. Newlines and tabs are real Enter and Tab keys.

## Build and test

The unit tests run on the JVM. They do not need GitHub CI, an emulator, or a Mac.

```bash
./gradlew test assembleDebug
```

The debug APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

`test` checks the descriptor, the exact `a` / `A` / `Hello World!` report bytes, fixed and random delay bounds, the natural rhythm model (seeded, so the checks are repeatable), pause, resume, cancel-during-Shift, normalization, clipboard policy (the only clipboard read is the Paste button), and the absence of `INTERNET`. Those tests prove the bytes this app will hand to `sendReport` and the delays the timing engine will ask for. They cannot prove that TextEdit on a Mac received them. That last step needs a physical phone and a Mac.

Toolchain: Android Gradle Plugin 9.4.1, Gradle 9.6.0, compileSdk 37, minSdk 28, JDK 17 bytecode. AGP 9 compiles Kotlin itself; the Compose compiler plugin matches that Kotlin version.

## Install the APK

On a computer with the Android SDK platform-tools:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

To install without a computer:

1. Copy `app-debug.apk` onto the phone.
2. Open the file in the Files app.
3. Allow the system prompt to install apps from that source.
4. Open **Bluetooth Keyboard**.

The app does not request an internet permission. Android may still show a normal "install unknown app" prompt for a debug APK that is not from a store.

## Pair it with a Mac

1. Turn Bluetooth on for the phone and the Mac.
2. Open the app and leave it in the foreground.
3. Tap **Enable Keyboard Mode**. The status line should change to HID registered. If the phone cannot be a HID device, the app shows: `Bluetooth HID Device mode is not supported by this Android device/firmware.`
4. Tap **Pair New Device** and accept the discoverable prompt (up to 300 seconds).
5. On the Mac open **System Settings → Bluetooth** and select the phone's Bluetooth name.
6. Accept the pairing dialog on the phone. The app does not confirm pairing silently.
7. macOS often opens Keyboard Setup Assistant. If it asks for the key to the right of Left Shift, tap **Send Z (keyboard setup)** on the Devices screen. That is an unshifted ANSI Z. The public HID API has no country-code field, so macOS has to ask.
8. Open TextEdit, click an empty document, and open Settings → Developer.
9. Tap **Send "a"**. TextEdit should receive the letter `a`, not a paste.
10. Then try **Send "A"**, **Send "Hello"**, and **Send Enter**.
11. On Keyboard → Live, tap the field and type with the phone keyboard. Live is the default workspace after you open the app. On Text Sender, paste a paragraph and tap **Send Now** or **Type Naturally**.

The Devices screen lists computers first, then other paired devices. Pick the computer if more than one device is paired. The app will not switch computers during a transfer. The last address is stored and reused the next time Keyboard Mode starts, unless you tapped Disconnect. Disconnect is remembered across a cold start, so the phone does not reconnect until you ask. **Reconnect** connects only to a device that is already bonded.

Do not switch away from the app during a transfer. Android drops the HID registration in the background. The screen stays on while a transfer is running, pausing, or paused. Caps Lock is shown from the host LED. The app does not press Caps Lock itself.

These unit tests do not include a physical phone, a Mac, or a real input method. A TextEdit check still has to be done on hardware.

## Troubleshooting

### Samsung

- Open Debug. If **HID_DEVICE profile proxy acquired** stays `false`, or Enable Keyboard Mode shows the unsupported-firmware sentence, this phone's Bluetooth stack does not implement the HID device role. That is a firmware limit. The app cannot work around it with public APIs.
- Some phones acquire the proxy and then `registerApp` returns false or never calls `onAppStatusChanged`. That is reported as a registration failure you can retry. It is not the same message as a missing HID Device profile.
- A Samsung phone that does support HID can still drop registration when the screen turns off or the app is backgrounded. Keep the activity visible.

### Pixel

- Pixel phones generally expose the HID device profile. If registration flips to false, you left the app or a system screen covered it. Come back, tap **Enable Keyboard Mode**, then **Reconnect Mac**.
- If the Mac paired the phone as a phone and never created a keyboard, forget the phone in macOS Bluetooth, forget the Mac on the phone, then run Pair New Device again and complete Keyboard Setup Assistant.
- If **Send "a"** does nothing while Debug says connected, click the TextEdit document so it has keyboard focus, then try again. A report can be delivered to whatever control macOS considers focused.
- If connect times out, toggle Bluetooth off and on on the Mac, then tap **Reconnect Mac**. Do not force-stop the app while it is registered; open it and use Disconnect.
- Battery restrictions that freeze the process will unregister the keyboard. Leave the app in the foreground. The typing screen keeps the display on.

### Either device

- **Nearby devices permission denied.** On Android 12 and newer the app needs Bluetooth connect and Bluetooth advertise. It does not request Bluetooth scan.
- **Bluetooth is turned off.** Turn it on from the system prompt or Quick Settings, then tap Enable again.
- **Discoverable mode was declined.** The Mac cannot see the phone until that prompt is accepted.
- **A HID report was not accepted.** The Mac is not in the connected HID state, or the stack rejected the report. Typing stops, a release is attempted, and the text and checkpoint are kept. Reconnect, then choose Send remaining. The app does not continue on its own.
- **A modifier is stuck on the Mac.** Tap **Send key release** on the Debug tab, or Stop. Both send eight zero bytes. Disconnect and disabling Keyboard Mode send that release before they drop the link. If a key is still stuck after the phone is gone, toggle Bluetooth on the Mac.
- **Wrong characters.** macOS is using a layout other than US ANSI. Remove the keyboard and pair again, and answer the setup assistant with Send Z.
- **The phone disappeared while the Mac was pairing.** The discoverable window is 300 seconds, and a system dialog can unregister HID until the app is resumed. The app registers again when it returns to the foreground. If the Mac shows the phone but not as a keyboard, forget it and pair once more with the app visible.
- **Paste Clipboard is empty.** Copy again while this app is open. Android 10 and newer only allow a clipboard read from the focused app. The app reads the clipboard on that button tap and does not watch it in the background.
- **Typing paused for a long time.** Pause takes effect after the current key finishes. Cancel and Stop interrupt the wait and release keys immediately.
- **The phone keyboard does not open on Live.** Tap the field labeled “Tap to type”. The shortcut and dock buttons under it send keys to the Mac and do not open the phone keyboard. Leaving Live closes the phone keyboard.

## What is stored

Typing delays, the unsupported-character policy, theme, normalization, the last Bluetooth address, whether keyboard mode was requested, and whether you disconnected on purpose are stored on the phone. The draft is kept in memory only, unless **Remember text on this phone** is turned on. Turning that off deletes the saved draft immediately. Nothing is uploaded. Logcat records connection state, not the keys that were typed. The Developer screen can show the last report locally while the app is open.
