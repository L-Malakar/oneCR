<div align="center">

<a href="https://github.com/L-Malakar/oneCR">
<img src="docs/branding/logo.svg" width="128" alt="oneCR logo" />
</a>

# oneCR

**Local-first, privacy-focused call recorder for Android with on-device AI transcription and summarization.**

Your calls never leave your phone. No accounts, no cloud, no telemetry — just a clean recording library with local whisper.cpp transcription and llama.cpp summaries.

<a href="https://github.com/L-Malakar/oneCR/releases/download/0.3.23/oneCR-v0.3.23.apk">
<img src="https://img.shields.io/badge/Download-oneCR%20v0.3.23%20APK-2ea44f?style=for-the-badge&logo=github&logoColor=white" alt="Download oneCR v0.3.23 APK" />
</a>

[![Build status](https://github.com/L-Malakar/oneCR/actions/workflows/android.yml/badge.svg)](https://github.com/L-Malakar/oneCR/actions/workflows/android.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android%208%2B%20%28arm64%29-green)](README.md)
[![Version](https://img.shields.io/badge/version-0.3.23-orange)](CHANGELOG.md)
[![PRs Welcome](https://img.shields.io/badge/PRs-welcome-brightgreen.svg)](CONTRIBUTING.md)

</div>

---

## What it does

| Feature | Status |
|---|---|
| **Embedded ADB bridge** — pairs with the phone's own Wireless Debugging (TLS 1.3 + SPAKE2, the same protocol Android's `adb pair` uses); **no extra app needed** | **v0.3.0** |
| **Shizuku bridge** — alternative privilege route for those who already run Shizuku, switchable in Settings | **v0.2.0** |
| **Privilege mode picker** — pick embedded ADB or Shizuku in the wizard or Settings; live health monitoring with repair actions | **v0.3.0** |
| **Cellular call detection** — incoming/outgoing/missed events, caller ID from the call log | **v0.2.0** |
| **VoIP call detection** — debounced notification + audio heuristics for WhatsApp and friends | **v0.2.0** |
| **Light / Dark / System theme** — follows the OS by default, pinnable in Settings; the pin re-themes the whole platform layer (window, bars, dialogs) | **v0.2.1–0.2.4** |
| **Top app bar + notification center** — needs, errors and activity in one place, with an unread badge and a themed panel header | **v0.2.2 / v0.2.4** |
| **One-by-one permission wizard** — every system dialog appears only on an explicit tap | **v0.2.2** |
| **Back navigation that behaves** — back walks your screen history; at the root it asks for a second press before exiting | **v0.2.3** |
| **Modern dashboard** — one gradient command card (brand + live state + start/stop), a 2×2 stat grid, a compact activity feed and a roadmap progress card | **v0.2.5** |
| **The 24×7 watcher survives app close and reboot** — `stopWithTask=false`, notification re-asserted on task removal, boot receiver restarts detection, plus a one-tap battery-exemption card | **v0.2.6** |
| **Smooth animations everywhere + an Animations switch (default on)** — tabs, sub-pages, wizard steps, counters and progress bars move with consistent slide + fade | **v0.2.6** |
| **Modern settings panel** — icon tiles lead every card, segmented theme control, privilege-mode picker, Keep-alive battery card | **v0.2.6 / v0.3.1** |
| **In-app updater** — on every app open oneCR asks GitHub for the latest release; a newer version raises an update page above everything and a notification with **Cancel / Update** actions; Update walks the "Install unknown apps" grant, streams the APK with progress and hands it to the installer automatically | **v0.3.4** |
| **About as its own page** — cut from the Settings list to a standalone page behind the ⓘ icon beside the notification bell | **v0.3.4** |
| **Minimal UI copy** — short labels, one helper line at a time, icon-led rows across the dashboard, settings and About | **v0.3.4** |
| **Manual "Check for updates"** — a row on the About page runs a real GitHub check on demand: spinner, "You're on the latest version", offline retry, or the full update page | **v0.3.5** |
| **Flat minimal design pass** — shadowless stat tiles, unified corner radii and pill chips across dashboard, settings, About and event log; notification center and setup wizard untouched | **v0.3.5** |
| **Green CI** — the workflow rewrite that fixes the zero-jobs instant failures and adds a manual "Run workflow" button | **v0.3.5** |
| **Cellular call recording (M3 capture engine)** — a privileged shell capture process opens the telephony audio sources and streams PCM into the app: auto-record on detected calls (default ON), **Record now** on the Dashboard, a capability probe in Settings and the VOICE_CALL → dual → mic fallback chain | **v0.3.6** |
| **VoIP call recording (dual-path mix)** — an armed MediaProjection session (Settings → Capture → Arm VoIP capture) records internet calls as playback capture + microphone, mixed into one WAV with the raw per-path WAVs kept beside it | **v0.3.7** |
| **An updater that survives carrier NAT** — the release check falls back to GitHub's CDN release page when the unauthenticated API quota is exhausted; "Couldn't reach GitHub" is gone | **v0.3.7** |
| **What's new as GitHub renders it** — release notes in the update page are real markdown now: headings, bold/italic, links, lists, code blocks — with a Read more / Show less control so long notes never dump a wall of text at once | **v0.3.10** |
| **Rate-limit-proof checks with a 30 s budget** — a quota-free ATOM feed supplies the version and the full notes when the REST API is throttled; the whole chain fails fast instead of serial-timeouting for ~100 s | **v0.3.10** |
| **A check that never gives up early** — the updater queries five sources before conceding (API latest → API list → the releases ATOM feed → CDN latest page → CDN releases page), survives `/releases/latest`'s draft/prerelease/stale-404 blind spots, and tells the truth about why a check failed: "no published release" is no longer mislabeled as a network error | **v0.3.8 / v0.3.10** |
| **Roll back oneCR without losing a byte** — Settings → Version carries two clean pages: **Update oneCR** (only newer releases) and **Roll back oneCR** (only older ones), each row one color-coded action plus an ⓘ-style markdown notes button; a downgrade offers **In place — keeps everything** whenever the privilege bridge is live (`pm install -r -d`: no uninstall, data never moves, works on EVERY older version), **Guided — with the rollback helper (Recommended)** — Helper 2.0, a visible guide app with a home-screen icon that stays installed through oneCR's uninstall, holds your backup and the old APK in its own storage, and walks the rollback with one button per step: uninstall oneCR → install the old version → load your data back → clean up — or **Manual — Downloads folder**: the APK and the data backup land in Downloads, the sheet prints the FULL post-uninstall instructions BEFORE anything is deleted, and the freshly installed version opens a **one-tap "Your data is waiting" restore screen**; the restore is never silent, a failed backup stops the rollback, every destructive rollback ends with the phone's own identity check, and the full design lives in [docs/ROLLBACK-PLAN.md](docs/ROLLBACK-PLAN.md) | **v0.3.11–v0.3.23** |
| **Skip on your terms — or not at all** — the update page's **Do not remind me again** checkbox silences update announcements for the version you run (manual checks still answer), and Settings → Version's **Auto Remind** switch flips it back on any time; the update-available page never opens when you are already on the newest release; **Later** probes GitHub first: a still-published version skips, a **pulled** version locks the app into a forced choice — **delete** oneCR with all its data (three warnings) or **update** to any still-available release, newest or old, via the **Other versions** catalog; Settings → Version's **Update oneCR** row goes dull and unclickable while no newer release is known | **v0.3.14–v0.3.20** |
| **A red Danger zone with verified teeth** — Settings → Danger zone wears the error color end to end; **Reset oneCR** wipes every byte of data and restarts the app fresh (three warnings, then the phone verifies you); **Uninstall oneCR** removes the app entirely — and both, plus the rollback's forced uninstall and the discontinued page's delete, end with Android's "Verify it's you" sheet (fingerprint, face, PIN, pattern or password) proving the device's main user is deciding | **v0.3.15** |
| **One design system, enforced** — shared kind/pill chips, icon tiles, section headers and sub-page headers promoted to `core/designsystem`; every screen draws the same shapes instead of four drifting private copies | **v0.3.11** |
| **A wire protocol that matches adbd** — the embedded-ADB codec verified against the AOSP sources: little-endian `amessage`, `magic = command ^ 0xffffffff`, checksum semantics per `A_VERSION_SKIP_CHECKSUM`, the correct `_adb-tls-*` mDNS types; SPAKE2, the pairing header, HKDF and the TLS exporter label verified byte-exact against BoringSSL and `pairing_connection.cpp`; socket leaks on every failure path closed | **v0.3.9** |
| **The audit that made recordings real** — the journal finalize path, the capture-session race, the mixer's dead-path stall, the API-31-only cellular callback on Android 8–10, call-waiting direction, and the two capture switches that moved nothing are all fixed; the capture diagnostics card gained a **live input-level meter** | **v0.3.9** |
| **About rows open their own pages** — Privacy → PRIVACY.md, License → LICENSE, Build → Releases; plus Developer and Report-a-bug rows | **v0.2.6** |
| **Top-bar home button + wizard Skip on re-run only** — the logo always returns to the Dashboard; the wizard's Skip appears only when re-run from Settings, never on first launch | **v0.2.6 / v0.3.1** |
| Recordings library with player, tags and local full-text search | M4 |
| On-device transcription (whisper.cpp, multilingual) | M5 |
| On-device call summaries (llama.cpp, Qwen2.5-1.5B default) | M5 |
| Local export (TXT / SRT / VTT / MD / JSON / audio) | M4 |
| Model manager (download with checksum verification, or sideload via SAF) | M5 |

**v0.3.23 rebuilds the rollback from zero around one working plan ([docs/ROLLBACK-PLAN.md](docs/ROLLBACK-PLAN.md)): the helper app returns as Helper 2.0 — a VISIBLE guide with a home-screen icon and one button per step (uninstall oneCR → install the old version → load your data back → clean up), holding your backup and the old APK in its own storage where they survive the uninstall on every Android version — and the MANUAL way is its equal: the full post-uninstall instructions print BEFORE the uninstall, and the freshly installed version opens a one-tap "Your data is waiting / Your data arrived" restore screen (direct load where the grant allows, system file picker everywhere else — no permission needed on any Android). The old silent restore push is back on the wire (v0.3.17–v0.3.21 protocol, byte-compatible) but now lands as a visible one-tap screen; the "Start fresh" dismissal can no longer hide a backup forever (Settings → Roll back → "Restore a data backup" always works); and the release discipline stands: README download button, changelog and release notes update with every single release.** **v0.3.22 retires the rollback helper app and puts YOU in control: the step-by-step rollback is three numbered steps, each with its own button, tapped one after one — 1. DELETE the version already installed, 2. CHECK the permissions, 3. INSTALL the selected rollback version and LOAD the data from the .zip — and the freshly installed old version opens a "Finish your rollback" wizard whose two buttons run steps 2 and 3, fixing the silent-restore miss that made the data "not load" in the old version. v0.3.17 finishes the rollback data promise and tunes the updater: the "Automatic — keeps your data" bridge way is gone by request — rollback is **Helper app (Recommended)** or **Manual**, both take a full data backup first, and the helper now COURIERS that backup back into the reinstalled app, which restores it automatically and restarts into your recordings (a failed backup stops the rollback; the Settings "Restore a data backup" entry is no longer needed and removed); the helper (v1.3) fixes its post-uninstall "App not found" stall (settled installer open, singleTask, result-aware retries); the update page never opens when you are already current; **Auto Remind** lands in Settings → Version as the way back from "Do not remind me again"; and the Settings + notification pages keep their scroll position like everything else. v0.3.16 makes rollback as safe as updating: the privilege bridge can now run `pm install -r -d` — an in-place downgrade that keeps every byte of data, offered as the recommended "Automatic — keeps your data" way — and when an uninstall is still unavoidable (no bridge), oneCR archives all app data into Downloads first and Settings → Version gains "Restore a data backup"; the version lists split into an Update page (only newer) and a Roll back page (only older), the notification center grew All / Action needed / Errors / Activity tabs, the event log asks before clearing, every scrolling surface keeps its position, rollback verifies you before the destructive part, and the helper (v1.2) requests its grant early, persists its dance state and auto-resumes after the uninstall via a system-broadcast receiver. v0.3.15 turns the Danger zone red and verified: a new Reset oneCR factory reset joins the uninstaller, every destructive action ends with the phone's own "Verify it's you" check (fingerprint, face, PIN, pattern or password), the rollback helper went invisible — no home-screen icon, it runs the whole downgrade dance by itself and deletes itself when done — and the update surfaces were decluttered (one color-coded action per version row, the blocked card's four stacked actions collapsed to one button plus two quiet options). v0.3.14 teaches the updater to know when your version was pulled (Later probes GitHub, a discontinued build forces delete-or-update), adds the Do-not-remind-again checkbox and honest Update/Roll back labels, and drops the direct-install test option; v0.3.13 made the rollback's forced uninstall user-picked (helper app / manual) and added a full in-app uninstaller; v0.3.12 made the rollback feature actually complete the install; v0.3.11 added the escape hatch and unified the design system; v0.3.10 polished the updater.** Cellular calls capture through the
privileged shell bridge (v0.3.6 — auto-record on by default, Record now on the
Dashboard, a capability probe in Settings). Internet calls record through
the in-app dual-path mix (v0.3.7 — arm it in Settings → Capture, keep the
call on speakerphone; the honest limits are documented below and in the app).
The updater checks four GitHub sources in sequence before admitting
defeat, and reports the real reason — a reachable GitHub with no published
release, or a network that never reached GitHub at all. v0.3.9 re-verified
the embedded-ADB wire protocol against the AOSP sources, fixed the journal
finalize path (recordings now actually finalize), the session race, the
mixer's dead-path stall, cellular detection on Android 8–10, and the stuck
capture switches — and completed M3's diagnostics with a live input-level
meter. What is *not* here yet: the recordings library, search and export
(M4), on-device AI (M5).

## Why oneCR is different

- **Local-first by architecture.** The only network traffic is the model download *you* explicitly start. Everything else — audio, transcripts, summaries, search — stays on the device. See [PRIVACY.md](PRIVACY.md).
- **No root, no PC, no extra daemon.** Since v0.3.0 oneCR pairs with your phone's own Wireless Debugging (the Android 11+ pairing protocol, implemented on-device in Kotlin: SPAKE2 over edwards25519 + TLS 1.3 + AES-128-GCM) — the privileged route that needs no third-party app. Prefer [Shizuku](https://shizuku.rikka.app/)? Switch modes in Settings.
- **Auditable privileged surface.** The shell side is tiny and readable: a Shizuku AIDL service with `exec`/`getUid` — the embedded-ADB path runs the same minimal commands over adb.
- **One-command builds.** `build.bat` on Windows checks the environment, generates a local signing keystore on first run, compiles everything and publishes `oneCR\Android\oneCR-v<version>.apk`.
- **Tested protocol and capture stack.** The pairing and shell protocol layers are covered by cross-validated unit tests (SPAKE2 against an independent reference implementation, RFC 5869 HKDF vectors, end-to-end TLS pairing/shell mocks); the capture chain, mixer math (including the v0.3.9 dead-path survivor semantics) and update-checker fallback join them — 200 green unit-test runs across the modules (v0.3.10 adds the markdown engine and the ATOM-fallback chain to the set).

## Quick start (Windows)

```bat
git clone https://github.com/L-Malakar/oneCR.git
cd oneCR
build.bat
```

Prerequisites: **JDK 17+** (`JAVA_HOME` set or `java` on PATH) and the **Android SDK** (installed by Android Studio, or `ANDROID_HOME`). The first run generates `.signing\onecr.jks` — keep that folder; it is what lets future builds install as updates instead of reinstalls.

Options:

```bat
build.bat --clean     :: wipe outputs before compiling
build.bat --debug     :: build the debug APK
build.bat --install   :: install the finished APK over adb
build.bat --help
```

Linux/macOS: `./gradlew :app:assembleDebug`.

## Installing a prebuilt APK

Grab `oneCR-v<version>.apk` from [Releases](https://github.com/L-Malakar/oneCR/releases) (or the `oneCR/Android/` folder after a local build) and open it on your phone:

1. **Android 8.0 or newer is required to install** (API 26+). The embedded-ADB privilege bridge needs **Android 11+** — the app checks that at runtime and shows a clear message, instead of refusing to install.
2. Allow **"Install unknown apps"** for the browser/file manager you install from (Settings → Apps → Special access → Install unknown apps).
3. Download the APK with a **browser**, not a chat app — WhatsApp/Telegram re-encode or truncate APK attachments, which really does produce a "problem parsing the package" error. Check the file size against the release page before installing.
4. **Updating from v0.3.x:** installs in place — the release keystore is stable from v0.3.0 onward (and versionCode 31 is higher). **Updating from v0.2.x or earlier:** that keystore was rotated at v0.3.0 (the previous one was lost with the build machine), so Android refuses an in-place update once — uninstall the old version first, then install v0.3.23. If you build from source with your own `.signing/` folder, updates install in place instead. From v0.3.4 on, the app's built-in updater can carry you to every future release by itself.
5. Verify the download if the installer says the package is corrupt: compare the file's SHA-256 with the one printed on the release page (`certutil -hashfile oneCR-v0.3.23.apk SHA256` on Windows). A truncated download is the most common cause of that error.
6. Some OEM ROMs (MIUI/ColorOS) block sideloads under "Install via USB" or Play Protect warnings — approve the install when prompted or temporarily disable Play Protect scanning (details in [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md)).

## Rollback data backup — from which version?

A rollback must UNINSTALL oneCR first (Android refuses a downgrade in
place), and the uninstall deletes every byte of app-private data. The
data-backup system archives databases, preferences and the whole private
files tree (recordings, logs, models, the embedded-ADB identity) into
`oneCR-data-backup-<version>-<timestamp>.zip` in Downloads BEFORE anything
is deleted — and, for the guided way, a second copy rides into the rollback
helper's own private storage, the one place that survives oneCR's uninstall
on every Android version and stays readable no matter what scoped storage
does to Downloads files.

**v0.3.23 restored the data with ONE tap on every route** — the design
contract lives in [docs/ROLLBACK-PLAN.md](docs/ROLLBACK-PLAN.md):

- **Guided way (Helper 2.0)** — the helper hands the backup straight to the
  freshly installed old version (the v0.3.17–v0.3.21 wire protocol,
  byte-compatible): v0.3.23+ show a "Your data arrived — Load my data"
  screen, v0.3.17–v0.3.21 restore automatically.
- **Manual way** — the freshly installed version finds the waiting archive
  and shows "Your data is waiting": direct load where the storage grant
  allows (Android 8–12), the system file picker everywhere else (no
  permission on ANY Android version).
- **Always open** — Settings → Roll back → **Restore a data backup** loads
  any archive any time; a "Start fresh" dismissal never hides the backup
  forever.

| Rollback target | Guided (helper push) | Manual restore |
| --- | --- | --- |
| **v0.3.23+** | **yes — one-tap "Your data arrived" screen** | **yes — one-tap "Your data is waiting" screen** (grant where it helps, SAF picker everywhere) |
| v0.3.22 | opens its own Finish-rollback wizard | yes — its wizard (permission step + SAF picker) |
| v0.3.20–v0.3.21 | **yes — automatic restore (old protocol)** | yes — hardened routes (sweep + "Restore a data backup") |
| v0.3.17–v0.3.19 | **yes — automatic restore (old protocol)** | best-effort sweep only |
| v0.3.16 and older | **cannot load data** (no restore code exists — warned in red BEFORE the uninstall; the backup stays safe in the helper and Downloads until any v0.3.17+ is installed) | none |

**The IN-PLACE way (v0.3.21) stays the fix for the table's last row.** With
a connected privilege bridge the rollback chooser leads with **"In place —
keeps everything"** — the shell runs `pm install -r -d`, Android replaces
the package **without uninstalling it**, and the data directory is never
touched. No backup restore is needed because nothing moves; the app user
left comes back to the app exactly as they left it, on **any** older
version — v0.3.7 included. Use the guided or manual way when no bridge is
available.

**The rollback helper is BACK in v0.3.23 as Helper 2.0** — no longer the
v0.3.15–v0.3.21 invisible automaton: it has a launcher icon (findable after
oneCR is gone), a four-step checklist with one button per step, live state
from the system's own package broadcasts, and it never runs, installs or
deletes anything without your tap. oneCR carries its APK inside itself
(offered offline when you pick the guided way), it ships beside the main
APK as `oneCR-rollback-helper-v2.0.apk`, and it replaces any leftover
v1.x install automatically — same package id, higher versionCode.

## Setting up the embedded ADB bridge

No extra app — oneCR pairs with the phone's own Wireless Debugging, exactly like `adb pair` does from a PC:

1. Open oneCR → setup wizard (or Settings → Maintenance → **Re-run startup**) → **Privilege bridge** → *Embedded ADB*.
2. Enable **Developer options → Wireless debugging**.
3. Tap **"Pair device with pairing code"** and keep the dialog open.
4. Type the 6-digit code into oneCR and press **Pair** (press **Search** first and oneCR finds the pairing port for you via mDNS).
5. Done — oneCR reconnects automatically after reboots as soon as Wireless debugging and Wi-Fi are on again. If pairing fails, type the port from the dialog manually and make sure both devices are on the same Wi-Fi.

Constraints (same as every embedded-ADB recorder): Developer options stay enabled, the phone joins Wi-Fi once after a reboot, and on OPPO/OnePlus/Realme also enable "Disable permission monitoring". See [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md).

## FAQ

**Does oneCR record calls yet?** Yes. Cellular calls record through the privileged shell bridge since v0.3.6 (auto-record is on by default). Internet calls (WhatsApp etc.) record since v0.3.7 through the armed MediaProjection + microphone mix — with honest limits: Android never exposes another app's voice stream to playback capture, so the far end reaches the mix acoustically (speakerphone recommended) and some devices silence the mic while the VoIP app itself captures. The roadmap is [docs/ROADMAP.md](docs/ROADMAP.md).

**What changed in v0.3.23?** The rollback was rebuilt from zero, plan first ([docs/ROLLBACK-PLAN.md](docs/ROLLBACK-PLAN.md)) — because v0.3.22 put the step buttons INSIDE the app that step 1 uninstalls, and the user was stranded mid-rollback. Now: **Guided — with the rollback helper (Recommended)** — Helper 2.0 is a visible guide app with a home-screen icon; before anything is deleted it receives your data backup and the old APK into its own private storage (the only place that reliably survives the uninstall), then walks you through four explicit steps — **1. Uninstall oneCR** (Android's own dialog), **2. Install the old version** (the helper's own held APK), **3. Load your data back** (handed straight to the new install; v0.3.17–v0.3.21 auto-restore, v0.3.23+ one-tap "Your data arrived"), **4. Clean up** (optional, never automatic). And **Manual — Downloads folder** is its full equal: the sheet prints the COMPLETE post-uninstall instructions BEFORE the uninstall fires, and the freshly installed version opens a one-tap **"Your data is waiting"** restore screen — direct load with the storage grant on Android 8–12, the system file picker on 13+ (no permission needed anywhere). The old silent restore push returned on its original wire format but now lands visibly, "Start fresh" can no longer hide a backup forever (Settings → Roll back → "Restore a data backup" always works), and every release from now on updates the README download button, the changelog and the release notes together. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.22?** The helper app retired — and the rollback became something you can SEE and CONTROL. The helper's automation kept failing on real devices (the "App not found" installer error after it opened, APK leftovers on the device, pushed restores that silently missed the freshly installed app), so it is gone from the build, and its replacement is the **step-by-step rollback**: three numbered steps, each with its own button, tapped one after one — **1. DELETE the version already installed**, **2. CHECK the permissions**, **3. INSTALL the selected rollback version and LOAD the data from the .zip file**. Step 1 runs in the sheet (it still waits for the Downloads data backup to land first); the freshly installed old version opens a **"Finish your rollback" wizard** whose two buttons run steps 2 and 3 — and that wizard is the real fix for "the data can not load in the old version": the old restore was a SILENT startup sweep that quietly found nothing whenever the fresh install lacked the Downloads read grant (every Android 10+ reinstall), while now the missing permission is an explicit button with a green check, the restore only runs when tapped, and where Android hides Downloads entirely (Android 13+) the wizard opens the system file picker instead, which needs no permission on any version. The retired helper no longer ships, a leftover install from an older release gets a one-tap removal card, and once the data is back the leftover rollback APK is cleaned from Downloads best-effort. See [Rollback data backup — from which version?](#rollback-data-backup--from-which-version) for the release support table. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.21?** The rollback's last hard case — **the backup zip could not load in the old version** — got its real answer. The root cause is physics: a rollback target older than v0.3.17 has no restore code, so no push, mirror or retry can ever make it read a zip. The fix is the **IN-PLACE way**: whenever the privilege bridge is connected, the way-chooser now leads with **"In place — keeps everything (Recommended)"** — the shell runs `pm install -r -d`, Android replaces the package **without uninstalling it** (an update in reverse), the data directory is never touched, and **nothing needs restoring at all** — it works on every older version, v0.3.7 included. Alongside it: the **Helper way no longer saves an APK into your Downloads folder** (it downloads into oneCR's private storage and the helper carries it — no leftovers, no stale download notification to tap after the dance); the **helper (v1.5) installs the saved APK through a PackageInstaller session** — the APK bytes go straight into the system's staging area, so the "App not found" error after the helper opens is gone for good; and when the rollback target really cannot restore (older than v0.3.17), the **helper keeps the backup and explains when it comes back** — updating to v0.3.20 or newer restores it automatically — instead of pushing into an app that cannot read it and deleting itself. See [Rollback data backup — from which version?](#rollback-data-backup--from-which-version) for the release support table. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.20?** The backup round-trip got finished. The storage permission now **asks again on every Roll back tap** after a first denial ("Storage access needed first" — Grant, or App settings once Android stopped asking). If you do not want a backup at all, a **"Don't create a data backup"** checkbox appears in the warning dialog and the final confirm turns into the explicit **"Yes, roll back WITHOUT backup"** data-loss acknowledgement. Every rollback now leaves **exactly one** `oneCR-data-backup-*.zip` in Downloads — old ones are deleted before the fresh archive is written, and the archive is always rebuilt from your data as it is right now. Loading the backup into the old version — the hard half — now has three routes: the helper **mirrors the archive into public Downloads** after the rollback lands, its restore push **retries five times** and stays alive a full minute, and the rollback sheet gained **"Restore a data backup"** — a system-file-picker door that needs no permission on any Android. Rolling back now returns the app to **exactly where you left it**, like an update; and if the version you pick is too old to restore a backup (v0.3.18 and older), the sheet **warns in red and confirms before deleting anything**. See [Rollback data backup — from which version?](#rollback-data-backup--from-which-version) for the release support table. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.19?** The rollback backup finally ran clean — and the app stopped wiggling. v0.3.18's backup still died on **"no current ZIP entry"**: the Downloads archive was re-wrapped in a fresh zip writer with no entry open, so every backup failed and the rollback stopped. It is a plain byte copy now (plus a staging-zip integrity check that rebuilds a truncated archive instead of shipping it), so the backup lands and the rollback proceeds. The rollback page's notes button says **"About v…"** for old versions instead of the absurd "What's new in v…"; **Embedded ADB** in Settings' Privilege bridge is **dull and unclickable where the OS can't support it** (Android 10−, matching the wizard); **Re-run startup confirms itself** before it opens the wizard; the **Capture zone opens folded** — one "Call capture ›" header, toggles revealed inside on tap; and a layout-stability pass pins every dynamic text to a fixed line budget with ellipsis, so state changes swap words **without reflowing the page**. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.18?** The rollback backup stopped failing on Android 8–9. The "Backup failed: … (Permission denied)" error that stopped every rollback there was a permission the app declared but never asked for — the rollback sheet now **requests storage access when it opens**, keeps a visible **Grant storage access** row (plus **Open app settings** after a denial) until the grant is in, and the failure message names the fix instead of the raw error. Settings gained a **Maintenance** section with an always-available **Re-run startup** button (the wizard still offers Skip), **Update oneCR** in Settings → Version is **dull and unclickable while no update exists** ("vX is ready to install" once one is found), the notification center **lost the useless Mark read button** (opening the center already marks everything seen), and **docs/release-notes keeps only the latest release's markdown** — the one uploaded to GitHub. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.17?** Rollback lost an option and gained a guarantee. The **"Automatic — keeps your data"** bridge way is gone (by request): the chooser is **Helper app (Recommended)** or **Manual — Downloads** — and BOTH now work like this: oneCR archives all your data into a zip in Downloads AND hands a copy to the rollback helper, only then comes the uninstall; when the older version is installed again, the helper hands the archive back and oneCR **restores it automatically and restarts** — you keep every recording. If the backup fails, the rollback stops. The separate **Restore a data backup** Settings entry is gone (the restore happens on its own). The **helper (v1.3) fixed the "App not found" error** that appeared after the uninstall — the installer now opens settled (1.6 s), through the precise install intent, with result feedback and a retry. The **update-available page never opens when you are on the latest version** (opening Update oneCR just says you're current), **Auto Remind** in Settings → Version undoes "Do not remind me again", and the **Settings and notification pages keep their scroll position** after switching pages. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.16?** Rollback became safe. A downgrade can now run like an update: when your privilege bridge is healthy, the rollback chooser offers **Automatic — keeps your data** — the shell installs the older version OVER the running one (`pm install -r -d`), so recordings, settings and logs are simply still there. When there is no bridge, the helper and manual routes still work — but now oneCR **backs your data up to Downloads first** (`oneCR-data-backup-<version>-<timestamp>.zip`) and **Settings → Version → Restore a data backup** unpacks it into any newer build. **Update oneCR and Roll back oneCR are separate pages** (newer-only / older-only), **rollback verifies you** before the destructive part, the **notification center grew category tabs** (All / Action needed / Errors / Activity), **the event log asks before clearing**, **every list keeps its scroll position**, and the **helper v1.2** asks for its install grant early, survives process death and auto-resumes the dance after the uninstall. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.15?** The Danger zone got serious. It is **red** now — header, tiles, borders — so destructive options can't be mistaken for settings. It gained **Reset oneCR**: a factory reset that keeps the app installed — three warning dialogs, then your phone verifies it's you, then every recording, setting, log and model is wiped and oneCR restarts from zero through first-run setup again. And **verification came to every destructive action**: uninstalling (Danger zone or the discontinued page), resetting, and the rollback's forced uninstall all end with Android's own **"Verify it's you"** sheet — fingerprint, face, PIN, pattern or password, whatever your phone is locked with; a device with no lock screen at all skips it (everything was already warned about). The **rollback helper went invisible**: no home-screen icon, no Recents entry — oneCR starts it, it runs the uninstall → installer dance by itself, and it opens its own uninstall dialog when the rollback is done. The update surfaces were decluttered: one color-coded action button per version row (tonal **Update**, red-outlined **Roll back**), the blocked card's four stacked actions collapsed to one button plus two quiet options, the update footer's checkbox became one clickable block, and **Other versions** now only appears where it belongs — the forced discontinued page. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.14?** The updater grew a conscience. The update page has a **Do not remind me again** checkbox — tick it, the Update & install button greys out, press Later and update announcements stop for the version you run (manual checks from About still answer; a different build restores them). **Later now probes GitHub first**: if the version you are using is still published, it skips as before; if it was pulled, a forced **discontinued** page appears — delete oneCR with all its data (behind three warnings) or update to any still-available release via the new **Other versions** catalog, reachable from the forced page too. The rollback rows label their real action — **Update** for newer releases, **Roll back** for older ones — and the **Direct install** test option was removed (it could only ever fail). Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.13?** Three things. **The rollback gained a way-chooser:** an older version can only come back after an uninstall (Android's rule), so after the two warnings oneCR now asks WHO runs that uninstall — the **Helper app** (a tiny second app, bundled inside the main APK at 26 kB, that saves the old APK in its own storage, uninstalls oneCR, then opens the old installer by itself — the most automatic route) or the **Manual** way (the APK waits in Downloads; oneCR offers the uninstall; you tap the file or the download notification afterwards). The helper installs once from the sheet and stays for future rollbacks. **An uninstaller moved in:** Settings → Danger zone → Uninstall oneCR runs three warning dialogs (exactly what gets deleted, a last reminder that nothing can be recovered, the final ask) before Android's own uninstall dialog removes the app and all its data. **A manual-route upgrade:** the blocked-install card gained **Open Downloads** and a one-tap "do it with the helper instead" switch. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.12?** The rollback feature completes: v0.3.11 could download any published version but older APKs died on Android's "App not installed" error. Now every rollback is pre-flighted (versionCode + signing certificates, before any installer opens); a blocked install renders a guided card that explains the rule, prices the uninstall honestly (all recordings and settings — app-private storage), and offers **Uninstall & continue** in one tap, with the APK already saved to the public Downloads folder and the system's "oneCR v<x> downloaded" notification surviving the uninstall. Every version row gained a **More** button that renders its release notes as GitHub-style markdown, and the download bars (sheet, update page, system notification) all name their version. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.11?** A rollback escape hatch and a design-system sweep: Settings → Version now lists every release ever published on GitHub and installs any of them — behind a two-step warning (what a downgrade costs, then an explicit final confirmation), since downgrading is the one update Android won't let you undo in place. The same pass closed every screen that still drew outside the shared design kit: the event-log and permission-center headers match the About/notification pattern, the chips, icon tiles and section headers come from one component set instead of four drifting copies, permission counts derive from the snapshot instead of a hardcoded "5", and the update page's What's-new label, radii and paddings now match the rest of the app. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.10?** The update experience: "What's new" renders the release body as real markdown (GitHub-style headings, lists, links, code) with a Read more / Show less control, the update page got a clean modern redesign with pinned install actions, the check gained a quota-free ATOM-feed source (so notes arrive even when the API is rate-limited) and a 30 s budget, the update/About/notification pages now respect the system bars — and a full-code review fixed ten real bugs: the recording service no longer stops itself on startup, a failed session no longer parks it forever, the session-claim race can no longer clobber a live recording, the VoIP source no longer leaks its mic, the post-call enrichment can no longer blank out a fresh call, the adb stream ACKs are serialized, the Shizuku path now honors the granted sample rate, and the updater's cancellation holes are closed. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.9?** A full-code audit: the recording journal's finalize path was fixed (recordings finally finalize instead of being swept to orphaned), the capture-session race and the mixer's dead-path stall are gone, cellular detection works again on Android 8–10 (the API-31 callback used to kill it at construction), call waiting no longer flips the call direction, the capture switches actually move, the embedded-ADB wire protocol now matches the AOSP spec (little-endian, correct magic, correct mDNS types), and the capture diagnostics card gained a live input-level meter — M3 is complete. Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.8?** The update check hardened into a four-source chain (API `releases/latest` → API `releases` list → CDN latest page → CDN releases page), so a rate-limited API, a draft/prerelease newest release or a stale CDN 404 can no longer fail the check; failures now say *why* ("no published release" vs. "couldn't reach GitHub"). Full history: [CHANGELOG.md](CHANGELOG.md).

**What changed in v0.3.7?** VoIP dual-path capture (arm it in Settings → Capture; playback + mic mixed into one WAV, raw per-path WAVs kept), the `PcmMixer2` mixer and the `PcmSource` unification of shell and VoIP sessions, plus the first "Couldn't reach GitHub" fix (CDN release-page fallback after the API quota). Full history: [CHANGELOG.md](CHANGELOG.md).

**What does the in-app updater send anywhere?** Read-only GETs against GitHub only — `api.github.com/repos/L-Malakar/oneCR/releases/latest`, then (only when that API's unauthenticated quota is exhausted — common behind carrier NAT) the `releases` API list and `github.com/L-Malakar/oneCR/releases/latest` / `/releases` pages on GitHub's CDN — plus the APK download only after you press Update. No identifiers, no telemetry, no other endpoints. See [PRIVACY.md](PRIVACY.md).

**Root needed?** No. The embedded ADB bridge uses the same Wireless Debugging pairing your PC's `adb pair` uses; Shizuku is optional, not required.

**Is my call content sent anywhere?** No. oneCR has no servers and requests no cloud permissions; the `INTERNET` permission exists only to open local TLS sockets to your phone's own adbd, for the updater's read-only release check, and (in M5) for model downloads you start. See [PRIVACY.md](PRIVACY.md).

**Why is the APK bigger than v0.2.x (~9.5 MB vs ~1.5 MB)?** The bundled BoringSSL (Conscrypt) ships native TLS libraries for each ABI — that is what makes the on-device pairing possible without any external app.

## Project structure

```
oneCR/
├── build.bat                  one-command Windows build
├── app/                       Compose UI, navigation, app wiring
├── core/                      shared model / utilities / design system
├── feature/                   onboarding (setup + pairing), library, settings screens
├── privilege/                 embedded-ADB bridge (v0.3.0) + Shizuku bridge (v0.2.0)
├── service/                   call detection (v0.2.0) + capture engine/recording service (v0.3.6–0.3.7)
├── data/                      JSONL event log + settings (v0.2.0), Room (M4), model storage
├── ai/                        whisper.cpp + llama.cpp JNI wrappers, pipeline
├── third_party/               pinned native dependencies (added at M5)
├── docs/                      architecture, roadmap, compatibility, branding
│   ├── branding/              logo.svg, logo-flat.svg, PNG exports
│   └── release-notes/         GitHub release body — latest release only
└── CHANGELOG.md               full release history
```

The full engineering plan, privilege model and database schema live in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md); the milestone plan is in [docs/ROADMAP.md](docs/ROADMAP.md).

## Device compatibility

The APK installs on Android 8+; detection works on Android 8+. Cellular shell capture (v0.3.6) follows the **Android 11+** privilege bridge; the VoIP mix (v0.3.7) needs **Android 10+** and is armed per session. Behavior varies by OEM — see [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md) for known constraints and how to add your device. Highlights: on OPPO/OnePlus/Realme enable "Disable permission monitoring"; on aggressive OEMs (MIUI/OxygenOS/One UI) exclude oneCR from battery optimization and allow auto-launch. Since v0.3.0 the privilege bridge needs only **Wireless debugging** — no Shizuku app required.

## Developer

Built by **Lalmohan Malakar** — [@L-Malakar](https://github.com/L-Malakar).

Found a bug? [Open an issue](https://github.com/L-Malakar/oneCR/issues/new?template=bug_report.md) (a `bug_report.md` template will guide you), or PRs are always welcome — see [CONTRIBUTING.md](CONTRIBUTING.md).

## Legal notice

Call-recording consent laws differ by country and region (one-party vs. all-party consent). oneCR is intended for **personal, lawful use** — check your local regulations before recording, and respect the privacy of the people you talk to. Nothing here is legal advice.

## Credits and inspiration

- [CallVault](https://github.com/madkongo/CallVault) / [ShizuCallRecorder](https://github.com/kitsumed/ShizuCallRecorder) — the shell-privilege call recording approach and embedded-ADB pattern
- [BCR](https://github.com/chenxiaolong/BCR) — reference for capture source behavior and per-device quirks
- [whisper.cpp](https://github.com/ggml-org/whisper.cpp) and [llama.cpp](https://github.com/ggml-org/llama.cpp) — on-device inference engines
- [Shizuku](https://shizuku.rikka.app/) — privilege bridge API
- [Conscrypt](https://github.com/google/conscrypt) — the TLS stack that exposes `SSL_export_keying_material` on-device

## License

[MIT](LICENSE) — Copyright (c) 2026 Lalmohan Malakar
