# The oneCR Rollback Safety Net — the working plan (v0.3.23)

This document is the design contract for the rollback system rebuilt from zero
in v0.3.23. It states the problem, the immutable Android constraints, the two
supported ways (helper app and manual), the exact step-by-step flows, the
compatibility matrix, and the acceptance test every release must pass before
it ships.

---

## 1. The goal, in one sentence

A user on any oneCR version must be able to go to **Settings → Roll back**,
pick any older release, and end up on that older version **with every
recording, setting and log intact** — through the **rollback helper app** or
**fully manually**, and both ways must work exactly.

## 2. Why every attempt before v0.3.23 failed

| Version | What was tried | Why it failed on real devices |
|---|---|---|
| 0.3.13–0.3.16 | Helper app as an invisible automaton | The dance ran behind the user's back; when it stalled, the only feedback was "App not found" with nothing to tap. |
| 0.3.17–0.3.21 | Silent helper dance + silent startup restore sweep | Two silent systems. The sweep read the Downloads archive through MediaStore — but Android 10+ **orphans** a file written by an app once that app is uninstalled, so the freshly installed old version could not read its own predecessor's archive. Silence + no read = "the data can not load". |
| 0.3.22 | Helper removed; three step buttons inside oneCR | Step 1 **uninstalls the app that hosts steps 2 and 3**. The moment the user confirmed the uninstall, every instruction vanished — the user was stranded mid-rollback with only the Downloads folder. The worst version. |

## 3. The physics we must design around (not fight)

