# Telegram Plus baseline

## Current upstream integration

The `telegram-plus` branch merges official Telegram 13.1.1 (7237), commit
`3de37c8cfb039452be7398909461da6288babf15`, into the pre-embedding checkpoint.
The embedding implementation is preserved separately on `embedding-search`.
Camera conflicts retain single-camera startup, touch-down warmup, fixed 30 FPS
preference, stabilization fallback and immediate camera-switch cuts. Upstream
camera session/first-frame readiness checks and device-specific standby controls
are retained. Clipboard formatting, permanent signing, personal API configuration,
ARM64 packaging and compiler caching remain in place.

The 13.0.3 integration includes the upstream voice-message recorder and RNNoise
support, call-reflector candidate validation, bot API compatibility, external
sharing fixes, persistent bot-keyboard Back handling, browser preferences and
login error improvements. Its pinned `tgcalls` and media submodules move together
with the source update. The round-video package move to `utils.recorder.round`
retains our camera changes, including first-frame startup without the removed
metering gate or gray settling cover. Upstream's final 13.0.3 gift-reordering
behavior is retained; the earlier PR #2177 is not reapplied independently.
Open upstream PRs are excluded from this integration.

The 13.1.1 integration includes voice-recorder lifecycle, scheduling, capture and
Opus finalization fixes, protected-content copy/save checks, scoped-storage
multi-file sharing, bot-forum topic creation and updated call transport with its
pinned `tgcalls` submodule. Native build targets move to Android API 23 together.
Camera implementations and formatting-marker conversion remain intact; copying
is still subject to upstream protected-content restrictions. The string-resource
merge retains both local notification diagnostics and new upstream QR/wallet
strings. Package identity, signing, Firebase configuration and ARM64 packaging
remain the Telegram Plus configuration.

The 13.2.2 (7303) integration merges upstream commit
`21f7d109da6ab3506c9e9577f98c6a38771ab335`. The `twidget` and `widget-sandbox`
sources are now pinned submodules under `TMessagesProj/jni/twidget/`, and the
`twidget` CMake target builds next to `tmessages.49` with ccache still enabled.
In the round-video camera controller, upstream's dual-active camera refactor and
single-stream, coverage-based output selection replace our older warm-switch and
separate preview-stream code. On top of that we keep the remembered per-device
dual-camera failure, motion priority and low-light exposure control with shadow
lift, the first-preview-frame callback, stabilization fallback, the steady 30 FPS
range rule and the fallback to a neighbouring tier when a stream would zoom in.

The 13.4.0 (7371) integration merges upstream commit
`378037ad3` (13.3.0, 13.3.1 and 13.4.0). Upstream moved the build to Gradle 9.9.2 and
Android Gradle Plugin 9.5.2 with Java 17, media3 as an included build and app-module
version codes in `TelegramBuildAppPlugin`; the build workflow now runs the built ref's
own `./gradlew`. `android.defaults.buildfeatures.buildconfig` is removed from
`gradle.properties` because AGP 9 rejects it. Upstream deleted the older round-video
recorder (`InstantCameraView`, `Camera2Session`); we follow that, so the "use Camera2
recorder" toggle, touch-down camera warmup and the old recorder's stream selector are
gone, while all our changes to the current recorder (`InstantCameraView2`,
`RoundVideoCameraController`) remain. Upstream's new on-device dictation and voice
transcription (`org.telegram.ui.Dictation`) live alongside ours: our dictation button
and Parakeet route stay, and when the Parakeet route is selected it takes the
Transcribe button before upstream's local transcription. Passkeys stay disabled
(`SUPPORTS_PASSKEYS = false`), as upstream requires for forks.

The 13.4.3 (7403) integration merges upstream commit `ac44f6f26` (13.4.1, 13.4.2 and
13.4.3). Upstream bundles all its Rust libraries (tinyasr, tinylid, tlottie, the wallet
engine and a new MTProto engine) into one prebuilt `libtgrust.a` and adds the
`TMessagesProj/jni/mtproto-engine` submodule. In the round-video recorder, upstream's
append-only MP4 output for secret chats sits next to our stabilization, motion-priority
and low-light settings. Upstream now tells a language the user downloaded apart from one
that came along with a model. Our Parakeet and Nemotron models cover all their languages
at once, so with one of them selected every language of the model counts as downloaded
by the user (`isLanguageUserDownloaded`, `isLanguageUserDownloading`,
`userLanguageProgress`), and the new startup tinylid download is skipped as the other
tinylid paths already are. A session restored from saved text shows that text again
before Parakeet or Nemotron resumes.

The 13.4.4 (7407) integration merges upstream commit `7606ec2c4`. Upstream removes
Breakpad (native crash dumps; only the HockeyApp variant called it) and turns off
dual-active round-video cameras on Samsung Exynos phones, whose camera driver can panic the
kernel. That check sits next to our remembered per-device dual-camera failure. In the
speech settings the Languages header gets upstream's new item ID, and the Auto-Detect row
stays hidden while Parakeet or Nemotron is selected.

