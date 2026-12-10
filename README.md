# Telegram Plus

Telegram Plus is an **unofficial, personal Android client** based on the [official open-source Telegram for Android](https://github.com/DrKLO/Telegram). It retains Telegram's core messaging experience while adding the features and changes described below.

This is a source-level feature inventory, not a promise that every feature has been tested on every device. Availability depends on the build, settings, hardware and services involved.

## Telegram Plus features

### Speech and dictation

- **Voice and round-video transcription:** Transcribe supported messages on-device using the Parakeet speech model, or use Telegram's server transcription according to your account and the chosen routing setting. The on-device model must be downloaded separately.
- **Transcribe again:** Re-run on-device transcription for an existing voice message or round video when the on-device route is selected.
- **Dictation through Telegram's own controls:** Telegram 13.4.0's dictation (slide to "→A" while holding the mic, the mic in chats without voice messages, and the live transcript of a locked voice recording) runs on our own on-device models, so it works without Telegram's server enabling it. Enhance (AI clean-up) still runs on Telegram's server.
- **Speech engine choice:** Settings → Chat Settings → Transcription offers three engines. **Parakeet** (default, most accurate, 25 European languages) shows the text at each pause. **Nemotron** (NVIDIA Nemotron 3.5 Streaming, about 28 languages including Chinese) shows words as you speak and settles them at each pause; it is a ~475 MB download. Only one of the two is kept on the phone: switching asks to delete the other one, then downloads and uses the new one. **Telegram** is only offered when Telegram enables it for your account; call, story and video captions only work with it. Neither local model understands Malay. Voice messages and round videos are transcribed on the phone with either model.
- **Paragraphs for Parakeet and Nemotron:** Telegram's "Divide into paragraphs" switch (Speech settings, on by default) also covers our engines. Transcripts of voice messages and round videos, and dictations once they stop, that are longer than 300 characters are split into paragraphs. With Parakeet a paragraph ends at a sentence end that falls on a pause of 1.5 s or more, or after about five sentences or 450 characters. Nemotron gives no timings, so it uses the sentence cap alone. Telegram's own paragraph model (tinypar) only works inside Telegram's engine. Implemented and unit-tested (`tests/telegram-plus/ParagraphsTest.java`); not yet tested on a device.
- **Separate dictation button (optional):** the older Telegram Plus hold-to-dictate button is hidden by default and can be turned on in Telegram Plus settings.
- **Speech model management:** Download, switch or remove the model in Settings → Chat Settings → Transcription (Telegram Plus settings links there). Model size, available memory and device performance affect usability.

### Translation

- **Optional Gemini translation:** Choose Telegram or Gemini as the translation provider. Gemini requires your own API key and an internet connection; the app sends selected text to Google when you request a Gemini translation. Model and provider settings are available in Telegram Plus settings.
- **Privacy:** Consider the sensitivity of text before sending it to a third-party service, and check the provider's current terms. No Gemini key is shipped with the app.

### Round-video camera

- **Faster startup approach:** The round-video recorder reveals the preview as soon as the first camera frame is ready. (Touch-down camera warmup belonged to Telegram's older recorder, which Telegram removed in 13.4.0.)
- **Camera switching:** Switches use cuts rather than the stock blending transition, with the previous frame held while the new camera becomes ready.
- **Recording choices:** Prefer a fixed 30 FPS range when supported, use at least 2 Mbps where applicable, and request supported stabilization. Wider default zoom is used only where the device advertises support.
- Actual startup speed, frame rate, image quality, stabilization and behavior vary by device and lighting; some camera changes need real-device validation. See the [original baseline notes](docs/baseline/README.md) for details and limitations.

### Clipboard formatting

Copy and paste supported bold, italic, underline and strikethrough formatting as visible text markers. Formatting can only be preserved when the source supplies the relevant styles; plain-text-only clipboard data cannot recreate missing formatting. Telegram's protected-content restrictions still apply.

### Updates and diagnostics

- **In-app updates:** Check the project's GitHub Releases for builds and select an update channel. The update flow checks the package and signing identity before installation; Android's installer also enforces signing compatibility.
- **Feature diagnostics:** Inspect feature status and run available self-tests; reports can be copied or exported. UI-speed measurements help investigate performance.
- **Notification diagnostics:** Inspect push-notification diagnostics from the app's settings. Firebase setup alone does not guarantee notification delivery; test on your own device.

## Installation and compatibility

- This is a personal, unofficial client; it is not an official Telegram release.
- The standalone package is `org.patrick.tgplus.web`, allowing side-by-side installation with the older `org.patrick.roundcamera.web` build. A separate installation requires logging in again; secret chats and local-only data do not automatically transfer.
- The documented standalone configuration targets ARM64 and Android 6.0 (API 23) or newer. See the build configuration for current requirements.
- Android updates must have the same application ID and signing certificate as the installed app. Keep the signing key private and backed up; an APK signed with a different key cannot update the existing installation in place.

## Building and contributing

The authoritative agent and project workflow is in [AGENTS.md](AGENTS.md). In particular:

- GitHub APK builds are **manual**. Do not start one unless requested. Run the workflow from `master` and specify the branch to build in the `ref` input.
- Create a feature branch from current `master`, use a pull request, and run the documented local checks before merging. Do not commit directly to `master`.
- See [TELEGRAM_PLUS.md](TELEGRAM_PLUS.md) for signing, Firebase, API credentials, packaging and integration notes. Never commit private keys, signing passwords or service-account credentials.
- Telegram's API and distribution guidance is available in the [official upstream repository](https://github.com/DrKLO/Telegram) and [API documentation](https://core.telegram.org/api). Use your own Telegram API credentials before distributing a client, identify the app as unofficial, and comply with the applicable license.

## Documentation map

- [Agent instructions and build workflow](AGENTS.md) — local checks, branches, builds and release format.
- [Telegram Plus baseline and integration notes](TELEGRAM_PLUS.md) — upstream integrations, installation identity, signing and notification setup.
- [Original baseline change list](docs/baseline/README.md) — detailed camera and clipboard changes; its original package, signing and Firebase notes are historical and may be superseded by the integration notes.
- [Speech and translation design notes](docs/ASR_TRANSLATE_PLAN.md) — design, implementation notes and future ideas. Its opening status is stale: parts are implemented in the current source, while other sections remain proposals. Do not treat every item as an implemented feature.

When adding, changing or removing a feature, update this inventory and the relevant detailed document. Distinguish source implementation from device-tested behavior, and label proposed work clearly.

## License

Telegram for Android and this fork are distributed under the [GNU GPL version 2 or later](LICENSE). Preserve the applicable copyright and license notices and provide corresponding source when distributing the app.
