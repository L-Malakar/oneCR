# Changelog

All notable changes to oneCR are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project versioning
is `MAJOR.MINOR.PATCH` from `gradle.properties` (`VERSION_NAME`).

## [0.3.23] — 2026-12-10

The rollback system rebuilt from zero, plan first. v0.3.22 was the worst
version for one structural reason: its step buttons lived INSIDE the app
that step 1 uninstalls — the moment the user confirmed the uninstall, the
guide vanished and they were stranded mid-rollback. v0.3.23 starts with the
working plan ([docs/ROLLBACK-PLAN.md](docs/ROLLBACK-PLAN.md)) and rebuilds
the whole system on its two irreversible lessons: a rollback needs a guide
that SURVIVES the uninstall, and that guide must never automate what the
user cannot see.

### Added
- **The working plan** — `docs/ROLLBACK-PLAN.md`: the goal, the immutable
  Android constraints (downgrade block, uninstall data wipe, scoped-storage
  orphaning, no cross-app private writes), the two-way architecture, the
  restore contract, the honest compatibility matrix, the acceptance test
  every release must pass, and the standing release-discipline rule.
- **Guided way — Helper 2.0, the visible rollback guide.** The helper app
  returns (`:rollback-helper`, package `com.lmalakar.onecr.rollbackhelper`,
  versionCode 7 / v2.0 — replaces any v1.x leftover) rebuilt as the opposite
  of the v0.3.15–v0.3.21 automaton: a launcher icon you can find AFTER
  oneCR is gone, a four-step checklist with ONE BUTTON PER STEP, live state
  from the system's own PACKAGE_REMOVED/PACKAGE_ADDED broadcasts, and
  nothing — nothing — runs without a tap. Before anything destructive oneCR
  HANDS-OFF the rollback APK + the data backup into the helper's own
  private storage (read-granted through the FileProvider, verified
  non-empty); the helper then walks: 1. uninstall oneCR (Android's own
  dialog), 2. install the old version (the helper's held APK), 3. load the
  data back (launched into oneCR with the backup's content URI), 4. clean
  up (delete the held files; uninstall the helper — both optional, never
  automatic). The helper APK ships inside the main app (offline install
  from assets) and beside it as `oneCR-rollback-helper-v2.0.apk`.
- **The one-tap restore screen** — replaces v0.3.22's two-step
  "Finish-rollback wizard" with one purpose: "Your data is waiting / Your
  data arrived". One primary **Load my data** button; a permission card
  only where the grant actually helps (Android 10–12 with an unreadable
  archive); the system file picker as the always-available route (no
  permission on any Android version); "Start fresh" as the honest way out.
- **The restore push is back — visible.** MainActivity again speaks the
  v0.3.17–v0.3.21 launch-extras protocol
  (`…rollbackhelper.extra.RESTORE_URI` / `RESTORE_VERSION`, identical
  strings), so Helper 2.0 restores any helper-aware oneCR ever shipped —
  but on v0.3.23+ the push raises the "Your data arrived" screen instead of
  restoring silently. Deduped by intent hash; guarded by the idempotence
  marker.

### Changed
- **The way chooser** now offers three honest ways for an older target:
  **In place — keeps everything** (while a bridge is live), **Guided — with
  the rollback helper (Recommended)** and **Manual — Downloads folder** —
  each description states exactly who holds the lifeline and what happens
  after the uninstall. `RollbackMethod`'s `STEP_BY_STEP` became `MANUAL`,
  and `HELPER` returns.
- **The manual panel prints the FULL post-uninstall instructions BEFORE
  step 1 fires** — open Downloads, tap `oneCR-v<x>.apk`, confirm, open
  oneCR, tap Load my data — because after the uninstall this app cannot
  say another word.
- **"Start fresh" no longer hides a backup forever.** The dismissal still
  stops the wizard from nagging, but Settings → Roll back → **Restore a
  data backup** lists any archive any time — the manual door never closes.
- **The support matrix is honest in-app**: rolling back to a target older
  than v0.3.17 (no restore code at all) triggers the red data-loss warning
  BEFORE anything is deleted; the backup stays safe (helper + Downloads)
  and any v0.3.17+ install loads it later.
- The v0.3.22 "retired helper" cleanup card is gone — a leftover helper is
  an UPDATE target now, not garbage.
- Version 0.3.23 (versionCode 31).

### Fixed
- **"The data can not load in the old version" — the structural fix.** The
  restore now has a reader-independent courier (the helper's own storage)
  and a permission-independent route (SAF picker) on every Android version,
  and every failure surfaces on a screen with a retry button instead of a
  silent sweep finding nothing.
- The guided hand-off works from both download pipelines: the private APK
  is ensured via the DownloadManager URI when the system download path
  skipped it.

See [docs/ROLLBACK-PLAN.md](docs/ROLLBACK-PLAN.md) for the full design and
the acceptance test.

## [0.3.22] — 2026-12-10

The helper retires; the user takes over — one button per step. v0.3.21's
report was three leftovers: the helper's automation still fails on real
devices, an APK still sits on the device afterwards, and a manual
uninstall-reinstall still ends with "the data can not load". The answer
this time is not another automation patch — it is the opposite. The helper
app is REMOVED from the build entirely, and its dance is replaced by the
**step-by-step rollback**: three numbered steps, each with its own button,
tapped one after one — exactly what was asked. And the "data can not load"
case gets its honest fix: the old restore was a SILENT startup sweep that
quietly found nothing whenever the fresh install lacked the Downloads read
grant (every Android 10+ reinstall — the archive is orphaned scoped
storage); now the missing permission is an explicit step with a button,
the restore runs only when its button is tapped, and where Android hides
Downloads entirely (13+) the wizard opens the SAF file picker, which needs
no permission on any version.

### Added
- **The step-by-step rollback (the helper's replacement)** — for an older
  target the way-chooser now offers **"Step by step — you tap each step
  (Recommended)"** (next to the in-place way when a bridge is live). After
  the download and the data backup land, the sheet renders THREE numbered
  step cards instead of any hand-off: **1 · Delete the version already
  installed** (the red button — it waits for the backup gate, then opens
  Android's own uninstall dialog), **2 · Check the permissions** and
  **3 · Install the rollback version & load the data** (the card spells out
  the manual install between the steps: tap `oneCR-v<x>.apk` in Downloads).
  Steps 2 and 3 run inside the freshly installed old version — the sheet
  says exactly that instead of pretending an app is still working.
- **The "Finish your rollback" wizard** — the visible end of the
  step-by-step flow, steps 2 and 3 as buttons. A freshly installed oneCR
  that finds a waiting `oneCR-data-backup-*.zip` in Downloads opens the
  wizard INSTEAD of the app shell: **Step 2 — Check the permissions** asks
  for the exact grant this Android version needs (READ on 10–12, the legacy
  pair on 8–9, nothing on 13+ — where the card says so honestly), shows a
  green check when ready, and offers App settings after a denial;
  **Step 3 — Install the rollback version & load the data** unpacks the
  archive (databases, preferences, the whole files tree), best-effort
  cleans the leftover rollback APK from Downloads and restarts into the
  recovered app. A readable archive loads with no picker; an unreadable one
  (the usual Android 13+ case) routes through the SAF file picker — zero
  permissions needed. "Start fresh instead" dismisses it and leaves the
  archive in Downloads; the restore door in the rollback sheet still loads
  it any time.
- **Backup detection that survives unreadability** — the v0.3.17 sweep only
  answered when the archive was READABLE, so a fresh install without the
  grant saw "nothing to restore" and the user saw silence. The wizard's
  probe now asks a second question (`hasBackupCandidate`): does a backup
  EXIST at all — and opens for it even when this install cannot read it
  yet.
- **The retired helper's cleanup card** — the helper APK stopped shipping
  with this release, but a device that ran v0.3.13–v0.3.21 may still carry
  it. The rollback sheet shows a one-tap **Remove it** card while it does
  (Android's own uninstall dialog is the confirmation; a manifest
  `<queries>` entry keeps the retired package visible).

### Removed
- **The rollback helper app, end to end** — the `rollback-helper` Gradle
  module, the bundled `oneCR-rollback-helper.apk` asset, the HELPER
  rollback way and every code path behind it (the hand-off, the bundled-APK
  installer, the manual-way courier flash, the helper-installed resume
  logic). The manifest's queries, the coordinator's state and the sheet's
  cards shrink accordingly. v0.3.13–v0.3.21's helper way is history; the
  release artifacts are now the main APK, the source zip and the checksums
  — no helper APK.

### Fixed
- **"The data can not load in the old version" — the real root cause, on
  the manual path** — the restore sweep ran at startup SILENTLY and its
  MediaStore read failed without the Downloads grant, so a fresh install
  showed nothing, asked nothing, restored nothing. The wizard makes every
  step of the load-back explicit and fixable: permission first (with a
  button), restore second (with a button), and a picker fallback that
  cannot be blocked by any Android permission model. The restore never
  runs silently any more — nothing can quietly miss again.
- **The APK-in-Downloads lifetime is now honest** — the step-by-step way
  downloads into PUBLIC Downloads deliberately (it must outlive the
  uninstall — it IS the install source after the helper is gone), and once
  the restore lands the wizard deletes the leftover `oneCR-v*.apk`
  best-effort, closing the "APK file saved in the device" complaint from
  the manual side too.

### Changed
- Version bumped to 0.3.22 (versionCode 30); the README's download button,
  badges, install notes and rollback support table move to v0.3.22 with it
  (and stay maintained every release from now on).
- The way-chooser is two ways again: **In place** (bridge live — unchanged,
  still the data-lives answer for pre-restore-code targets) and **Step by
  step** (no bridge needed). A bridge that dies between the chooser and the
  install now falls back to the step-by-step panel instead of the helper
  dance.

## [0.3.21] — 2026-12-09

The rollback's last hard case, closed. v0.3.20 left one thing broken:
**the backup zip could not load in the old version** — and the report that
closed this release (rolled back to v0.3.7: About page proof, "the data
cannot load") is the case NO amount of restore plumbing can fix, because a
build from before v0.3.17 has no restore code at all. The answer is to
never need one: the **in-place downgrade returns** (v0.3.16's proven shell
trick, retired in v0.3.17 at the time) as the **recommended way whenever
the privilege bridge is connected** — Android replaces the package without
uninstalling it, the data directory is never touched, and nothing ever
needs restoring, on every older release. The two reported helper defects
go with it: the rollback APK no longer pollutes the Downloads folder on
the helper way, and the post-helper-open "App not found" installer failure
is gone (a PackageInstaller session carries the APK into the system's own
staging area — no content-URI grant race, no resolver lottery).

### Added
- **The IN-PLACE rollback way (the data-lives answer)** — with a healthy
  privilege bridge the way-chooser now leads with **"In place — keeps
  everything (Recommended)"**: one shell command (`pm install -r -d
  /sdcard/Download/oneCR-v<x>.apk`) replaces the running build with the
  older one **without uninstalling**, so recordings, settings and logs
  simply stay where they are — the rollback with update semantics, and the
  only route that works for targets with no restore code (v0.3.7
  included). The chooser, warning dialog and confirm dialog all say it:
  nothing is uninstalled, nothing is deleted, nothing needs restoring; a
  backup is still written quietly as insurance, but a backup failure
  never stops the in-place rollback (it cannot lose data — the gate only
  stops the uninstall-first ways).
- **Availability gating that stays honest** — the in-place way appears
  only while a bridge is healthy (embedded ADB on Android 11+, Shizuku on
  Android 8+); the gate re-probes on every app resume and
  `beginRollback` falls back to the helper dance if the bridge died
  between the chooser and the command; a dropped connection mid-install
  surfaces as a clear failure with the repair hint instead of silence.
- **The update-replay lifeline, made explicit** — when the rollback
  target predates v0.3.17 (no restore code), the warning dialog, the
  confirm dialog and the helper itself now all say exactly when the data
  comes back: the backup stays in Downloads **and** inside the helper,
  and **updating to v0.3.20 or newer restores it automatically** (the
  DanceReceiver's courier replay) — instead of the old "starts empty,
  nothing comes back" dead end.

### Fixed
- **The rollback APK no longer litters Downloads on the helper way**
  (reported: "APK file saved in the device although user use helper
  app") — the helper way downloads the target APK into oneCR's PRIVATE
  storage and hands it to the helper (the courier) through the same
  FileProvider grant; nothing lands in public Downloads, and the stale
  "oneCR v\<x\>" download notification — whose tap after the dance was
  another "App not found" source — no longer exists. The manual way keeps
  the public copy (it must outlive the uninstall; it IS the lifeline) and
  the in-place way cleans its row best-effort after a successful install.
- **The helper's "App not found" install failure** (reported: "after
  helper open error says app not found") — the install step now runs
  through the **PackageInstaller session API**: the helper writes the APK
  bytes straight into the system's staging session and commits, so there
  is no content URI to read through a grant that can race, no resolver
  that can answer "App not found", no provider that has to outlive
  anything; the confirm dialog arrives via a dedicated status receiver
  (PENDING_USER_ACTION → open, SUCCESS → stage DONE, failure → the manual
  button back), and ACTION_INSTALL_PACKAGE stays as the fallback for ROMs
  without a working session installer.
- **The helper no longer self-deletes into a restore dead end** — for a
  target older than v0.3.17 the helper (v1.5) keeps its courier copy (and
  the Downloads mirror) and explains the update-replay lifeline, instead
  of pushing the archive into an app that ignores it and then asking to
  remove itself; the "tap to restore" heads-up is skipped there too.

### Changed
- Version bumped to 0.3.21 (versionCode 29); rollback helper bumped to
  **v1.5** (versionCode 6) with the session install, the kept-courier
  behavior and the version-aware dance; the bundled asset rides in the
  release APK.

## [0.3.20] — 2026-12-09

The backup round-trip release: the storage permission asks again on every
Roll back tap after a first denial, a no-backup choice is warned and
confirmed, every rollback leaves exactly ONE backup zip in Downloads (old
ones deleted first), the hard half — loading the backup into the old
version — gains three independent routes (helper Downloads mirror, push
retries + longer grace, a permission-free SAF restore door), and a target
version that cannot restore a backup warns BEFORE anything is deleted.
The README documents the support window: **data backup on rollback works
perfectly from v0.3.20** (v0.3.19 restores through the helper push only;
v0.3.17–v0.3.18 best-effort; v0.3.16 and older cannot restore at all and
can be dropped from GitHub).

### Added
- **Storage gate on every Roll back tap** (item 1) — after the first-try
  denial, each tap of a Roll back row opens "Storage access needed first"
  (what the permission is for: the Downloads backup zip) with Grant /
  App settings; the rollback dialogs only continue once the grant is in.
  The launcher asks READ alongside WRITE — the grant the post-rollback
  restore sweep needs to find the (no-longer-owned) archive on Android
  10–12 (manifest READ now `maxSdkVersion 32`).
- **Roll back without a data backup** (item 2) — a "Don't create a data
  backup" checkbox in the first warning dialog; the final confirmation
  becomes the explicit data-loss acknowledgement ("Yes, roll back WITHOUT
  backup"), the way-chooser drops the backup promise, an amber "Backup
  skipped at your request" card rides the sheet, and the skip belongs to
  one rollback only (the gate re-arms for the next attempt).
- **Helper Downloads mirror** (item 4) — after the rollback lands, the
  helper mirrors the courier zip into public Downloads as
  `oneCR-data-backup.zip` (replacing its own previous mirror): a normal
  Downloads file the startup sweep (with the media grant) and the user's
  file manager can both reach even when the push missed. Legacy Android
  8–9 mirrors need the helper's new WRITE declaration; best effort.
- **Restore push retries + longer courier life** (item 4) — the helper's
  data hand-back retries up to five times (1.2 s apart) while the fresh
  install settles, and the helper stays alive 60 s (was 25 s) so a large
  recordings library unpacks before its content provider closes.
- **"Restore a data backup" in the rollback sheet** (item 4) — the system
  file picker (SAF: no permission on any Android version) unpacks a picked
  archive, marks it restored, deletes the Downloads copy and restarts into
  the recovered data; progress rides the sheet's backup card.
- **Unsupported-target warning** (item 6) — a target older than the first
  fully-restorable release warns in red ("cannot restore a data backup at
  all" for v0.3.16−, "restores only partially" for v0.3.17–v0.3.18) in the
  warning dialog, and the final confirmation keeps it visible.

### Changed
- **One backup, always the newest** (item 3) — `createBackup` deletes every
  existing `oneCR-data-backup*.zip` from Downloads (MediaStore query on
  Android 10+, direct file sweep on 8–9) BEFORE writing the fresh archive,
  and the staging zip is rebuilt from live data on every attempt (the old
  reuse shortcut could have re-shipped data the user changed since).
- **Restore sweep readability probe** (item 4) — the Android 10+ startup
  sweep opens each candidate archive before promising a restore; a
  scoped-storage orphan the fresh install cannot read is skipped instead
  of surfacing as a restore failing at the first byte.
- **README documents the data-backup support window** (item 5) — from
  v0.3.20 the rollback restores everything (databases, preferences, the
  whole private files tree: recordings, logs, models, the embedded-ADB
  identity) so the app lands exactly where the user left it, like an
  update; GitHub releases v0.3.18 and older cannot support data backup
  and are safe to remove.
- Rollback helper bumped to **v1.4** (versionCode 5) with the mirror,
  retries and grace changes; the bundled asset rides in the release APK.

## [0.3.19] — 2026-12-09

The release that makes the rollback backup actually run clean — and
freezes the app's layout so state changes swap words without moving the
page. v0.3.18's backup still died on **"no current ZIP entry"** on
every Android version (the Downloads archive was re-wrapped in a fresh
`ZipOutputStream` with no entry open), so the rollback stopped again;
now it is a plain byte copy, the staging zip is integrity-checked
before it is trusted, and the whole UI gets a fixed-size pass: the
Capture zone opens folded as **"Call capture ›"**, old-version release
notes open as **"About v…"**, the Settings privilege bridge gates
**Embedded ADB** by OS version, and **Re-run startup** confirms itself.

### Fixed
- **Rollback backup "no current ZIP entry"** — v0.3.18 wrote the
  Downloads archive by streaming the finished staging zip's raw bytes
  into a brand-new `ZipOutputStream` WITHOUT opening an entry; the very
  first `write()` threw `ZipException: no current ZIP entry`, the backup
  failed, and the rollback stopped "for your data's safety" on every
  device, not just Android 8–9. The archive is now a PLAIN byte copy of
  the staging zip (correct bytes, faster, no zip bookkeeping), so the
  backup lands on Android 8–13+ alike and the rollback proceeds.
- **Truncated staging copies can no longer ship** — `createBackup`
  opens the staging zip's central directory before reusing or copying
  it; a file truncated by an earlier failed attempt is rebuilt from
  live data instead of propagating a broken archive to Downloads and
  the helper courier. A freshly built archive is verified too, and a
  verification failure names the retry instead of failing silently.

### Changed
- **Old-version release notes open as "About v…"** — the notes dialog
  title followed the direction: "What's new in v…" only makes sense for
  a release ahead of the installed one; the rollback page's rows now
  read "About v0.3.x" (the notes themselves are unchanged, and the
  update page keeps "What's new in v…").
- **Embedded ADB is dull and unclickable where the OS can't support it
  (Settings → Privilege bridge)** — the mode picker's embedded-ADB row
  renders dimmed with "— unavailable on this Android version" and
  ignores taps on Android 10 and older, exactly like the onboarding
  wizard's picker has since v0.3.0; Shizuku stays selectable (Android
  8+), so a device can never strand itself with no bridge route.
- **The Capture zone opens folded** — Settings → Capture shows ONE
  header row ("Call capture" + the live recorder status + a chevron);
  tapping it expands the zone and reveals the Auto-record and VoIP
  toggles, the arming button and the audio probe INSIDE; tapping again
  folds it back. The two toggles no longer sit wide open on page load.
- **Layout stability pass — text changes no longer move the UI** —
  every dynamic text in the Settings page and the rollback sheet now
  renders inside a FIXED line budget with ellipsis: the recorder
  status (1–2 lines), the VoIP status (exactly 2), the privilege
  health line (up to 4), the shell-check reply (2), the probe report
  (3), the Auto Remind line, every card's detail line (2), and the
  backup card's three states (2–4). A state change re-words the text
  in place instead of stretching its row and reflowing the page — the
  way a professional mobile app behaves.

### Added
- **"Re-run startup" asks again before it runs** — Settings →
  Maintenance's row opens a plain confirmation first ("Re-run the
  startup wizard?"), saying what a re-run replays and that nothing is
  deleted (Skip stays available at every step). One dialog, not the
  three-gate dance — the action is not destructive.

## [0.3.18] — 2026-12-08

The release that fixes the one way v0.3.17's rollback data guarantee
could still fail: on Android 8–9 the backup zip died on **"Backup
failed: … (Permission denied)"** and stopped the rollback, because the
storage permission was declared but never requested. The rollback sheet
now asks up front, keeps an actionable row until the grant is in, and
the failure message names the fix. Settings gains **Re-run startup**,
**Update oneCR** goes dull when there is nothing to update, the
notification center drops the useless **Mark read** button, and
`docs/release-notes` keeps only the latest release's markdown.

### Fixed
- **Rollback backup permission (Android 8–9)** — the rollback sheet now
  requests the legacy storage permission when it opens (a rollback on
  that filter always ends destructive), keeps a notice row with
  **Grant storage access** — and **Open app settings** after a denial —
  visible until the grant lands, and the failed-backup message says
  what to do instead of printing the raw EACCES line. The manifest adds
  `READ_EXTERNAL_STORAGE` (maxSdkVersion 28) so the post-reinstall
  restore sweep can read the archive out of Downloads. The destructive
  steps still refuse to run without a landed backup — the safety gate
  is unchanged, it just can no longer be hit by a missing ask.

### Changed
- **Update oneCR (Settings → Version) is dull and unclickable while no
  newer release is known** — dimmed, tap-proof, with an honest line:
  "vX is ready to install" when an update exists, "No updates found ·
  current v0.3.18" when none does. About → "Check for updates" still
  runs a real check and lights the row again the moment one lands.
- **`docs/release-notes` keeps exactly one file** — every past release's
  markdown is removed; the folder holds only `v0.3.18.md`, the body
  uploaded to the GitHub release. Full history remains in CHANGELOG.md.

### Added
- **Re-run startup (Settings → Maintenance)** — an always-reachable way
  back into the setup wizard. The privilege card's "Re-run setup" only
  appeared when the bridge needed repair; this row re-opens the wizard
  any time, with Skip still available (first launches remain forced
  through every step).

### Removed
- **The notification center's "Mark read" button** — it had no use:
  opening the center already marks everything seen, so the button was
  permanently disabled. The top bar keeps just the title and back arrow.

## [0.3.17] — 2026-12-08

The release that finishes the rollback data promise and tunes the updater
around what users actually see. The "Automatic — keeps your data" bridge
way is gone (the user asked): rollback is now **Helper app (Recommended)**
or **Manual — Downloads**, and BOTH are data-safe by construction — every
rollback takes a full data backup first, the rollback helper becomes the
data COURIER that brings the archive back after the reinstall, and the
freshly installed app restores it AUTOMATICALLY and restarts into the
user's recordings. The update page never nags a user who is already on
the newest release, a **Do not remind me again** choice can be undone
from Settings → Version with an **Auto Remind** toggle, the separate
"Restore a data backup" entry is no longer needed and is removed, the
helper's post-uninstall "App not found" stall is fixed, and the Settings
and notification pages finally keep their scroll position like every
other surface.

### Changed
- **Rollback ways, simplified by request** — the chooser offers exactly
  two options now: **Helper app (Recommended)** and **Manual — Downloads
  folder**. The bridge way ("Automatic — keeps your data") is removed
  together with its install card and all coordinator plumbing.
- **Every rollback backs up, and the destructive steps wait for it** —
  the download pipeline gates the helper hand-off, the guided uninstall
  and the manual install on the backup actually landing; a failed backup
  STOPS the rollback with a clear message instead of risking recordings.
- **Rollback backups restore themselves** — the SAF "Restore a data
  backup" entry is gone from Settings → Version: it is not needed any
  more. The restore pipeline is automatic end to end (see Added).

### Added
- **The data courier** — oneCR hands the rollback helper BOTH the old
  APK and the fresh data backup zip through granted content URIs before
  anything is uninstalled; the helper copies both into its own storage
  (the one place that survives the uninstall AND stays reachable by the
  reinstalled app — scoped storage orphans a Downloads archive created
  before an uninstall). When the older version is running again, the
  helper launches oneCR with the archive's content URI, and oneCR
  restores it on its own: unpack → mark restored → delete the Downloads
  copy best-effort → restart the process. Idempotent by a marker file —
  a replayed push never restores twice. The MANUAL way gets the same
  safety: oneCR silently stashes the backup in the helper too (a
  one-screen flash, no dance), so a hand uninstall-and-reinstall still
  ends with the automatic restore. A startup sweep catches the cases
  where no push ever arrived (Downloads file scan on Android 8–9; an
  own-files MediaStore probe on 10+).
- **The update page knows when you are already current** — a non-newer
  release can never open the update-available page again (guarded at the
  coordinator's single write AND at the render site), the discontinued
  probe's gap-fill only ever fills with a genuinely newer release, and
  opening the Update oneCR page while current now says "You're on the
  latest version (vX) — nothing newer is published".
- **Auto Remind (Settings → Version)** — the way back from the update
  page's "Do not remind me again": a switch that flips the same
  per-version suppression pref, observable so it always shows the real
  state no matter which side changed it last.

### Fixed
- **The helper's post-uninstall "App not found" stall** — the installer
  used to fire the instant the uninstall returned, racing the package
  manager's cleanup on several ROMs (and the DanceReceiver's re-delivery
  could stack a second copy of the helper activity mid-race). The helper
  activity is now `singleTask` (re-deliveries land in `onNewIntent`), the
  installer opens after a 1.6 s settling delay through the precise
  `ACTION_INSTALL_PACKAGE` intent carrying `EXTRA_RETURN_RESULT`, one
  automatic retry follows a failed open, and the dance finally LEARNS the
  installer's outcome (installed / cancelled) instead of firing blind.
- **Scroll memory on the Settings and notification pages** — the settings
  screen's scroll states were owned INSIDE its composition, which the
  app shell's tab switch disposes; every return snapped to the top. All
  three states (root, Permission center, Event log) are hoisted to the
  shell now, next to the dashboard/About ones that already worked. The
  notification center had its hoisted list state actively reset to the
  top by a tab-effect that re-ran on every reopen — it now remembers the
  tab it last scrolled and skips the reopen.

### Helper v1.3
- versionCode 4 (replaces v1.2 in place), the courier return trip, the
  singleTask launch mode, the settled installer open with result
  feedback, and the "tap to restore your data" fallback notification
  whose tap carries the hand-off when background activity starts are
  blocked.

## [0.3.16] — 2026-12-07

The release that makes rollback as safe as updating. A brand-new
**Automatic — keeps your data** way downgrades in place through the
privilege bridge (`pm install -r -d` — the one downgrade Android allows
without an uninstall), so the helper/manual routes become the fallback
instead of the price of admission. And because an uninstall may still be
unavoidable on phones without a bridge, every destructive rollback now
archives the app's data into Downloads first, with a one-tap restore in
Settings. The version lists are split (a rollback page with only old
versions, an update page with only new ones), the notification center
learned category tabs, the event log asks before wiping, and every
scrolling surface now keeps its place.

### Added
- **The bridge rollback way — rollback with update semantics** — the
  chooser's new first option (shown whenever the privilege bridge
  answers): the shell user runs `pm install -r -d` against the APK staged
  in Downloads, replacing the app in place with the OLDER version while
  Android keeps the data directory — no uninstall, no helper, no backup
  math, exactly the safety an update already had. The sheet tracks the
  shell through a dedicated card; a failed install changes nothing and
  hands off to the helper way with one button.
- **The rollback data lifeline** — before any uninstall-first rollback
  (helper or manual), oneCR archives its whole private storage —
  recordings and journals, the event log, models, settings and the
  embedded-ADB identity — into `oneCR-data-backup-<version>-<timestamp>.zip`
  in the public Downloads folder (MediaStore on Android 10+, the legacy
  write grant on 8–9, `maxSdkVersion=28`). **Settings → Version → Restore
  a data backup** unpacks a chosen archive back into the app (SAF picker,
  path-sanitized against traversal) and restarts the process so the
  restored preferences actually load — frozen old releases cannot import
  anything themselves, but the data is never destroyed and any newer build
  puts it all back.
- **Update and Roll back are separate pages** — the user asked for a clean
  split: Settings → Version now carries **Update oneCR** (lists only
  releases NEWER than the installed build, every row a blue-toned Update)
  and **Roll back oneCR** (only OLDER ones, every row a red-outlined Roll
  back), same sheet, same layout, no mixed list; the update page's forced
  "Other versions" keeps the full catalog.
- **Notification category tabs** — the center is no longer one long feed:
  four chips with live counts slice it into **All / Action needed / Errors
  / Activity**, each with its own empty state; the selection and the list
  position survive closing and reopening the center.
- **The event log asks before it wipes** — "Clear log" opens a red
  confirmation restating what is deleted and how many entries; only the
  destructive confirm actually clears.
- **Scroll memory everywhere** — the dashboard, the About page, the
  notification center, the Permission center and the Event log keep their
  exact scroll position across tab switches, overlay open/close and
  process death (states hoisted above every `AnimatedContent` /
  `AnimatedVisibility` that used to dispose them; the settings root has
  kept its position since v0.2.5).

### Changed
- **The rollback's identity check moved in front of the destructive part**
  — confirming an OLDER target now runs the device credential gate BEFORE
  the way chooser opens (and the blocked card's "Uninstall & continue"
  keeps its gate), so fingerprint/face/PIN/pattern proves the phone's main
  user before any download-and-replace begins.
- **The rollback helper (v1.2) lost its last stalls** — the "Install
  unknown apps" grant is requested BEFORE the uninstall, so after the
  system uninstall confirms, the installer opens immediately with zero
  permission detours ("allow permission, tap next-next" is the whole
  dance); the dance state persists in the helper's own storage and
  resumes after a process kill; a new `DanceReceiver` answers
  `PACKAGE_FULLY_REMOVED` by restarting the dance at the installer step
  by itself (direct activity launch, plus a heads-up "Rollback ready —
  tap to install" fallback for ROMs that block background starts), and
  `PACKAGE_ADDED` posts the "tap to remove the helper" cleanup — the
  icon-less helper can no longer strand a half-finished rollback. The
  helper asks for the Android 13 notification permission once, when the
  dance starts. (Helper bumped to 1.2 / code 3; the bundle inside the app
  APK is rebuilt with it.)
- **The rollback sheet's Uninstall & continue now guarantees the backup
  first** — the destructive uninstall waits for the in-flight archive to
  land (or honestly reports its failure) before Android is asked anything;
  the Danger-zone uninstaller keeps its wipe-everything contract and
  stays unbacked-up on purpose.

## [0.3.15] — 2026-12-06

The release that makes the dangerous parts of oneCR look dangerous and act
like it. The Danger zone turns red, gains a **factory reset**, and every
destructive action — uninstall, reset, the rollback's forced uninstall —
now ends with the phone asking the person holding it to prove they are the
device's main user. The rollback helper went invisible and automatic, and
the update surfaces were decluttered: fewer buttons, fixed positions,
color-coded by what they do.

### Added
- **Reset oneCR (Danger zone)** — a factory reset that keeps the app
  installed: three staged warnings (what is erased, the point of no
  return, the final ask), then the phone verifies it's you, then
  *everything* is wiped — every recording, every setting, the whole event
  log, downloaded models, the onboarding you completed — and oneCR
  restarts from zero and walks you through setup again.
  `clearApplicationUserData` handles internal storage; the app-specific
  external directories are deleted explicitly first, since the system
  wipe does not cover them.
- **Device-credential verification for destructive actions** — uninstall
  oneCR (Settings and the discontinued page), reset oneCR, and the
  rollback's "Uninstall & continue" all end with Android's own
  "Verify it's you" sheet: fingerprint, face, PIN, pattern or password —
  whatever the phone is locked with (`androidx.biometric` with
  `BIOMETRIC_WEAK | DEVICE_CREDENTIAL`, ConfirmCredential fallbacks on
  older APIs). The dialogs already warned; the sheet proves the phone's
  main user is the one deciding. A device with no secure lock screen has
  nothing to verify against — the gate fails open there, every warning
  dialog having already been walked.

### Changed
- **The Danger zone is red** — header, tiles, titles and borders wear the
  theme's error color behind a red outline (`DangerLink`), so destructive
  controls cannot be mistaken for ordinary settings. The most destructive
  action sits at the very bottom of the page.
- **The rollback helper went silent** — no home-screen icon (the
  MAIN/LAUNCHER intent-filter is gone) and no Recents entry: oneCR starts
  it for a rollback and it runs by itself — saves the APK into its own
  storage, opens the "Install unknown apps" screen when the grant is
  missing, opens Android's uninstall dialog for oneCR without a tap,
  opens the installer for the old version the moment the uninstall
  completes, and — when it sees oneCR installed again — opens the
  uninstall dialog **for itself**. Bumped to 1.1 (code 2) so it replaces
  the 0.3.13/0.3.14 helper cleanly and the old icon disappears.
- **The update page footer was decluttered** — the "Do not remind me
  again" checkbox became one clickable block (checkbox, label and small
  print together, no floating caption on a magic 44 dp indent); the
  "allow installs" note moved to the top of the footer; **Other versions**
  shows only on the forced (discontinued) update page — the regular page
  lost its third competing decision.
- **Rollback sheet rows got one job each** — one action button in a fixed
  right-hand slot, color-coded by direction: filled tonal **Update** for
  newer releases, red-outlined **Roll back** for older ones, quiet
  **Installed** chip for the running build. The **Latest** tag moved
  inline beside the version name; the notes button shrank to a single
  icon under the action.
- **The blocked-install card collapsed its four stacked actions** — one
  full-width destructive button, two quiet side-by-side options beneath;
  the "Open GitHub" link went away (it lives in every release's notes
  dialog) and the card now names the verification step up front.
- **The discontinued page reads top-down by recommendation** — primary
  **Update oneCR** full-width on top, destructive **Delete oneCR**
  outlined in the error color beneath, replacing the cramped 1:2 row
  where Delete sat beside the recommended action as an equal.

### Fixed
- Button positioning across the new surfaces follows one pattern:
  primary action prominent and full-width, secondary options quiet and
  side-by-side beneath, destructive actions colored and verified against
  the phone's lock. Fixed in this pass: three competing trailing controls
  per version row, four stacked actions on the blocked card, a checkbox
  block with a floating caption, and the Delete/Update equal-weight row
  on the discontinued page.

## [0.3.14] — 2026-12-05

The release that gives the update page a memory and the versions list a
conscience. The updater now knows whether the build you are running is
still **published on GitHub**: **Later** probes first, a published
version skips, a **pulled** version locks the app into a forced
delete-or-update choice. A **Do not remind me again** checkbox silences
update announcements without ever silencing that safety probe. And the
rollback sheet finally calls a forward install what it is: an **Update**.

### Added
- **"Do not remind me again" (update page)** — tick the checkbox and the
  **Update & install** button greys out (only **Later** stays clickable);
  press Later with it ticked and oneCR stops announcing updates for the
  installed version — no auto page, no notification. Manual checks from
  About → Check for updates still answer, and landing on a different
  build (update or rollback) restores reminders automatically. The
  checkbox starts at the persisted choice, so a manual revisit tells the
  truth about what the app is already doing.
- **Later probes GitHub before skipping** — is the version you are
  running still on the releases list? Then skip for this session, as
  before. Was it pulled? Later lands on the **discontinued** page
  instead — skipping is not an offer a pulled build gets. The probe
  fails open: an unreachable GitHub is treated as "still published", so
  a flaky connection can never lock the user out.
- **The discontinued page (forced)** — "v0.3.x is discontinued", with
  exactly two exits:
  - **Delete** — the full uninstaller treatment: three gates (what gets
    deleted, the point of no return, the final ask), then Android's own
    uninstall dialog removes the app with all of its data.
  - **Update** — the update page in forced mode: newest release +
    **Update & install** + an **Other versions** button into the
    rollback catalog (raised at the shell level, so any still-published
    release, newest or old, installs from right there). No checkbox, no
    Later in this mode; **Back** returns to the two choices.
  - A *"check GitHub again"* escape hatch re-runs the probe, so a
    misread list heals itself without weakening the lock for a genuinely
    pulled build. System back is swallowed on purpose.
- **The discontinuation probe on every launch check** — including when
  reminders are suppressed (the checkbox mutes announcements, never the
  probe) and on the manual check (a pulled version must never be
  answered with "you're on the latest version"). The probe shares the
  rollback catalog's quota-free fetch ladder (REST list → ATOM feed →
  releases page) and fills in the newest surviving release for the
  Update choice when the launch check itself failed.
- **Update vs Roll back, labeled honestly (rollback sheet)** — every row
  now carries its real action: **Update** for a release newer than the
  installed one (installs in place, data survives), **Roll back** for an
  older one (Android forces the uninstall first), Installed chip on the
  current build. The warning dialogs match the direction — "Update to
  oneCR v0.3.14?" / "Yes, update" forward, the full downgrade warnings
  back.

### Changed
- **"Direct install" removed from the rollback chooser** — the third
  v0.3.13 way (hand an older APK straight to the installer) could only
  ever end on Android's "App not installed" refusal; the test is done,
  the answer is known, and the option is gone. Two ways remain: the
  helper app and the manual Downloads route. The underlying
  `RollbackMethod.DIRECT` enum value and every routing branch were
  removed with it.

## [0.3.13] — 2026-12-04

The release that makes the rollback's forced uninstall **chooseable** and
gives the app a real **uninstaller**. Android refuses to install an older
version over a newer one — the uninstall is not a bug, it is the rule — so
v0.3.13 stops pretending there is one path and instead asks WHO runs that
uninstall: a bundled second **helper app** that uninstalls oneCR and then
opens the old installer by itself, the **manual** Downloads route, or the
raw **direct** install kept as a test harness. A new **Danger zone**
section adds a full in-app uninstaller behind three warnings.

### Added
- **The rollback way-chooser**: after the two downgrade warnings, a third
  dialog picks HOW the rollback runs — every way downloads the chosen APK
  through the system DownloadManager first; they differ in who handles the
  uninstall Android forces:
  - **Helper app (automatic)** — oneCR offers its bundled companion app
    (`oneCR Rollback Helper`, ~26 kB, no internet permission, no services,
    one activity). The helper copies the downloaded APK into its own
    private storage, waits for the user's uninstall confirmation, and —
    still alive after oneCR is gone — opens the system installer for the
    old version by itself. The helper installs once (from the sheet, with
    the hand-off resuming automatically when the user returns) and stays
    for every future rollback.
  - **Manual — Downloads folder** — no second app: the APK stays in the
    public Downloads folder, the sheet offers the system uninstall in one
    tap, and the download notification (or the file in Downloads) carries
    the last mile.
  - **Direct install (test)** — the raw v0.3.11 hand-off, no uninstall
    first, no pre-flight: on a true downgrade Android answers with its
    bare "App not installed" dialog, which is exactly what this way exists
    to demonstrate. For same-or-newer versions it is the fastest path.
- **Uninstall oneCR (Settings → Danger zone)** — a real uninstaller after
  the Version section: warning one lists exactly what Android deletes (the
  app, every recording in its private storage, settings, the event log,
  downloaded models), warning two is the last reminder that nothing is
  backed up and nothing can be recovered, warning three is the final ask —
  and then Android's own uninstall dialog performs the deletion. Cancel is
  reachable at every stage; the destructive action only exists on the
  third dialog.
- **The rollback helper ships inside the main APK** (`:rollback-helper`
  module, release APK bundled as an asset and wired into the build): the
  helper way works offline, with no GitHub detour, and every rebuild of
  oneCR carries a matching helper.

### Fixed
- **A downgrade no longer assumes one route**: the manual blocked card is
  no longer the only answer to Android's refusal — the chooser offers all
  three ways up front, and the blocked card gained **Open Downloads** plus
  a one-tap **"prefer the helper app"** switch that reuses the same
  already-downloaded APK.
- **Forward/same-version installs keep the v0.3.12 flow** (pre-flight,
  then the installer): the chooser only appears when the target is older
  than the installed build, so nothing about normal updates changes.

## [0.3.12] — 2026-12-04

The release that makes rollback **work**. v0.3.11 could download any
published version but handed older APKs to the system installer blind —
Android refused them with a bare "App not installed" and a Done button.
v0.3.12 pre-flights every rollback, rides the system DownloadManager, and
guides the one install Android refuses through an uninstall-and-reinstall
route instead of a dead end.

### Fixed
- **Rollback install failure ("App not installed")**: the root cause is
  Android's hard rule — an APK with a lower versionCode is never installed
  over a newer build (`INSTALL_FAILED_VERSION_DOWNGRADE`), no matter who
  asks. oneCR now parses the finished APK (versionCode + signing
  certificates) BEFORE the installer opens: a comparable version installs
  normally, a blocked one renders a guided card that explains the rule,
  prices the uninstall honestly (all recordings and settings — they live
  in the app's private storage), and offers **Uninstall & continue** in
  one tap. A different-signature APK (`INSTALL_FAILED_UPDATE_INCOMPATIBLE`)
  gets the same treatment with its own explanation.
- **Rollback APKs now survive the uninstall they require**: rollback
  downloads run through the system DownloadManager into the public
  Downloads folder (`oneCR-v<version>.apk`). The file outlives oneCR's
  uninstall, and the system's completion notification — titled
  "oneCR v<version>" — is still on screen after it, one tap from
  installing the chosen version. On Android 8/9 devices where the system
  download cannot start, the in-app downloader takes over with the same
  pre-flight.
- **The rollback sheet's finished card** gained an **Open installer**
  button for when the system installer was dismissed.
- **The first rollback warning** now states the uninstall requirement and
  its data cost up front instead of hinting that Android "usually"
  refuses.

### Added
- **Release notes in the rollback picker**: every version row carries a
  **More** button that opens that release's notes rendered as
  GitHub-flavoured markdown — the same renderer as the update page's
  "What's new" (now shared through `core/designsystem`). Empty bodies
  point at the release page; **View on GitHub** ships in every dialog.
- **Version-labeled download bars**: the rollback sheet's progress card
  reads "Downloading v0.3.9… 47%" and the update page's row does the
  same; the system download notification is titled "oneCR v<version>".

## [0.3.11] — 2026-12-04

The design-system release with a rollback escape hatch. Settings gained a
**Roll back oneCR** area that lists every release ever published on GitHub
and installs any of them — behind two warnings, because a downgrade is the
one update you can't undo. A full UI/UX sweep then closed every part of the
app that still drew outside the shared design system: headers, chips, icon
tiles, radii and title weights are now one language on every screen.

### Added
- **Roll back oneCR (Settings → Version)**: the last stop on the settings
  page opens a bottom sheet with every published release — fetched from the
  GitHub REST list (up to 100 releases) with a quota-free web-page fallback,
  cached after the first load. The installed version is marked, the newest
  carries a "Latest" chip, and any other row downloads through the same
  pipeline as the update flow: live kB progress, Try-again on failure, and
  the APK handed to the system installer when it lands. Android will refuse
  to downgrade over a newer install; the warnings explain that before you
  spend the download.
- **Two-step rollback confirmation**: picking an older version first shows
  what a downgrade costs — re-introduced bug fixes, data written by newer
  versions, and Android's downgrade block (uninstall first, which deletes
  all local data) — then a second, deliberately plain dialog asks for the
  final decision with a destructive red **Yes, roll back** button. Newer
  versions picked by mistake get a milder variant of the same flow.
- **Shared pill chips**: `KindChip` (the call/voip/bridge/service/error
  badges) and `PillChip` (Latest / Installed / M4 / version tags) moved to
  `core/designsystem`, replacing four private copies that had drifted apart
  in padding and text size — dashboard, event log, notification center and
  About now draw one identical chip.
- **Rollback download "done" state**: the sheet's progress card used to
  vanish the instant the download completed; it now shows "Downloaded —
  opening the installer…" until the system installer is on screen.

### Fixed
- **Permission counts could lie**: the dashboard's "Permissions" tile and
  the settings row hardcoded "of 5" — any future sixth grant would have
  shown a wrong total forever. Both now derive from
  `PermissionSnapshot.grantTotal / grantedCount`.
- **Onboarding keyboard overlap**: edge-to-edge drawing could park the
  wizard's Continue button under the keyboard or the gesture bar; the
  footer now lifts with `imePadding` + `navigationBarsPadding`.
- **Markdown links kept a color outside the theme**: they tint from the
  scheme's primary now, in light and dark.
- **Rollback sheet on a phone with no releases**: "GitHub answered but no
  published release carries an APK" is its own state, distinct from a
  network failure, with a working Try again.

### Changed
- **Design-system sweep — every screen now draws from one kit:**
  - Event log and Permission center headers use the bold titleLarge title
    over a divider that the About page and notification center set as the
    sub-page pattern; the two screens still using a quieter headlineSmall
    row were the last holdouts.
  - The update page's "What's new" label is the shared uppercase section
    header; the hero card matches the dashboard/About radius (20 dp) and
    the notes card respects the 8 dp interior-padding floor.
  - The dashboard hero's interior padding and the brand logo's corner
    ratio now match the About and update heroes — the logo rounds the same
    everywhere it appears.
  - About rows lead with the tonal IconTile every other link row uses,
    and its version chips are the shared pill.
  - Notification center and the setup wizard draw their icon tiles from
    the shared component instead of private 38 dp clones.
  - Settings link and future-card titles are SemiBold like every other
    card title.
  - Directional icons (List, OpenInNew) switched to their automirrored
    variants for right-to-left correctness.
  - The unused `StatusCard` component (superseded by StatTile) is gone.
- Version bumped to 0.3.11 (versionCode 19); release notes kept under
  `docs/release-notes/`.

## [0.3.10] — 2026-12-03

The update-page release. "What's new" finally renders the GitHub release
body as markdown (headings, emphasis, lists, links, code — not a raw text
wall), long notes collapse behind a **Read more / Show less** control, the
page itself was redesigned clean and modern, and the check became
rate-limit-proof. A full code review across every module fixed ten real
bugs in detection, recording and the privilege bridge; the update page,
About page and notification center now respect the system bars.

### Added
- **Markdown rendering for What's new** (new `ui/update/Markdown.kt` +
  `MarkdownText.kt`): a small GitHub-flavoured parser (headings 1-6, bold /
  italic / strikethrough, inline code, links incl. autolinks and images-as-
  links, bullet / ordered / task lists, fenced code, block quotes, rules)
  and a Compose renderer styled entirely from the Material scheme. Pure
  Kotlin, unit-tested (`MarkdownParserTest`, 12 tests) and hardened against
  hostile input — parse never throws.
- **Read more / Show less** on the What's new card: notes longer than ~480
  characters or 14 lines collapse to a 190 dp window with a fade-out edge;
  the control expands them in place. State survives rotation
  (`rememberSaveable`, keyed per release).
- **ATOM feed update source**: `releases.atom` — quota-free like the web
  pages but carrying the full rendered release body — so version *and*
  notes resolve even when api.github.com is rate-limited (the usual cause
  of the old "Couldn't reach GitHub"). The rendered HTML is converted back
  to markdown by `MarkdownParser.htmlToMarkdown`. The five-source chain is
  now REST latest → REST list → ATOM → web latest → web list, all under a
  single 30 s budget (was ~100 s of serial timeouts on a blackholed
  network).
- Redesigned **update page**: hero card with `current → new` version chips
  and release date, markdown What's-new card, progress card with kB
  counters, and **Later / Download & install** actions pinned to the bottom
  (thumb-reachable, label switches to "Install" once the APK is on disk).
- Observable **install-grant state** (`UpdateCoordinator.canInstall`): the
  "allow installs" helper line updates the moment the user returns from the
  system screen instead of sticking until an unrelated recomposition.

### Fixed
- **RecordingService killed itself on startup**: the `voipArmed` collector
  received the StateFlow's replayed `false` inside `onCreate` and called
  `stopSelf()` before `onStartCommand` could run `startForeground` —
  cellular recordings lost their foreground protection and VoIP arming
  died on Android 14. The collector now reacts to transitions only.
- **Failed sessions parked the recorder service forever** when they failed
  before the first Recording state ("Preparing capture…" with no timeout);
  Failed now stops the service unless a VoIP session is armed.
- **Session-claim race**: the loser of a fast VoIP + cellular double-trigger
  published `UiState.Failed`, clobbering the winner's Recording state for
  the whole call. The loser logs and cleans up quietly now.
- **VoipPcmSource constructor leak**: a mic-half throw (revoked RECORD_AUDIO,
  disk full) leaked the already-initialized playback AudioRecord and open
  WAV files — everything opened so far is released before rethrowing.
- **Stale post-call continuation clobbered a fresh call**: the CallEnded
  handler published `Idle` only after up to ~1.5 s of CallLog enrichment
  suspension, so a call that started in that window had its state (and its
  auto-recording) torn down. Live state clears synchronously; only the log
  line waits for enrichment.
- **Main-thread file IO at every detection start**: `loadRecent` read up to
  2000 JSONL lines on the caller's (main) thread — moved to the confined
  lane; `EventLogStore` also stopped re-reading the whole file inside every
  append once the cap was reached (amortized line counter).
- **adb stream wire race**: the reader loop's OKAY ACK was written outside
  the monitor guarding `stop()`/stdin writes — a stop landing mid-session
  could interleave frames on the one TLS socket. All writes are serialized
  under the same lock now.
- **Shizuku capture dropped the granted sample rate**: `RATE|<hz>` on the
  capture process's stderr was drained to nowhere, so WAV headers, journal
  sampleRate and duration math were wrong whenever the HAL granted a rate
  other than the requested one. The rate now travels as a small header
  ahead of the PCM on the binder pipe (striped byte-exact app-side; dex
  version bumped to 4 so Shizuku reloads the service).
- **Updater cancellation holes**: the web-fallback stage swallowed
  CancellationException (a cancelled scope reported failure instead of
  stopping), and the APK download loop had no cancellation point — it kept
  streaming a cancelled download to disk. Both rethrow/check now.
- **System-bar spacing**: the update page, About page and notification
  center render outside the shell Scaffold edge to edge — content used to
  start under the status clock and end under the navigation buttons
  (back/home/recents). All three now pad for status bar and navigation bar.

### Changed
- Version bumped to 0.3.10 (versionCode 18); release notes for every
  version since 0.3.5 kept under `docs/release-notes/`.

## [0.3.9] — 2026-12-02

The full-code-audit release. Every module was re-reviewed end to end, which
surfaced one bug that made the flagship M3 feature silently useless, several
wire protocol breakers the embedded-ADB mocks could never catch, and a long
tail of leaks, races and stuck switches. M3 itself is now complete: the
capture diagnostics card gained the last missing piece — a live input-level
meter.

### Fixed — capture (M3)

- **No recording ever finalized.** The engine handed the journal a
  `recordings/<id>/raw/call.wav` path, but the journal resolves paths against
  its own root, which is *already* `filesDir/recordings` — the doubled prefix
  failed every existence check, so `finalize()` always threw, every take stayed
  `started`, and the startup sweep marked them all `stale-started`-orphaned 24 h
  later. The engine now passes the root-relative path, and regression tests pin
  the contract both ways. This is the bug that would have starved the M4
  library before it was even built.
- **The capture slot was racy.** `start()` checked `session == null` on the
  caller thread and assigned it only after the (suspending) privileged stream
  opened — a manual double-tap racing an auto capture could create two
  overlapping sessions, the second overwriting the first. The slot is now
  claimed atomically under a lock before the journal is written, and a failed
  start releases it.
- **A failed start leaked the capture process.** Any throw between opening the
  privileged stream and the session claim left `AdbStreamClient` unclosed — the
  remote `app_process` kept recording into an unread socket for up to 2 h.
  Opened sources are now tracked and closed on the failure path.
- **Stop no longer hangs on a wedged capture.** If the privileged process
  never delivers EOF (HAL death), the session now force-closes after a 5 s
  grace instead of surviving to its own 2 h max-duration guard.
- **The VoIP mixer no longer discards the surviving path.** When one capture
  path died mid-call (projection revoked, mic silenced by Android's
  concurrent-capture policy), the mix took `min()` of the carries forever —
  output froze at zero, the live side's frames piled into the 256 KiB cap and
  were then dropped oldest-first, and the tail was discarded. `PcmMixer2`
  gained `closeA()`/`closeB()`: a dead path's buffered tail drains mixed into
  the live stream, then the survivor passes through. Live paths still wait for
  each other as before (new regression tests pin both behaviors).
- **VoIP reader threads can no longer strand.** The capture queues use
  bounded `offer` with a bail-out instead of a blocking `put`, so a dead
  consumer (engine pump IOException) releases the readers and their
  AudioRecords; `close()` unblocks the mixer before joining the workers.
- **The WAV header says the truth about the rate.** `CaptureMain` echoed the
  *requested* sample rate as `RATE|…`; it now reports `AudioRecord.sampleRate`
  — what the HAL actually granted.
- **The RIFF header refuses to wrap past 4 GiB.** The 32-bit size fields
  silently took sizes modulo 2³²; `finalize()` now fails loudly instead of
  writing a header every player would misread.

### Fixed — detection (M2/M3)

- **Cellular detection was dead on Android 8–10.** The API-31
  `TelephonyCallback` was an eager field of `CellularCallDetector`; building
  the anonymous subclass loads its superclass, which only exists on Android
  12+, so construction threw `NoClassDefFoundError` on the entire API 26–30
  range (swallowed by the engine's `runCatching` — silent feature loss). The
  callback is now created only inside the SDK 31+ branch, and the
  `PhoneStateListener` fallback is finally reachable.
- **Call waiting no longer lies about direction.** An outgoing call
  interrupted by a waiting call (OFFHOOK → RINGING → OFFHOOK) re-emitted
  `IncomingCallStarted`, flipped the live call to INCOMING and made the final
  `CallEnded` disagree with the log. The state machine tracks the established
  call and treats a swap-back as a resume — no invented events, original
  duration kept.
- **Late detector callbacks can no longer resurrect a stopped engine.** The
  VoIP audio watcher fired on the main thread straight into `VoipHeuristic`
  (which the ticker also touches — a real data race), and callbacks queued
  behind `stop()` could re-arm the state machines after the reset. All
  detection callbacks now run on the confined lane and check a `started`
  guard; the reset itself runs on the lane.

### Fixed — embedded ADB protocol (M2.5)

Verified against the AOSP sources (`adb.h`, `types.h`, `transport.cpp`,
`adb_mdns.h`, `pairing_connection.cpp`, BoringSSL `spake25519.cc`) — the
self-consistent mock had been masking all of these:

- **The wire codec wrote BIG_ENDIAN; adbd is little-endian.** adbd `memcpy`s
  its native-endian `amessage`; the swapped payload length alone made every
  real OPEN unreadable, and the command constants were the byte-reversals of
  adb's (`A_CNXN = 0x4e584e43`). The codec now writes little-endian with
  AOSP-style command constants.
- **The magic word was wrong.** oneCR sent `checksum ^ 0xffffffff`; adb's
  `check_header` demands `command ^ 0xffffffff` and drops the connection
  otherwise.
- **The payload checksum check rejected real packets.** Since protocol
  version 0x01000001 adbd sends `data_check = 0`; the strict verification now
  applies only to a declared checksum. Peer-announced payload limits are
  clamped to adb's own 1 MiB cap.
- **mDNS discovery could never find anything.** The service types lacked the
  leading underscore DNS-SD requires — adb advertises
  `_adb-tls-pairing._tcp.` / `_adb-tls-connect._tcp.`. Concurrent NSD
  resolves are also serialized now (NsdManager resolves one at a time on
  API 30–32).
- Verified-correct, deliberately unchanged: the SPAKE2 implementation matches
  BoringSSL's `spake25519` exactly (M/N points, ×8 private scalar, password
  scalar hack, SHA-512 transcript with the 64-byte password hash), the
  pairing packet header matches `pairing_connection.cpp` (`[u8][u8][u32 BE]`),
  the HKDF info and the TLS exporter label match `aes_128_gcm.cpp` and
  `tls_connection.cpp` byte for byte.
- **Socket and FD leaks on the failure paths.** `TlsSupport.connect` (leaked
  the raw socket on every failed connect/handshake — the health monitor
  polls every 30 s), `AdbClient.connect` (leaked the TLS session on any
  handshake failure), `AdbStreamClient` construction (leaked its dedicated
  session when the shell open failed), and the Shizuku control-pipe read end
  (one FD per capture session) all close what they own now. Concurrent
  provider `connect()` attempts are serialized by a mutex instead of racing
  to duplicate sessions.

### Fixed — app and data plumbing

- **The capture switches moved nothing.** "Auto-record calls" and "VoIP call
  capture" were plain `SharedPreferences` getters wired into controlled
  `Switch` composables — tapping wrote the pref but recomposed nothing, so
  the knob stayed put until an unrelated update. Both settings now have
  Compose-observable mirrors (the same pattern the theme and animations
  switches already used), and the recording engine reads the mirrors live.
- **Same-millisecond log entries crashed the notification center.**
  `LazyColumn` keys derived from timestamps alone collided on burst failures
  (Android clock granularity is 10–15 ms) and threw
  `IllegalArgumentException` on open. Error and activity ids are index-tagged.
- **The update page came back after Cancel on recreation.** The notification
  that starts a dead activity becomes the launch intent; a fresh instance's
  intent dedup was 0, so rotation re-opened a cancelled page. Recreation no
  longer replays intents.
- **Updater state-machine hardening.** The download state is claimed
  synchronously (a fast double-tap could run two downloads into one file and
  hand a corrupt APK to the installer), an explicit Cancel also cancels the
  pending download-after-grant intent, concurrent checks are guarded by an
  in-flight flag (rotation no longer doubles the API quota spend), and
  `CancellationException` is rethrown instead of being mistaken for a network
  failure.
- **Event-log writes are serialized.** `append`/trim ran unsynchronized
  across the detection lane, recorder threads and the sweep — a concurrent
  trim could eat entries appended in between.
- **The orphan sweep stops re-reporting.** Directories with audio but no
  journal were reported on every launch forever; the sweep now persists the
  synthetic orphan. Journal write failures surface through a hook, and a
  failed rename no longer leaves `.tmp` debris.
- **The old notification center is disposed on a privilege-mode switch** —
  previously every swap leaked its eager collector and health subscription
  for the life of the process.
- Shared filesystem roots are built from `StorageLayout` constants instead of
  string literals (the desync class of bug the finalize-path fix came from).

### Added

- **Live input level in the capture diagnostics card** — the last unchecked
  M3 roadmap item. While a session records, the engine's pump loop computes
  the RMS of the stream (~10 updates/s) and the Settings → Capture card
  renders it as a meter with a percentage, plus a hint when the meter sits
  flat. Working sources, rates and VoIP arm state were already there; M3's
  diagnostics surface is now complete.

## [0.3.8] — 2026-12-02

The updater-honesty release. No new capture surface — instead, the check
that v0.3.7 made *survivable* is made *unfailable* and *truthful*: four
GitHub sources stand behind every check, and a failure now says what
actually happened instead of one blanket "Couldn't reach GitHub".

### Fixed
- **The update check can no longer fail while a release exists.** v0.3.7's
  chain had two single points of failure left. First, `/releases/latest` —
  the API endpoint the whole chain opened with — answers **404** whenever
  the newest release is a draft or a *prerelease*, and also serves stale
  404s for minutes right after a release is published (observed on
  `L-Malakar/oneCR` the day 0.3.7 shipped: the web page already redirected
  to tag `0.3.7` while the API still 404'd). Second, a spent quota (403)
  or blocked `api.github.com` still left everything riding on one CDN page.
  The checker is now a four-source chain: REST `releases/latest` (rich
  payload) → REST **`releases` list** (new — ordered newest-first, immune
  to the 404 blind spots, same quota cost) → the CDN `releases/latest`
  page → the plain CDN `/releases` page (new — its tag links survive even
  a quirky or tagless latest page). Any one of the four carrying the
  release is enough.
- **Failure reasons stopped lying.** A reachable GitHub with nothing
  installable (repo without published releases, a tagless "no releases"
  page) used to render as "Couldn't reach GitHub — tap to retry", sending
  the user debugging a network that was fine. `UpdateCheck.Failed` now
  carries a reason — `network` vs. `no-release` — and the About row
  renders them differently: "GitHub holds no published oneCR release" is
  advice, not an error report.
- **Tighter check timeouts** (connect 10 s → 8 s, read 15 s → 12 s): the
  chain is longer now, so each hop fails faster; a full worst-case check
  still completes well inside the spinner's patience.
- The `Accept: application/vnd.github+json` header is now sent only to
  `api.github.com` — the CDN pages negotiate plain HTML.

### Tests
- The suite grew by five methods — **217 green unit-test runs** (debug and
  release variants both execute the JVM suite): the releases-list parser
  (skips an asset-less prerelease, extracts the newest installable
  release), the list-endpoint rescue of a 404ing `/releases/latest`, the
  two distinct failure reasons, and the `/releases`-page rescue of a
  tagless latest page.

## [0.3.7] — 2026-12-02

The VoIP capture release. **oneCR now records internet calls too** — the
M3 dual-path mix that v0.3.6 called "the next M3 step" ships here, and with
it the fix for the update checker that kept failing on mobile networks.

### Added
- **VoIP dual-path capture (M3).** Settings → Capture → **Arm VoIP capture**
  walks the arming flow: the microphone permission first (optional — the mix
  degrades to playback-only when declined), then the system MediaProjection
  consent dialog. The armed recorder service parks on a foreground notice
  with the `mediaProjection|microphone` FGS types and stays armed across
  sessions until disarmed — `startForeground` picks the type per session kind
  (specialUse for shell sessions as in v0.3.6), and the typed service is
  started *before* the engine claims the projection, as Android 14 requires.
  Consent is requested per session: Android demands fresh consent for every
  MediaProjection, so arming in Settings is the repeatable opt-in.
- **The dual-path source (`voip.VoipPcmSource`).** While armed, a detected
  internet call with auto-record on records **playback capture**
  (MediaProjection; MEDIA/GAME/UNKNOWN usages) plus the app's own
  **microphone**. Three threads (two bounded-queue readers, one mixer) feed
  a piped PCM stream the engine pumps into the normal WAV — and the raw
  per-path streams are kept beside it (`playback.wav` / `mic.wav`) for the
  M5 per-speaker labeling. Gated twice: the persisted
  auto-record-internet-calls switch AND the armed session.
- **The mixer (`voip.PcmMixer2`).** Real-time sources never deliver in
  lockstep, so each input keeps a bounded carry buffer; the mixer consumes
  `min(framesA, framesB)` as a saturating sum and passes a lone path through
  untouched — a one-path recording is still a recording. Pure JVM, unit
  tested (the carry math, whole-frame rules, and the memory guard for a
  stalled consumer).
- **`PcmSource` — one engine, two sources.** The shell stream
  (`CaptureStream` → `ShellPcmSource`) and the VoIP mix implement the same
  small interface (PCM stream + granted rate + stop), so the v0.3.6 engine,
  journal and notification treat cellular and VoIP sessions identically.
- **Honest capability notes, in the app and in the docs.** Android never
  exposes another app's voice stream to playback capture
  (`USAGE_VOICE_COMMUNICATION` is protected by policy) — the playback path
  catches the media-style audio around a call; the far end reaches the
  microphone acoustically (speakerphone recommended), and while the VoIP app
  itself captures voice, some devices silence oneCR's mic path (concurrent
  capture policy) — the mix degrades to whichever path delivers audio and
  notes it in the event log. VoIP capture needs **Android 10+ (API 29+)**,
  checked at runtime with a clear error otherwise.
- **New manifest lines.** `RECORD_AUDIO` (the optional mic path),
  `FOREGROUND_SERVICE_MICROPHONE` + `FOREGROUND_SERVICE_MEDIA_PROJECTION`
  (the armed VoIP service types); the recording service now declares
  `specialUse|microphone|mediaProjection` and picks per session.
- Version bumped to 0.3.7 (versionCode 15).

### Fixed
- **The update checker's "Couldn't reach GitHub" — root cause, not retry.**
  Both the automatic check (every app open) and the manual one (About →
  Check for updates) failed on mobile networks: the unauthenticated
  `api.github.com` REST quota is 60 requests/hour **per IP**, and carrier
  NAT puts thousands of phones behind one address — exhausted within
  minutes, every check a 403. The checker is now two-stage: the REST API
  first (rich payload: notes, date, assets), then a fallback that reads the
  same release from `github.com/L-Malakar/oneCR/releases/latest` (CDN
  fronted, no quota), parses the tag from the page, fetches the
  `expanded_assets` fragment for the APK URL, and finally derives the
  canonical asset name this project has always published. Notes and date
  stay empty on the web path rather than being fabricated. The HTTP client
  also sends an explicit `User-Agent` — some carriers strip the platform
  default, and GitHub rejects requests without one. The web-path parsers
  and the whole fallback chain are under canned-response unit tests.

### Tests
- The suite grew from 179 to **207 green unit tests**: the `PcmMixer2` frame
  math (saturation, carry, one-path pass-through) and the update-checker web
  fallback (page/asset parsers, fallback chain, both failure modes).

## [0.3.6] — 2026-11-28

The capture release. **oneCR records cellular calls again — properly, this
time.** The M3 capture engine that v0.3.2/v0.3.3 first sketched and the
v0.3.4 chassis rework had reduced back to tested foundations is now rebuilt
on the v0.3.5 module structure end to end: a privileged shell capture process
opens the telephony audio sources, streams raw PCM into the app over its own
channel, and the tested `WavWriter`/`RecordingJournal` pair writes the file
with crash recovery. Plus the change that finally, permanently ends the CI
failure streak.

### Added
- **Shell capture engine (M3).** A tiny framework-only entry point
  (`CaptureMain`) ships inside the APK and is spawned as the adb-shell user
  (UID 2000, which holds `CAPTURE_AUDIO_OUTPUT`) via
  `CLASSPATH=<apk> app_process` — through a dedicated streaming `shell,v2:`
  TLS session in embedded-ADB mode, or over binder pipes in Shizuku mode.
  `probe` reports which (source, rate) combinations really return audio;
  `start` streams raw 16-bit mono PCM to the app, which wraps it into a WAV.
  The app process itself never opens the microphone — no `RECORD_AUDIO`
  permission needed for the shell path.
- **Capability probe + fallback chain (M3).** The probe walks VOICE_CALL →
  VOICE_DOWNLINK/VOICE_UPLINK → MIC at 16 kHz/8 kHz/44.1 kHz, detects the
  "opens but feeds silence" OEM quirk, and picks the chain the recorder
  follows: VOICE_CALL → (dual, next step) → mic. The result powers source
  selection and the new Settings diagnostics card.
- **Auto-record (default ON)** — a detected cellular call starting drives the
  recorder (the engine stays decoupled from :service:detection via a single
  `onCallStateChanged` hook; VoIP auto-capture waits for the MediaProjection
  mix). Manual recordings survive the call ending; auto ones stop with it.
- **"Record now" on the Dashboard** — a second control row under the detection
  Start/Stop buttons records anytime, with the live source shown while it
  runs. The universal fallback while the probe finds nothing better.
- **Capture card in Settings** — auto-record switch, live recorder state and
  the **Run audio probe** button with its chain/rate report (working sources,
  sample rate, OEM quirks — the first slice of the capture diagnostics screen).
- **Recording notification** — a `specialUse` foreground service with a live
  chronometer and a Stop action while a session runs; it stops itself when
  the engine goes idle (same failed-start guard as the detection service).
- **Journal integration** — the engine writes the v0.3.4 journal only after
  the stream opens (a failed start leaves nothing behind), finalizes against
  the verified file size, and the per-app-start orphan sweep still marks
  crashed takes. `CaptureProtocolTest` ports the probe-parser and
  chain-selection tests back into `:privilege:api`.
- Version bumped to 0.3.6 (versionCode 14).

### Fixed
- **CI: the Maven Central 429 root cause is gone (the workflow request).**
  Since the v0.3.2 "skip the mirror on runners" decision, every cold CI build
  resolved Kotlin/kotlinx/third-party artifacts straight from
  `repo.maven.apache.org`, which rate-limits GitHub Actions runner IPs with
  HTTP 429 — a hard failure Gradle cannot retry around (the v0.3.5 retry
  loop proved it: each attempt died on a fresh 429). `settings.gradle.kts`
  now reverses that decision: on CI, Central-hosted artifacts resolve from
  **Google's full Maven Central mirror** (`maven-central.storage-download
  .googleapis.com` — a global CDN that does not rate-limit), with
  `mavenCentral()` kept last as the canonical fallback; local builds keep
  the Aliyun mirror exactly as before. The v0.3.5 network-tolerant retry
  wrapper and its failure-diagnostics artifact stay as belt-and-braces.

## [0.3.5] — 2026-11-26

The reliability release: a CI that finally runs, a manual update check you
can actually test, and a flat minimal pass over the main screens. Built on
the true v0.3.4 chassis — no chassis changes.

### Fixed
- **GitHub Actions "keep failing" — root cause found and removed (v0.3.5
  task 1).** Every push since v0.3.4 produced a run that failed in seconds
  with **zero jobs**, named `.github/workflows/android.yml` instead of the
  workflow's title. That is the signature of a file GitHub cannot parse:
  the release job's step name contained an unquoted colon —
  `- name: Guard: release notes for this tag must exist` — and a plain
  YAML scalar may not contain `: `. One line, every build dead. The
  workflow is now a clean rewrite (see below), validated as YAML and kept
  100% ASCII so a web-editor upload can never introduce invisible
  characters again.
- **The tag-release job is gone on purpose.** CI has no signing keystore,
  so an auto-published release APK would have been debug-signed and unable
  to install over the real release. Releases stay hand-built with
  `build.bat` + the local keystore; CI builds and tests only.

### Added
- **Manual "Check for updates" on the About page (v0.3.5 task 3).** A new
  row under the brand header runs a real `releases/latest` check on demand:
  - checking shows an inline spinner ("Talking to GitHub…");
  - up to date answers right in the row — "You're on the latest version" —
    and quietly resets a few seconds later;
  - offline or rate-limited shows "Couldn't reach GitHub — tap to retry";
  - a newer release raises the full update page and the notification
    exactly like the automatic launch check (and re-raises it even after a
    previous Cancel, since the update is session-sticky by design).
  - `UpdateCoordinator` gained the `ManualCheck` state machine and
    `checkNow()`; the automatic launch check is unchanged.
- **`workflow_dispatch` on the CI workflow** — a "Run workflow" button on
  the Actions page, so CI can be exercised without pushing.

### Changed
- **Flat minimal design pass (v0.3.5 task 2).** The v0.2.6-grade chassis
  (theme engine, animations, icon tiles, motion switch) is untouched; the
  visual noise was:
  - dashboard stat tiles are flat tonal surfaces now — no elevation, no
    shadow — and their decorative captions ("cellular + VoIP", "rolling
    window") are gone; state captions stay;
  - corner radii are unified: hero 20 dp, cards 16 dp, rows 14 dp, and
    every chip (version, kind, milestone) is a full pill;
  - the same treatment reached Settings' milestone chips and the event
    log's kind chips.
  - **The notification center and the setup wizard are intentionally
    untouched**, as requested.
- **CI workflow rewrite.** Renamed `oneCR CI`: one `build` job — checkout,
  `chmod +x gradlew` (the repo stores it non-executable), JDK 17 (temurin),
  Gradle with the dependency-graph submission disabled, unit tests, debug +
  release APK artifacts — plus concurrency cancel and a 30-minute cap. The
  file is pure ASCII, newline-terminated, and parses clean.
- Version bumped to 0.3.5 (versionCode 13).

### Note for the updater
- GitHub's `releases/latest` — the endpoint both the automatic and the new
  manual check use — **excludes releases marked "pre-release"**. All of
  v0.2.1–v0.2.4 are pre-releases, so the endpoint answered 404 and no check
  could ever find anything. Publish v0.3.5 as a **full release** (leave
  "Set as pre-release" unchecked) and both checks start working.

## [0.3.4] — 2026-11-26

The updater release, plus the About page the Settings list always wanted to
shed. oneCR can now see its own GitHub releases and walk the user through an
install end to end; About moved out of Settings into a standalone page behind
a new ⓘ icon; the whole UI got a minimal-copy pass; and the first tested
M3 foundations (WAV writer + recording journal) landed. This release also
folds in the CI robustness work and the v0.3.3 update-system request that
never made it out of the build machine.

### Added
- **In-app updater (the v0.3.3 request, shipped here).** On every app open
  oneCR calls GitHub's `releases/latest` (read-only, no identifiers) and
  compares against the running version:
  - a newer release raises a **full-screen update page above everything**
    — version arrow (`v0.3.1 → v0.3.4`), publish date, "What's new" notes
    and **Cancel / Update** buttons;
  - the same news arrives as a **notification** whose expanded form carries
    the release notes plus **Cancel and Update action buttons**;
  - tapping the notification (or its Update action) opens the app straight
    on the update page — `singleTask` + intent extra, no activity stacking;
  - **Update** asks for the "Install unknown apps" grant
    (`ACTION_MANAGE_UNKNOWN_APP_SOURCES`, `REQUEST_INSTALL_PACKAGES`) when
    needed, and the download continues automatically the moment the user
    returns with the grant;
  - the APK streams into `files/updates` with live progress (percent, kB),
    retries on failure, and a finished download is handed to the system
    installer automatically via FileProvider.
  - Cancel hides page + notification for this session only — the update
    comes back on the next app open, by design.
- **About page (v0.3.4 task 2).** The full About section was cut from the
  Settings list and rebuilt as a standalone page behind a new ⓘ icon beside
  the notification bell in the top-right corner — same slide-in pattern as
  the notification center, with the brand header, version chips, the six
  link rows (Project, Developer, Bug report, Privacy, License, Build) and
  the re-run-setup shortcut.
- **M3 recorder foundations (roadmap task).** `WavWriter` — an incremental
  16-bit PCM WAV writer that patches RIFF/data sizes in place on finalize
  and leaves a recognizable zero-size crash signature — and
  `RecordingJournal` — per-recording `journal.json` with atomic writes and
  an orphan sweep (`stale-started` / `journal-missing` / `final-missing`)
  that marks but never deletes. A sweep runs once per app start and logs
  what it found. 14 new unit tests cover both.
- **Update-system unit tests.** A dependency-free recursive-descent JSON
  parser (MiniJson), the `releases/latest` parser and the numeric version
  comparison (`0.3.10` > `0.3.4`, prerelease handling) are JVM-tested —
  12 new tests, fake-fetch injected, no network in tests (79 total, all
  green).

### Changed
- **Minimal-copy UI restyle (v0.3.4 task 3).** Fewer words everywhere:
  dashboard buttons `Start` / `Stop` / `Re-check`, "No calls yet",
  `Cellular on · VoIP off · recording in M3`, the privacy one-liner footer,
  Settings helper lines trimmed to one short line each (theme, animations,
  battery, permission links, mode picker), and the Library/About copy
  reduced to single lines. The v0.2.6 chassis — animations, theming,
  icon-tile cards — is untouched.
- Version bumped to 0.3.4 (versionCode 12).

### Fixed
- **CI workflow robustness (the v0.3.2 request).** The Aliyun Maven mirror
  — added locally to dodge Maven Central rate limits — is now skipped on
  GitHub Actions runners (`CI` env guard in settings.gradle.kts), removing
  the one repository difference between green local and red remote builds.
  Jobs gained hard `timeout-minutes`, the Gradle wrapper jar is validated
  before first use, and the setup-gradle dependency-graph submission (which
  can 401 on default token permissions) is disabled.

## [0.3.3] — 2026-11-26

The stopgap capture build plus the self-update release (versionCode 12).
**v0.3.3** shipped two headline features and one CI fix.

### Added
- **Capture engine — first slice, through the app's own audio path.** The
  Dashboard's **Record now** button and the Settings **auto-record switch**
  (off by default in this build) drive the recording pipeline:
  - **probe-verified source fallback** — before recording, oneCR verifies the
    candidate audio sources actually produce sound (many OEMs accept
    `VOICE_CALL` but feed it silence on Android 11+) and walks the chain
    VOICE_CALL → microphone; nothing working means a clear event-log entry,
    not empty files;
  - **streaming WAV writer** — canonical RIFF headers, sizes patched on stop;
    the crash-recovery journal and orphan sweep keep (and repair) recordings
    when the process dies mid-call;
  - **microphone-typed foreground service** with a Stop action and a privacy
    chip, stopping itself when the session ends;
  - **capture probe in Settings** (Settings → Capture → Run capture probe)
    reporting exactly which sources work on the phone.
- **Update checker — oneCR updates itself.** One public GitHub API URL,
  throttled to once per hour, nothing identifying in the request: a
  "oneCR v0.3.3 available" notification whose expanded form carries the
  release notes with **Update / Cancel** actions; a full-screen **update
  page above everything** (version banner, notes, size, "View on GitHub");
  the **"Install unknown apps" grant** requested first, then a live-progress
  APK download, **SHA-256 verified against SHA256SUMS.txt**, handed to the
  system installer automatically. Cancel snoozes that version for 24 hours;
  a newer release overrides the snooze; About → **Check for updates** runs a
  check on demand.

### Fixed
- **The release workflow can publish again** — tag pushes never triggered the
  build job (branches-only trigger), so the tag-gated release job was skipped
  forever; tags now start CI.
- **Restored two embedded-ADB protocol files** (`PairingCipher`,
  `PairingStore`) and the HKDF test vectors lost from the source tree; the
  full TLS 1.3 + SPAKE2 + AES-128-GCM pairing mock re-verifies the protocol.

### Known limit (superseded)
- This step recorded through the app's own audio path — most Android 11+
  devices silence `VOICE_CALL` for normal apps, so recordings used the
  microphone fallback (near end; far end via speakerphone). The privileged
  shell capture dex — the telephony mix every device grants — returned as the
  proper path in v0.3.6 after the chassis rework.

## [0.3.2] — 2026-11-24

The capture engine lands (M3 step 1). **oneCR records cellular calls for the
first time** (versionCode 12): the privilege bridge paired in v0.3.0/v0.3.1
spawns a tiny capture process as the adb-shell user — the process that holds
`CAPTURE_AUDIO_OUTPUT` — and streams the telephony mix into a WAV file. No
root, no PC, no extra app: the same embedded-ADB pairing, now with audio on
the other end of the pipe.

### Added
- **Cellular call recording through the shell bridge** — a capture process
  (`CaptureMain`, part of the APK) opens `VOICE_CALL` as UID 2000 and streams
  raw PCM over a dedicated second TLS session; the app wraps it into a WAV.
- **Auto-record** on detected incoming/outgoing cellular calls
  (Settings → Capture → Auto-record calls, default ON) — recording starts
  when the call connects and stops when it ends.
- **Record now** button on the Dashboard — manual recording anytime, the
  universal fallback; it keeps recording after the call ends until stopped.
- **Capture probe** (Settings → Capture → Run audio probe) — opens every
  privileged audio source × sample rate briefly and reports which return real
  audio, plus the fallback chain the recorder follows (VOICE_CALL →
  downlink+uplink dual → mic).
- **Crash safety** — a `journal.json` per recording; if the process dies
  mid-call, the next start sweeps the orphan, patches the WAV header sizes
  and marks it recovered — the audio survives.
- **Recording notification** with a live timer and a Stop action.

### Fixed
- **CI green again** — the release job's step name contained an unquoted
  colon (`Guard: release notes for this tag must exist`), which plain YAML
  forbids; GitHub rejected the whole workflow on every push since v0.3.0
  (runs failed in seconds with zero jobs). The name is quoted; the file is
  kept pure ASCII so a web-editor upload can never reintroduce invisible
  characters.

### Known limits (next M3 step)
- VoIP calls (WhatsApp etc.) were detected but not recorded — the
  MediaProjection playback-capture mix joins in a later M3 step.
- The downlink/uplink **dual-stream** capture existed at the protocol level;
  this release recorded the mixed stream.

## [0.3.1] — 2026-11-24

The UI/UX restoration release. **v0.3.0 accidentally shipped an older UI
layer** — its build tree predated the v0.2.5/v0.2.6 polish, so the modern
dashboard and settings, the animation system, the notification-center header
and the 24×7 watcher persistence quietly vanished under the new ADB engine
(and its versionCode even went backwards, 5 after v0.2.6's 10). v0.3.1
rebuilds on the true v0.2.6 source and layers the v0.3.0 embedded-ADB
bridge on top: the app now has both the good UI and the new engine.

### Fixed
- **The v0.3.0 UI regression** — restored from v0.2.6: the modern dashboard
  (gradient command card, 2×2 stat grid, compact activity feed, roadmap
  card), the icon-tile settings panel with the segmented System/Light/Dark
  theme control, the motion module (`LocalMotionEnabled` + the Animations
  switch), the themed notification-center header, About rows with Developer
  and Report-a-bug entries, the top-bar home button, per-screen back
  handling with visited-tab history, settings scroll-position restoration,
  and the DayNight platform theme sync (window, bars, dialogs).
- **The 24×7 watcher persistence is back**: explicit `stopWithTask=false`,
  the `onTaskRemoved` notification re-assert and the `BootReceiver` reboot
  restart — present in v0.2.6, all missing from the v0.3.0 build.
- **versionCode regression**: v0.3.0 shipped code 5, lower than v0.2.6's 10,
  so Android refused in-place updates from v0.2.6. v0.3.1 ships code 11 —
  higher than every previous release — and updates in place over v0.3.0
  (same release keystore); from v0.2.x or earlier one uninstall is still
  needed (the keystore was rotated at v0.3.0).
- **Repository hardening restored**: the gradlew exec-bit CI fix and run
  concurrency (v0.2.3/v0.2.4) were missing from the v0.3.0 workflow; they
  are back alongside the v0.3.0 release-notes guard, and the Aliyun Maven
  mirror (Maven Central rate-limit workaround) returns in settings.gradle.kts.
- `appcompat`, `material-icons-extended` (the icon-driven UI) and the
  English-only `resourceConfigurations` strip are back in `:app` — all three
  were silently dropped by the v0.3.0 build.

### Added
- **Privilege mode picker in Settings** (v0.3.0 feature, restyled v0.3.1):
  embedded ADB vs Shizuku radio rows inside the modern bridge card; switching
  persists the choice, restarts the live health monitor and the notification
  center follows the new bridge.
- **Setup wizard: mode picker + pairing on the polished chassis** — the
  v0.3.0 bridge step (mode cards, 6-digit pairing-code UI, mDNS port search)
  now lives inside the v0.2.6 three-region wizard with animated steps, the
  fixed bottom bar and the one-by-one permission flow. Skip stays re-run-only.

### Changed
- Version bumped to 0.3.1 (versionCode 11).

## [0.3.0] — 2026-11-24

Milestone 2.5: **the embedded ADB bridge is real.** oneCR now pairs with the
phone's own Wireless Debugging (the Android 11+ `adb pair` protocol, implemented
on-device) — the privilege bridge no longer needs any third-party app. Shizuku
remains available as a switchable alternative. Still a detection-only build;
recording arrives in M3.

### Added
- **Embedded ADB privilege bridge** (`:privilege:embedded-adb`): a minimal
  on-device adb client that pairs with this phone's Wireless Debugging using the
  exact AOSP protocol — TLS 1.3 with client certificates, 64 bytes of RFC 5705
  keying material (label `adb-label\0`) mixed into the SPAKE2 password, SPAKE2
  over edwards25519 (BoringSSL variant), AES-128-GCM PeerInfo exchange, and the
  classic adb public-key line (android_pubkey encoding) exported to the device.
- **Local adb client**: TLS 1.3 + `CNXN` handshake and the `shell,v2:` service
  with stdout/stderr/exit-code frames, ACK semantics and stale-connection
  reconnect; `runShellCommand` runs as UID 2000 with no extra app.
- **Wireless-debugging discovery**: mDNS/NSD discovery of `_adb-tls-pairing` and
  `_adb-tls-connect` services so the pairing port is found automatically; the
  last known port is kept as a fallback.
- **Privilege mode picker**: choose embedded ADB or Shizuku during onboarding or
  in Settings; the choice persists and switches the live health monitor. The
  setup wizard's bridge step shows per-mode guidance (pairing code + port UI for
  embedded ADB, install/start/grant/verify for Shizuku).
- **Wizard Skip button on re-run only**: the setup wizard offers Skip (top
  right) exclusively when re-run from Settings — first launches walk through
  setup to avoid accidental skips.
- **Unit tests**: SPAKE2 cross-validated against an independent Python
  reference implementation (deterministic vectors, both roles), RFC 5869 HKDF
  vectors, AES-128-GCM cipher vectors, X.509 + android_pubkey structure tests,
  and end-to-end TLS pairing/shell sessions against mock servers — 24/24 green.
- Bundled **Conscrypt** (BoringSSL) so `SSL_export_keying_material` is available
  on-device; the APK grows to ~9.5 MB with per-ABI native TLS libraries.

### Changed
- Manifest gains `INTERNET` — used exclusively for local TLS sockets to the
  phone's own adbd (and, in M5, model downloads); oneCR still sends nothing
  anywhere.
- README overhauled (download button, embedded-ADB setup guide, FAQ, developer
  section); release-notes folder now keeps only the latest version's file.
- Version bumped to 0.3.0 (versionCode 5).

### Known limitations
- Real-device pairing needs field validation (the protocol layer is covered by
  cross-implementation tests, but OEM adbd builds may differ) — report results
  in docs/COMPATIBILITY.md.
- No audio capture yet (M3); `probeCapture()` is still a stub.
- After a reboot the embedded bridge reconnects only once Wireless debugging is
  reachable over Wi-Fi again.
- Built from a stale source snapshot: the v0.2.5/v0.2.6 UI layer described in
  the v0.2.x entries was missing from this build — restored in v0.3.1.

## [0.2.6] — 2026-11-23

Motion-and-survival release: **the 24×7 watcher now truly survives closing
the app (and reboots), every screen animates with a settings switch, the
Settings panel got a modern icon-tile look, and About rows all open their own
pages.**

### Added
- **Animations everywhere + Animations switch** (default ON): tabs, settings
  sub-pages, the notification center, wizard steps, the setup/roadmap
  progress bars, stat-tile counters and the live status dots all transition
  with consistent slide + fade motion from a new `:core:designsystem` motion
  module (`LocalMotionEnabled`). The switch lives in Settings → Appearance;
  turning it off makes every swap instant. Persisted via
  `AppSettingsStore.animationsEnabled`.
- **The 24×7 watcher survives app close and reboot** (`:app`, `:service:detection`):
  `stopWithTask=false` is explicit on the detection service, `onTaskRemoved`
  re-asserts the foreground notification and logs
  "App closed — detection keeps running in the background", and a new
  `BootReceiver` + `RECEIVE_BOOT_COMPLETED` restarts the watcher seconds
  after a reboot when autostart was opted in during onboarding.
- **Battery-optimization protection**: a "Keep alive" card in Settings and a
  Dashboard banner detect a non-exempted ROM and offer a one-tap
  `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` request — the last piece the
  "notification disappears on close" puzzle needed on aggressive OEMs.
- **About rows open their own pages** (`:feature:settings`): Privacy by
  design → PRIVACY.md, License → LICENSE, Build → Releases. New **Developer**
  row (github.com/L-Malakar) and **Report a bug** row
  (github.com/L-Malakar/oneCR/issues), both one tap away.
- **Top bar home button** (`:app`): the logo + name block in the top app bar
  is now tappable and always returns to the Dashboard.
- **Skip button on the setup wizard** (`:feature:onboarding`): a top-right
  Skip on every step leaves the wizard without changing any setting — built
  for accidental "Re-run the setup wizard" taps.

### Changed
- **Settings panel restyle**: rounded icon tiles lead every card, the theme
  choice became a three-way segmented control (System / Light / Dark with
  icons), the Privilege bridge tile colors by health state, and cards use a
  softer 16 dp corner radius.
- **`docs/release-notes/` now keeps only the current release's notes**; the
  old per-version files were removed (the full history lives in
  CHANGELOG.md).

## [0.2.5] — 2026-11-23

Readability-and-dashboard release: **dark-mode text is finally correct
everywhere, the Dashboard grew a real visual hierarchy, and Settings keep
your scroll position.** Fixes the "black text never turns white" bug reported
on the v0.2.4 setup wizard and every other place the same latent bug hid.

### Added
- **App-wide content color** (`:core:designsystem`): `OneCRTheme` now
  provides `LocalContentColor = onBackground` for the whole tree. Compose's
  default for texts outside a `Surface` is plain black — invisible as a bug
  in light mode, unreadable on navy in dark mode. One change fixes the setup
  wizard's headline and bullets, the Dashboard hero title, the Permission
  center and Event log headlines, and the empty-state titles, in both themes.
- **Modern Dashboard** (`:app`): the v0.2.2 stack of same-looking status rows
  became a hierarchy — a gradient **command card** (brand row, live detection
  state with status dot + LIVE/OFF pill, capability line, Start/Stop and
  Re-check controls), an **at-a-glance 2×2 stat grid** (calls seen,
  permissions x/5, events logged, bridge state) with a conditional
  fix-me banner for degraded bridges, a compact **recent-activity feed**
  with kind chips and relative timestamps, and a **roadmap card** with a
  progress bar and next-up highlight.
- **Developer badge in the README**, between Platform and Version; the README
  logo now links to the latest release APK (same URL as the Download button).

### Fixed
- **Settings scroll position reset** (`:feature:settings`): the settings
  root's scroll state was created inside the root composable, so switching to
  the Permission center or Event log destroyed it and back navigation snapped
  to the top. The state is now hoisted above the page switch and saved with
  `ScrollState.Saver` — the list stays exactly where the user left it, across
  sub-pages, tab switches and process death.
- **Wizard steps carried the old scroll offset** (`:feature:onboarding`):
  advancing to a shorter step could land mid-content; every step now scrolls
  to its top on entry, and the "Set up oneCR" headline sets an explicit
  `onBackground` color.

### Changed
- Version bumped to 0.2.5 (versionCode 9). README download button, version
  badge and install/update instructions now point at v0.2.5; the feature
  table gained the v0.2.5 rows.

## [0.2.4] — 2026-11-22

Theme-and-controls release: **dark mode now follows the app everywhere, the
notification center has a real top bar, and the setup wizard's buttons are
pinned to the bottom.** Fixes the three dark-mode bugs reported on v0.2.3
(black panel title on navy, missing panel top bar, light-only setup wizard)
and shifts the UI further towards icons over prose.

### Added
- **Icon-driven UI** (`:app`, `:feature:*`): `material-icons-extended` joins
  the classpath (R8 strips unused icons; the release APK stays small). The
  setup wizard shows a per-step header icon and distinct permission-task
  icons (call log = history, notification access = active bell, battery =
  charging); Dashboard's Start/Stop detection buttons carry play/stop
  glyphs; theme choices get system-contrast / moon / sun icons; the guided
  permission flow, "Clear log" and the About rows grew leading icons, with a
  chevron on the Project home row.
- **Aliyun Maven mirror** (`settings.gradle.kts`): consulted before Maven
  Central for third-party artifacts because Central's HTTP 429 rate limiting
  aborted first-time builds on some IPs. Central remains the canonical
  fallback; CI behavior is unchanged.

### Fixed
- **Notification center title stayed black in dark mode** (`:app`): the
  hand-rolled header drew its title with the ambient content color, which
  defaults to black outside a Surface — black on navy. The header is now a
  real Material 3 `TopAppBar` (surface container, `onSurface` title, bell
  glyph, live status line, "Mark read" action) plus a divider under it —
  which also delivers the long-requested **top bar for the notification
  panel** (no bottom bar, as before).
- **"Set up oneCR" ignored the dark theme** (`:app`, `:core:model`): the
  Compose palette followed the theme setting, but the platform layer — the
  window background the transparent wizard draws on top of, system bars and
  platform dialogs — kept following the OS. The host activity is now an
  `AppCompatActivity` on a `Theme.AppCompat.DayNight` theme, and the
  persisted theme mode is synced through `AppCompatDelegate.setDefaultNightMode()`
  on app start and on every change, so **Dark pins dark everywhere, Light
  pins light, System follows the OS**. Every screen root additionally paints
  `colorScheme.background`, so no translucent surface can leak the light
  window underneath (onboarding, dashboard, settings root, permission
  center, event log, library).
- **Setup wizard buttons drifted with content** (`:feature:onboarding`): the
  Next/Back/Finish row was part of the scrollable column, so its position
  moved with each step's text length. The wizard is now a three-region
  column — fixed header (step icon + title + progress), scrollable step
  content, and a **fixed bottom bar** that always sits at the screen edge.
  Back and Finish gained arrow/check icons; the header/status/nav bar
  insets are handled by the screen itself since it renders without the
  shell's Scaffold.

### Changed
- Version bumped to 0.2.4 (versionCode 8). The GitHub Releases page hosts
  **v0.2.0 and newer** — the 0.1.x pre-releases were removed from the page;
  README and release notes now point new installs at v0.2.4 and describe the
  one-time uninstall path only for upgrades from those removed pre-releases.

## [0.2.3] — 2026-11-22

Polish release: **back navigation that behaves, a fixed dark theme, a
redesigned About screen and green CI.** System back now walks the user's
screen history (notification center → opener, settings sub-pages → root,
previous tab) and only exits after a second press at the root confirms it.
The Material 3 scheme maps every color role in both modes, so dialogs, menus,
switches and text fields finally match the navy palette in dark mode.

### Added
- **Back navigation with exit confirmation** (`:app`, `:feature:*`): a shell
  `BackHandler` coordinates a visited-tab history (`Dashboard ⇄ Library ⇄
  Settings`), the notification center and the onboarding wizard intercept back
  first via their own handlers, and the exit needs a second press within
  ~2.2 s ("Press back again to exit"). Sub-pages return to the settings root;
  the guided permission flow returns to its overview first. Tab history is
  `rememberSaveable`, so it survives process death; a persisted-but-renamed
  tab name now falls back to Dashboard instead of crashing.
- **Complete Material 3 color scheme** (`:core:designsystem`): both
  `darkColorScheme` and `lightColorScheme` now map every role — tertiary,
  errorContainer/onErrorContainer, outline/outlineVariant, inverse*,
  surfaceTint, scrim and all `surfaceContainer*` elevations. The dark
  `secondary` is a light slate (the old value was near-black on navy), light
  `primary` is a deeper teal for AA-contrast buttons, the warning tone uses a
  themed amber container pair, and the badge ink is a named token.
- **Themed window background** (`:app` res): `values`/`values-night`
  `onecr_window_background` colors remove the grey launch flash before the
  first Compose frame.
- **Redesigned About section** (`:feature:settings`): gradient brand header
  (logo, tagline, version/build chips), icon rows for Project home (deep-links
  to GitHub), Privacy by design, License and exact build, plus a setup-wizard
  button — all scheme-driven, no hardcoded colors.
- **CI fixes** (`.github/workflows/android.yml`): `chmod +x gradlew` after
  checkout in both jobs (Windows checkouts lose the exec bit → every Linux
  build failed with exit code 126 `Permission denied`), a concurrency group
  that cancels superseded runs, and a release-notes fallback so tagging without
  a notes file can no longer fail the publish step. `gradlew` ships with mode
  755 in the source archive; CONTRIBUTING.md documents the permanent
  `git update-index --chmod=+x gradlew` fix.

### Fixed
- **Notification center showed every error twice** — once under *Errors* and
  again under *Recent activity*. The activity feed now excludes error events;
  pinned by a new unit test (7 notification tests total).
- **Dashboard "Recent events" order** — the three latest events listed
  oldest-first; now newest-first like every other feed.
- Hardcoded `Color(0xFF14181F)` badge text and amber warning icon moved into
  the theme (`BadgeInk`, `tertiaryContainer`); dead imports and an unused
  local removed in `SettingsScreen`/`OneCRApp`.

## [0.2.2] — 2026-11-22

UX release: **a professional shell for the app — top bar + notification center,
one-by-one permission wizard.** Every screen now has a branded top app bar with a
notification bell (top-right); the bell opens a notification center that collects
everything the app needs, every error, and the activity log in one feed with an
unread badge. Permissions are no longer bundled: each tap asks for exactly one
thing.

### Added
- **Top app bar with notification center** (`:app`): a Material 3 `TopAppBar`
  (logo + current tab + version) on all main screens; the bell in the top-right
  shows an amber unread badge counting needs + errors + unseen activity, and
  opens the new **Notifications** page. The center has three sections:
  *Needs attention* (missing permissions with one-tap grant buttons, detection
  off with a start button, bridge repair), *Errors* (the new error event stream),
  and *Recent activity* (the event log as a feed). Opening it marks everything
  read; "Mark read" resets the badge.
- **Notification center model** (`:app/notify`): pure, unit-tested
  `NotificationItems.build()` composes the feed from the permission snapshot,
  bridge health, detection-running flag and event log; unread math
  (needs + errors + activity after last-seen, errors never double-counted)
  is pinned by 6 new unit tests. `NotificationCenter` combines the live flows;
  `notification_last_seen` persisted via `AppSettingsStore`.
- **One-by-one permission wizard** (`:feature:onboarding` + `:feature:settings`):
  the onboarding Permissions step was rewritten — each permission is a card,
  the active one is highlighted and its **Allow …** button fires exactly one
  system dialog per tap, then the next card activates (phone → call log →
  notifications (13+) → notification access → battery). The Permission center
  gains the same experience as **Guided setup**: "Step X of Y" with the
  rationale in front of every ask, per-item skip and exit.
- **Permission snapshot** (`core/model`): new pure `PermissionSnapshot`
  (phone / call log / notifications / listener / battery) published as a
  `StateFlow` by the app module and refreshed on activity resume and after
  every grant — replaces the old per-screen `refresh` counter hack, so every
  screen (wizard, permission center, notification center) updates reactively.

### Changed
- **UI polish:** `SectionHeader` (uppercase label) groups the Dashboard
  (Live status / Activity / Roadmap) and Settings (Appearance / Privilege
  bridge / Permissions and diagnostics / Coming next / About); the Dashboard
  hero carries a version chip and the Start/Stop buttons now reflect the real
  service state via the new observable `DetectionEngine.running` StateFlow;
  the nav bar and top bar are pinned to the theme surface color (the baseline
  grey `surfaceContainer` clashed with the navy palette); `StatusCard` gained
  semantic icon tones (PRIMARY / WARNING / NEUTRAL); roadmap icons no longer
  imply pending items are problems.
- **Error surface:** `EventLogEntry.KIND_ERROR` added; the detection service
  logs errors when the engine is missing, `startForeground` fails (and stops
  itself instead of being killed), or the engine throws — previously all of
  these failed silently. The Event log renders error entries with an
  error-colored badge; the notification center lists the last 10.

### Fixed
- Onboarding "Ready" step said "oneCR v0.2.0" regardless of the actual
  version — now injected from `AppInfo`.
- Event log list could collapse on small screens (`LazyColumn` now gets the
  remaining height via `weight(1f)`).
- Notification center badge math counts each error exactly once.

## [0.2.1] — 2026-11-22

Polish release: **theme setting + low-end device support.** The app now follows
the phone's dark-mode setting by default and can be pinned to Light or Dark from
Settings. Low-end devices get fewer idle wakeups and a smaller resource table,
and the docs/onboarding now state plainly that oneCR installs and detects on
Android 8+ (only the v0.3.0 embedded-ADB bridge will need 11+).

### Added
- **Theme setting** (`core/model` + `data/files` + `feature/settings`): new
  `ThemeMode` enum (SYSTEM / LIGHT / DARK, default SYSTEM) persisted through
  `AppSettingsStore`; an *Appearance* card in Settings with radio options;
  `AppContainer.themeMode` mirrors the preference as Compose state so a change
  recomposes the whole tree instantly and survives restarts.
- **`ThemeModeTest`** (`core/model`): 3 unit tests pinning the persistence
  contract (round-trip of storage keys, SYSTEM fallback for unknown values).

### Changed
- **Low-end optimizations:** on `ActivityManager.isLowRamDevice` devices the
  privilege health ping interval extends from 30 s to 2 min (binder-death
  callbacks remain instant); `resourceConfigurations` strips the ~40 unused
  AndroidX locales from the APK; docs now note the APK is universal
  (arm64-v8a / armeabi-v7a / x86 / x86_64) so 32-bit Android 8 phones install it.
- **Android 8+ messaging corrected:** README tagline, badges, onboarding
  Device-step text and `docs/COMPATIBILITY.md` now say detection + the Shizuku
  bridge run on Android 8+; the 11+ floor belongs to the v0.3.0 embedded-ADB
  mode only (comment on `PrivilegeHealthMonitor.platformSupported` updated).
  No behavioral gate changed — the runtime fallbacks
  (`PhoneStateListener` on API 26–30, `TelephonyCallback` on 31+,
  FGS type on 34+, `POST_NOTIFICATIONS` on 33+) were already in place.

## [0.2.0] — 2026-11-22

Milestone 2: **the privilege bridge and call detection are real.** oneCR now sees
cellular and VoIP call lifecycle events, shows them live, logs them locally, and
proves the shell (UID 2000) bridge that M3's capture engine will ride on. This is
still a detection-only build — no audio is recorded yet.

### Added
- **Shizuku privilege bridge** (`:privilege:shizuku`): binds a tiny AIDL shell
  service (`IShellService` — `exec`/`getUid`, nothing else) as a Shizuku user
  service running as shell (UID 2000); handles permission requests, binder
  death and reconnects; a "Verify bridge" action runs `id` and shows
  `uid=2000(shell)` when the bridge is healthy. The embedded-ADB bridge stays
  scoped to v0.3.0.
- **Privilege health monitoring** (`:privilege:api`): `PrivilegeHealthMonitor`
  publishes `StateFlow<PrivilegeHealth>` (state + human detail + next action)
  from a 30 s ping, provider-pushed binder events, and reboot detection via
  `Settings.Global.BOOT_COUNT`; the Dashboard and Settings show it live with
  one-tap repair actions.
- **Cellular call detection** (`:service:detection`): pure `CallStateMachine`
  (IDLE → RINGING → OFFHOOK → IDLE; incoming/outgoing/missed) fed by
  `TelephonyCallback` (API 31+) or `PhoneStateListener` (API 26–30), with
  post-call caller-ID enrichment from the newest CallLog row (number + cached
  contact name).
- **VoIP call detection heuristics**: debounced rule `ongoing CATEGORY_CALL
  notification from an allowlisted VoIP package AND voice-communication audio
  active` — `NotificationListenerService` (category flag only, never content)
  plus `AudioManager` playback configurations; package allowlist fixed in code
  and mirrored in the manifest `<queries>` (no `QUERY_ALL_PACKAGES`).
- **Detection foreground service**: specialUse FGS (honest sub-type, proper
  phoneCall/microphone types arrive with the M3 recorder) with a live
  notification that reflects the current call state.
- **Onboarding wizard** (`:feature:onboarding`): welcome → device check →
  Shizuku bridge setup (install / start / grant / verify) → per-OEM survival
  steps (auto-detected: OPPO/OnePlus/Realme, Xiaomi, Samsung, vivo) →
  permission grants → done. The bridge step is skippable — detection works
  without it.
- **Permission center** (Settings): every permission with live status, request
  actions, and the full "coming in M3+" list.
- **Event log** (Settings): every detection/privilege/service event, persisted
  as JSONL under `files/logs/events.jsonl`, viewable in-app with clear button.
- **Dashboard v2**: live call state card (ringing / on-call / VoIP app), live
  privilege bridge card, recent events feed, detection start/stop.
- Unit tests: `CallStateMachineTest` (8), `VoipHeuristicTest` (8),
  `EventLogStoreTest` (6) — 22/22 green.

### Changed
- First-launch experience now opens the onboarding wizard (main UI gated
  behind completion; re-runnable from Settings).
- Manifest: `READ_PHONE_STATE`, `READ_CALL_LOG`, `POST_NOTIFICATIONS`,
  foreground-service + specialUse permissions added; Shizuku provider merged
  in; `<queries>` limited to Shizuku + the VoIP allowlist.
- CI release job now triggers on **any** tag (previous `refs/tags/v*` filter
  never matched this repo's `0.1.x` tags) and publishes the APK as
  `oneCR-v<version>.apk`.
- R8 keep rules added for the Shizuku user service (loaded reflectively by the
  Shizuku server from this APK's dex).
- Version bumped to 0.2.0 (versionCode 4).

### Known limitations
- No audio capture yet (M3); the bridge's `probeCapture()` is a stub.
- Incoming numbers on some OEMs arrive only via CallLog post-call enrichment.
- VoIP detection depends on apps posting `CATEGORY_CALL` ongoing notifications;
  apps that don't (or that suppress notifications) won't be detected until the
  M3 manual-record fallback.

## [0.1.2] — 2026-11-22

### Fixed
- **"There was a problem parsing the package" on Android 10 and older phones.**
  v0.1.1 declared `minSdk 30` (Android 11+), so Android's package parser rejected
  the whole APK on older devices before it could even show the app icon — the
  error looked like a corrupt file but was an install-floor mismatch. The
  install floor is now **Android 8.0 (API 26)** across all modules, so the
  smoke-test APK installs on any modern phone. The production capture features
  still require Android 11+; that gate moves to runtime checks in M2 instead of
  blocking the install.
- APK now signed with **v1 + v2 + v3** signature schemes simultaneously
  (previously v2 only) for maximum compatibility across OEM package installers.

### Added
- The local signing keystore generated for prebuilt releases is now shipped in
  `.signing/` inside the source zip (still gitignored). `build.bat` reuses it,
  so APKs you build yourself install as in-place updates over the prebuilt
  release APK — no more signature-mismatch uninstall dance between the two.

### Changed
- Version bumped to 0.1.2 (versionCode 3).
- README install guide rewritten around the new Android 8+ install floor.

## [0.1.1] — 2026-11-21

### Added
- Official brand logo, fully vectorized from the original design: green handset,
  white "R" and "ONE" wordmark on the brand-red gradient circle
  (`docs/branding/logo.svg`, flat variant and PNG exports included).
- Real adaptive launcher icon (`ic_launcher_background/foreground/monochrome`)
  generated from the logo, with a themed-icon (Android 13+) monochrome layer.
- In-app branding: the full logo now heads the Dashboard screen.
- "Installing a prebuilt APK" guide in the README (Android 11+ requirement,
  unknown-sources, signature-mismatch and corrupt-download troubleshooting).
- This changelog.

### Changed
- Release builds now run R8 code shrinking + resource shrinking:
  the APK shrank from ~18 MB to ~1.5 MB (also far more robust to sideload
  transfer corruption).
- Version bumped to 0.1.1 (versionCode 2).

## [0.1.0] — 2026-11-21

### Added
- Milestone 1 skeleton: 17 Gradle modules (app, core×3, feature×3, privilege×3,
  service×2, data×2, ai×3) with M2–M5 interface stubs.
- Compose UI shell: Dashboard / Library / Settings navigation, Material 3
  dark-first theme.
- `build.bat` one-command Windows build: environment checks, first-run local
  keystore generation, release APK published as `oneCR\Android\oneCR-v<version>.apk`.
- Repository hygiene: MIT LICENSE, SECURITY.md, PRIVACY.md, CONTRIBUTING.md,
  GitHub CI (build + release workflow), dependabot, issue templates, CODEOWNERS.
- docs: ARCHITECTURE.md, ROADMAP.md, COMPATIBILITY.md, BRANDING.md.