The 13.4.6 (7421) integration merges upstream commit `4a0740dc2` (13.4.5 and 13.4.6).
Upstream moves the experimental Round Video, Audio Recorder and Header settings from the
main Settings screen into the debug settings; our Telegram Plus entry stays in Settings.
Upstream's dictation adds tinypar paragraphs for voice messages (a second copy of the
model); Parakeet and Nemotron still take their own path before it and get no paragraphs.
Upstream's round-video recorder adds a first-frame timeout and recovery, kept alongside our
live-preview flag. Upstream also changed its AE frame-rate choice; we keep ours
(`RoundFpsSelector`, fixed rate first, with `RoundVideoExposureController` for low light).

### Parakeet and Nemotron under Telegram's speech features

Telegram 13.4.0's dictation, live voice transcript and on-device voice transcription all reach the
engine through `org.telegram.ui.Dictation.DictationAsr`. With the Parakeet engine selected (the
default, `TgPlusSettings.getSpeechEngine()`), or whenever Telegram's own engine is unavailable,
`DictationAsr.models()` is the single `ParakeetAsr.MODEL`, so routes, the speech settings' rows,
downloads and readiness go through `ParakeetAsr`, and `Session` / file transcription run Parakeet
instead of tinyasr. The visibility gates no longer need the server's `speech_to_text` setting or
model list. Parakeet is offline, so live dictation is cut into phrases at pauses
(`tgplus.asr.PauseSegmenter`, tested in `tests/telegram-plus/PauseSegmenterTest.java`) and each
phrase is recognized when it ends. A second local engine, Nemotron 3.5 ASR Streaming
(`tgplus.asr.NemotronModel` / `NemotronEngine`, sherpa-onnx `OnlineRecognizer`, 560 ms chunks), streams
instead: the utterance in progress is the session's partial (a draft) and is committed at each
endpoint (0.8 s of silence). Its language is detected unless one is picked in the dictation's language
menu (`Route.picked`). Both engines live in `ui/Dictation/LocalAsr.java`; the download and install code
(`ParakeetModelManager`, now per `ModelPackage`) is shared. Only one local model is kept: `SpeechSettingsActivity.switchEngine`
asks before deleting the other one, `LocalAsr.Engine.download` deletes it before downloading, and the
Telegram Plus settings' Parakeet download goes through the same switch. With Nemotron in use, voice messages go
through Telegram's on-device path (on Nemotron), and round videos, which that path doesn't handle, stay
on `TgPlusVoiceTranscriber`, which then streams them through `NemotronEngine.transcribe`. tinylid is not used with our models, and call, story and video
captions (`DictationAsr.isCaptionsAvailable`, `LiveCaptions.isAvailable`, `Stream.open`) stay on
tinyasr. The engine radio is in the Transcription settings; Telegram's engine can only be picked
when the server offers it. The older Telegram Plus dictation button is hidden by default
(`dictation_button_shown`). Our transcription route (`TgPlusVoiceTranscriber.useOnDevice`) still
takes the Transcribe button first when it applies.

Paragraphs (`[TGPLUS-PARAGRAPHS]`): tinypar is bound to tinyasr's models (`tinyasr_set_para`) and
formats tinyasr's own words, so it can't format another engine's text. Our engines use
`tgplus.asr.Paragraphs` instead, under the same `DictationAsr.isParagraphs()` switch and the same
300-character threshold. Paragraphs end only at sentence ends: at a long pause (1.5 s), or after
5 sentences / 450 characters (waiting one sentence for a pause just after), never leaving one
under 120 characters. Parakeet's recorded audio (`LocalAsr.recognize` and `TgPlusVoiceTranscriber`)
is cut at long pauses (`PauseSegmenter.longPauses`) before the usual 30 s pieces
(`AudioChunker.split(samples, rate, cuts)`). Parakeet dictation runs a second `PauseSegmenter` at
1.5 s beside the phrase one and lays the phrases out at the stop. Nemotron (no timings) gets the
sentence cap alone, at the stop or at the end of a file. `TextJoin` adds no space next to a line
break. Unit-tested in `tests/telegram-plus/ParagraphsTest.java`; not yet tested on a device.

### ColorOS grouped-notification banners (upstream PR #2251)

Upstream PR #2251 (open, not yet merged upstream) is applied as an exception to the
no-open-PRs rule. On ColorOS 16+ (also OnePlus/realme builds reporting
`ro.build.version.oplusrom`), when two or more chats are notified the new message's own
child notification alerts in its chat's channel instead of the group summary, because
ColorOS shows no heads-up banner for a summary. Our additions: the decision logic lives in
`tgplus.GroupedAlertPolicy` with `tests/telegram-plus/GroupedAlertPolicyTest.java`; a story
child and a chat child of the same user no longer both alert; topics are not compared; if
no child alerts the summary alerts as before, so a message is never silent; and each new
grouped notification logs a `GROUP_ALERT` push-diagnostics event. Other devices keep the
upstream behaviour. Drop this when upstream merges or rejects the PR.