1. **Android refuses a downgrade install.** Installing an older APK over a
   newer build fails with `INSTALL_FAILED_VERSION_DOWNGRADE`. The only
   consumer-grade route is **uninstall first, then install** (exception: the
   privilege bridge's `pm install -r -d`, the in-place way, unchanged).
2. **An uninstall deletes every private byte** of the app — databases,
   preferences, recordings. Whatever must survive has to leave the app's
   private storage **before** the uninstall.
3. **Public Downloads is not safe either** (Android 10+): the archive the app
   wrote to `MediaStore.Downloads` is *orphaned* by the uninstall — the fresh
   install can no longer read it without grants, and on Android 13+ not even
   then. The only reader-independent storage is **another app's private
   storage** — i.e. the helper — or a **user-mediated file pick** (SAF).
4. **No app can write another app's private storage.** Data can only re-enter
   the freshly installed oneCR through code **inside that version** (a push
   handler or a restore screen). Versions without any restore code
   (≤ v0.3.16) physically cannot load data back — the plan handles them
   honestly instead of pretending.
5. **A dying app cannot guide anyone.** The actor that walks the user through
   steps 2+ (after the uninstall) must live outside oneCR (the helper), or be
   printed instructions the user follows alone (the manual way).

## 4. The architecture — two first-class ways, one lifeline

Both ways share the same **pre-flight** (run inside the current version,
before anything destructive):

1. The **data backup** — every database, preference file and recording is
   zipped, verified (central-directory check), and written to
   `Download/oneCR-data-backup-v<version>-<timestamp>.zip`.
2. The **rollback APK** — the chosen older release is downloaded from GitHub
   and staged into `Downloads` as `oneCR-v<version>.apk`.
3. The **compatibility check** — the chosen target is checked against the
   matrix in §7; a target that cannot load data back triggers an explicit
   warning **before** anything is deleted.

### Way A — Guided (the rollback helper, rebuilt as Helper 2.0)

The helper returns as the opposite of the old automaton: **a visible app with
a launcher icon, a four-step checklist, and one button per step**. It never
does anything the user did not tap, never deletes itself, and holds the
lifeline in its own private storage — the one place that survives oneCR's
uninstall and stays readable no matter what Android does to Downloads.

```
oneCR (current)                         Helper 2.0                        old oneCR
──────────────                          ──────────                        ─────────
[backup .zip created & verified] ──┐
[old APK staged to Downloads]   ──┼──► HAND-OFF: helper copies the
                                   │    APK + the backup into its OWN
                                   │    private storage (step 0 done)
                                   │
                                   ├─ STEP 1 button: "Uninstall oneCR"
                                   │   → Android's own uninstall dialog
                                   │   → PACKAGE_REMOVED flips the state
                                   │
                                   ├─ STEP 2 button: "Install oneCR v<x>"
                                   │   → system installer + helper's own
                                   │     content URI (no Downloads race)
                                   │   → PACKAGE_ADDED flips the state
                                   │
                                   └─ STEP 3 button: "Load your data back"
                                       → launches oneCR with the backup's
                                         content URI in the extras
                                       ├─ v0.3.17–0.3.21: restores automatically (old protocol, byte-compatible)
                                       ├─ v0.3.22:      opens its own Finish-rollback wizard
                                       └─ v0.3.23+:     shows "Your data arrived — Load my data" (one tap)

                                   STEP 4 (optional): clean up the held
                                   files / uninstall the helper — NEVER
                                   automatic.
```

Key properties:

- **The user drives, the helper enables.** Every step is an explicit button;
  the state below each step updates live from the system's own
  `PACKAGE_REMOVED` / `PACKAGE_ADDED` broadcasts. Nothing races, nothing is
  silent, every screen says what to do and what you should see next.
- **The push protocol is the old one.** The helper launches oneCR with the
  extras `com.lmalakar.onecr.rollbackhelper.extra.RESTORE_URI` /
  `...RESTORE_VERSION` (identical strings to v0.3.17–v0.3.21), so it works
  against every helper-aware version ever shipped, old and new.
- **Finds itself.** With a launcher icon, the helper is reachable after
  oneCR is gone — the exact moment guidance matters most.
- **Same package id** (`com.lmalakar.onecr.rollbackhelper`, versionCode 7):
  installing Helper 2.0 cleanly replaces any leftover helper from
  v0.3.13–v0.3.21.

### Way B — Manual (no helper involved at all)

```
oneCR (current)                                   old oneCR
──────────────                                    ─────────
1. Backup .zip + old APK land in Downloads
2. Step 1 button "Delete the installed version"
   → Android's uninstall dialog
   (the sheet prints the FULL post-uninstall
    instructions BEFORE the uninstall fires)
3. The user: open Downloads → tap
   oneCR-v<x>.apk → Install → open oneCR
                                                   4. First launch probes
                                                      Downloads for the backup:
                                                      → found by name → the
                                                        restore screen:
                                                        "Load my data" (one tap)
                                                      → not readable (Android
                                                        13+ orphans it) →
                                                        "Pick the backup file"
                                                        (SAF picker, no
                                                        permission, every
                                                        Android version)
                                                   5. Restore → verify →
                                                      restart into the
                                                      recovered data.
```

The permanent escape hatch: **Settings → Roll back → "Restore a data
backup"** opens the same restore screen any time, for any archive, on any
Android version (SAF needs no permission). A dismissed wizard can never
strand the data — the manual door never closes.

## 5. What exactly each artifact is

| Artifact | Where it lives | Survives the uninstall? | Readable by the fresh install? |
|---|---|---|---|
| Data backup .zip | `Downloads/` (user-visible) | Yes | Android 8–9: with the storage grant. Android 10–12: with the media grant. Android 13+: only via the SAF picker. |
| Rollback APK | `Downloads/` | Yes | Installed by the user's tap (any file manager / system picker). |
| Helper's copies | Helper's private storage | Yes (helper is not uninstalled) | Yes — the helper serves them through its content provider with a read grant. |
| oneCR staging copy | oneCR private `files/updates/` | **No** (deleted with the app) | n/a — exists only as the pipeline's build target and the hand-off source. |

## 6. The restore contract (what "data intact" means)

1. **Archive roots**: `databases/`, `shared_prefs/`, `files/` (minus the
   transient `files/updates/` staging). Restore writes exactly these three
   roots back, path-sanitized (no traversal, no unknown roots).
2. **Verification before trust**: the archive's central directory must open
   and contain entries before it is ever offered for restore.
3. **Idempotence**: a restore marker (in the app-specific external dir,
   outside every archive root) records restored archive names — a replayed
   push or a rescan never restores twice.
4. **Fresh process**: after a successful restore the app restarts — restored
   `SharedPreferences` are only read by a new process.
5. **Restarts, never lies**: success states the file count; failure states
   the reason and leaves the archive untouched for a retry.

## 7. The compatibility matrix (honest, shown in-app and in the README)

| Rollback target | Helper push | First-launch restore | Manual restore |
|---|---|---|---|
| v0.3.23+ | **Full** — one-tap "Load my data" confirm screen | **Full** — auto-detected, one tap | **Full** — SAF picker + granted-storage route |
| v0.3.17–v0.3.21 | **Full** — old protocol, automatic restore | Sweep (unreliable on Android 10+) | v0.3.20+: SAF entry · v0.3.17–0.3.19: sweep only |
| v0.3.22 | Opens its own Finish-rollback wizard (extras ignored) | Its wizard (permission step + SAF) | Its wizard |
| ≤ v0.3.16 | **Cannot load data** (predates the restore system) — warned **before** the uninstall; the backup stays safe (helper + Downloads) until any ≥ v0.3.17 is installed | none | none |

Rolling **forward** never needs any of this — an update keeps all data in
place.

## 8. The acceptance test (must pass before every release)

1. Install the current release, record a test call, change a setting.
2. Settings → Roll back → pick an older **restore-capable** version.
3. Choose **Guided**: install the helper when offered, walk its four buttons.
   → The old version opens **with the recording and the setting intact**.
4. Roll forward to current again (an update keeps data), repeat with
   **Manual**: uninstall, install the old APK from Downloads, tap
   **Load my data** (or pick the file on Android 13+).
   → Same intact result, zero helper involvement.
5. Repeat 3 on a target ≤ v0.3.16: the warning must appear **before** the
   uninstall; after the rollback the backup .zip must still exist in
   Downloads.
6. Dismiss the restore screen ("Start fresh"), then use Settings → Roll back
   → **Restore a data backup**: the same archive must still load.

## 9. Release discipline (standing rule since v0.3.22)

Every release updates, in the same commit: the README's **download button**
and version badge, the rollback section of the README, `CHANGELOG.md`,
`docs/release-notes/<version>.md` (only the latest note stays), the artifacts
(`oneCR-v<x>.apk`, the helper APK, the source zip, `SHA256SUMS`), and this
plan if the rollback architecture changes again.
