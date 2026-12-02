# Privacy

oneCR is built on a simple contract: **your calls are yours and they never leave your phone.**

## What oneCR does

- Stores recordings, transcripts, summaries, tags and search indexes **only** in the app's private storage on your device.
- Processes audio and text **only** on the device, using whisper.cpp and llama.cpp compiled into the app. No cloud inference, ever.
- Exports files **only** when you explicitly share or save them.

## What oneCR does not do

- No analytics, telemetry, crash reporting or tracking SDKs.
- No accounts, no sign-in, no identifiers.
- No network activity while the app is closed — the update check runs once per app open, in the foreground.

## Network access

The `INTERNET` permission is used for exactly three features:

1. **The embedded ADB bridge** — local TLS sockets to this phone's own adbd (Wireless Debugging). Nothing leaves the device.
2. **The in-app updater (v0.3.4, hardened v0.3.7 and v0.3.8)** — read-only GETs to GitHub, at most one per endpoint per app open: `api.github.com/repos/L-Malakar/oneCR/releases/latest`, then (only while earlier steps came up empty) the `releases` API list, and the CDN-fronted `github.com/L-Malakar/oneCR/releases/latest` / `/releases` pages plus the `expanded_assets` fragment for the APK link. The extra sources exist because the unauthenticated API quota (60/h per IP — routinely exhausted behind carrier NAT) and `releases/latest`'s draft/prerelease 404s made single-source checks fail; they are only fetched as fallbacks. The release APK downloads only after you press **Update**. No identifiers, no telemetry, no other endpoints.
3. **Model downloads (M5)** you start from the Model Manager (on-device speech-to-text and summarization models). Every download shows its source URL and is verified against a pinned SHA-256 checksum before use.

If you prefer a zero-network install: sideload models onto the device and import them from storage via SAF (documented in the Model Manager). A build variant with the `INTERNET` permission stripped is planned after v0.1.

## Permissions oneCR requests (and why)

| Permission | Why | Milestone |
|---|---|---|
| `READ_PHONE_STATE` | know when a cellular call starts/ends so detection and auto-record can follow it | **v0.2.0 / v0.3.6** |
| `READ_CALL_LOG` | resolve the phone number and cached contact name of calls after they end (newest row only, read locally) | **v0.2.0** |
| `POST_NOTIFICATIONS` | keep the low-priority detection service notification visible | **v0.2.0** |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_SPECIAL_USE` | run the call-detection foreground service while the app is closed, and the recorder service while a shell capture session runs (specialUse: the app process itself never opens the mic there — the privileged capture process does) | **v0.2.0 / v0.3.6** |
| Notification listener access (special access) | detect ongoing WhatsApp/VoIP calls locally — oneCR reads only the category flag of ongoing call notifications from a fixed allowlist, never notification text | **v0.2.0** |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | survive OEM battery killers so detection/recording is not interrupted | **v0.2.0** |
| `REQUEST_INSTALL_PACKAGES` | the in-app updater: after you press Update, offer the downloaded GitHub-release APK to the system installer (guarded by the per-app "Install unknown apps" grant) | **v0.3.4** |
| `RECORD_AUDIO` | capture the near-end side of VoIP calls (the in-app mix); optional — arming asks for it, and the mix degrades to playback-only when declined | **v0.3.7** |
| `FOREGROUND_SERVICE_MICROPHONE` + `FOREGROUND_SERVICE_MEDIA_PROJECTION` | keep the recorder service in the foreground while a consented VoIP capture session is armed (Android 14 requires the typed service to run before the projection is claimed) | **v0.3.7** |
| `READ_CONTACTS` (optional) | show contact names instead of raw numbers | M4 |
| MediaProjection consent (per session) | capture audio the phone plays while a VoIP call runs (playback capture); Android never grants the protected voice stream itself — the system dialog is shown per armed session | **v0.3.7** |

Everything is requested in context, with an explanation, and can be declined (the
related feature simply stays off — the Permission center in Settings shows live
status for every one of them). There is no `QUERY_ALL_PACKAGES`; oneCR only
declares the few VoIP packages it can watch. The Shizuku bridge needs the
[Shizuku](https://shizuku.rikka.app/) app; oneCR's privileged surface there is a
tiny AIDL shell service (`exec`/`getUid`) you can audit in the source.

## Data removal

Uninstalling the app deletes everything (recordings, transcripts, models, settings). A "delete all data" action in Settings does the same without uninstalling.

## Legal

Recording laws vary by jurisdiction (one-party vs. all-party consent). Use oneCR lawfully and tell the people on the call when you record them. This is not legal advice.