### Grouped notifications don't replay when one chat is opened

Every change to the notification set (a chat read, a message deleted) rebuilds and reposts
every chat's notification. ColorOS showed each reposted chat as a banner again, so opening
one of five notified chats replayed the other four one by one. `showExtraNotifications` now
skips a chat's notification that is still shown and unchanged since it was last posted
(same channel, grouping, newest message id/date, count, name and text). The new message's
own chat is always posted so it can still alert. Logic in `tgplus.ChildRepostPolicy`,
tested in `tests/telegram-plus/ChildRepostPolicyTest.java`. Applies on all Android 8+ devices.

## Original source recovery

Recovered from the original Round_Camera_Prototype.zip source archive (version 11).
Based on official Telegram f2908b14133bbffbf7ab04f641ecb5bfaf533242, version 12.10.6.
The archive validation records APK SHA-256:
3593d699b8e61602e1a7d232e20c926b5d5c5672ee16bd3308fe15e17941a011
This exactly matches the supplied Telegram_Plus_30FPS_Start.apk.

All 41 patched paths were restored, including clipboard copy/paste formatting,
standard and experimental round camera changes, fixed 30 FPS session setup,
front-camera startup, warmup, camera-switch cuts, bitrate and metadata fixes,
Telegram Plus branding, ARM64 packaging and native build limits.
See docs/baseline/README.md for the complete original change list and
VALIDATION.txt for historical build validation. Tests are in tests/telegram-plus.

This commit restores the APK's source baseline. The foreground-service patch
is separate and is not included in this baseline.

## Signing and rebuilds

The intentional configuration changes from the recovered patch concern signing and credentials:
local signing paths/passwords are replaced by environment variables:
TELEGRAM_PLUS_KEYSTORE, TELEGRAM_PLUS_STORE_PASSWORD,
TELEGRAM_PLUS_KEY_ALIAS and TELEGRAM_PLUS_KEY_PASSWORD.
Legacy signing password properties are removed. No private keystore is committed. The original test key is not available here;
a different key cannot update the installed APK in place.

For personal testing, leaving TELEGRAM_PLUS_API_ID and TELEGRAM_PLUS_API_HASH unset now uses the public sample credentials shipped with upstream Telegram at this source revision, matching the earlier APK. Supply both environment variables to override them with your own developer application. Partial, empty or invalid overrides are rejected. Telegram limits the bundled sample credentials to testing; use your own before distributing a client. TELEGRAM_PLUS_MAPS_API_KEY is optional. Bundled Maps, SafetyNet, OAuth and Huawei identifiers remain removed or replaced by environment configuration. Camera and clipboard behavior remains the recovered baseline.
Firebase push was not configured in the original APK. The standalone build now
uses the client configuration for Firebase project `telegram-plus-bb466` and
`org.patrick.tgplus.web`. Analytics remains disabled. The Google Services Gradle
plugin generates the Firebase resources, and the existing Telegram encrypted
push handler and token registration are retained. The messaging service is not
exported. Server-side sending credentials must also be configured for the same
personal Telegram API application at my.telegram.org; a successful APK build or
FCM token alone does not prove end-to-end message delivery. Service-account
private keys must never be included in this repository or APK.

Validate on the phone with actual Telegram messages while the app is backgrounded,
the screen is locked, and the device has been idle. Check Wi-Fi/mobile transitions
and incoming calls, along with multi-account registration if used.

Each incoming push now owns its completion latch. Repeated or overlapping
callbacks cannot reuse an already completed latch or release another push's
waiter. Invalid OAuth push payloads release their own waiter before returning;
decryption recovery releases it even if network fallback throws. Interrupted
callback waits restore the thread's interrupt flag. These changes preserve the
existing encrypted-push format and notification queue. They do not control
Telegram's outgoing FCM priority or establish real-device delivery latency.
The original README's local signing path is historical; use the variables above.

The GitHub ARM64 debug build has passed full Android compilation, recovered Java checks, signature/package verification and artifact upload. Login configuration was subsequently restored to the original upstream public test defaults; phone login must be tested with the rebuilt APK.
The pure Java tests and XML/patch checks are repeatable locally.

## New installation identity

Standalone builds now use org.patrick.tgplus.web so they install alongside
the older org.patrick.roundcamera.web APK without deleting its local data.
A new permanent RSA-4096 signing key has been created and privately backed up.
The public certificate SHA-256 is:
a11bf05dd7c3d8ca457a5fa1204eea3fd0870d2c47853ffc200d3db7a0afad93
Use the same key for all future updates. The key/passwords are never stored here.
A new installation requires logging in; secret chats and local-only content
remain in the old installation. A signed side-by-side APK has been built; subsequent builds use this same key and package to update it in place.
