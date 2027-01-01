# Kothaboard

An open-source, voice-first keyboard for Android. You speak and it types, and your voice never leaves the phone.

*Kotha* (কথা) means "speech" in Bangla.

## Features

- **Offline and private.** Speech is recognized on the phone. The app has no internet permission; the microphone is the only one it asks for.
- **Live text.** Words appear while you speak, with punctuation.
- **Two languages, one tap apart.** English (with Russian and Ukrainian) and Bangla are built in, and either can be removed. Import a model for any other language and switch with the button on the keyboard.
- **More than 70 languages** through the [TinyASR models](https://huggingface.co/TelegramMessenger/TinyASR/tree/main/models), about 30 to 40 MB each.
- **A number pad in the digits of the language in use**, punctuation, a symbols page and paste. There is no letter layout: the keyboard button takes you back to your previous keyboard.
- **Backspace that swipes**: hold it to delete letters, or drag left from it to select whole words and lift to delete them.
- **Space that moves the cursor**: drag left or right from it. The cursor never stops inside a joined letter.
- **A small bar instead of the full keyboard**, if you like: switch to it from your usual keyboard, speak, and it takes you back when you stop.
- Light and dark themes.

## Using it

1. Open Kothaboard and follow the three setup steps: turn the keyboard on, allow the microphone, switch to it.
2. Tap a text field, then tap the voice panel. Tap it again to stop.

| Key | Long press |
|---|---|
| `?`, `,` and the full stop | The small mark in the corner |
| Backspace | Keeps deleting |
| Space, or the keyboard button | Choose another keyboard |

Drag left from Backspace to select whole words, and lift to delete them. Dragging back to the right deselects them.

Drag left or right from Space to move the cursor.

### The small bar

Kothaboard has no letters, so it works well beside another keyboard. In the app, under **Keyboard**, turn on:

- **Start listening when the keyboard opens**
- **Open as a small bar**. The arrow at its right end shows the full keyboard.
- **Return to the previous keyboard after speaking**

Then switch to Kothaboard with the globe button of your usual keyboard, speak, and tap the bar. Your words are written and your usual keyboard comes back.

### Adding a language

1. In the app, tap **Get a model** and choose a language. The file downloads in your browser.
2. Tap **Import a model file** and pick the downloaded `.tzf.gz` file. A `.tzf` file from any other source works too.
3. Choose it under **Languages** to put it on the switch. If a place on the switch is free, the new one takes it.

## Building

You need:

- JDK 17 to 24
- Android SDK 36 and NDK 28.2.13676358
- [rustup](https://rustup.rs); it installs the Rust version and Android targets named in `rust-toolchain.toml`

```bash
cd android
./gradlew assembleDebug
```

The first build downloads the built-in models and checks their SHA-256. The APK is written to `android/app/build/outputs/apk/debug/`.

Run the tests of the Rust core from the repository root:

```bash
cargo test -p kothaboard-core
```

To try a model on a recording (16 kHz, mono, 16-bit WAV) without a phone:

```bash
cargo run --release -p kothaboard-core --example transcribe -- bn.tzf.gz silero_vad.onnx.gz bn speech.wav
```

## How it is built

| Folder | What it holds |
|---|---|
| `core/` | Rust: live dictation, model import and checks, language rules. No Android code. |
| `android/native/` | Rust: the JNI bridge between `core/` and the app |
| `android/app/` | Kotlin: the keyboard, the microphone and the settings screen |
| `vendor/` | The TinyASR library source, unmodified |

## Licence

Kothaboard is under the [Apache License 2.0](LICENSE). It uses [TinyASR](https://github.com/dkaraush/tinyasr) (Apache 2.0) and [Silero VAD](https://github.com/snakers4/silero-vad) (MIT). The notices of all included work are in [notices.txt](android/app/src/main/res/raw/notices.txt).
