# The self-updater (chagai.31)

Matrix Chat updates itself from **https://chagai.website/matrix-chat/** — no store app involved.
chagai.19 brought the "a newer version exists" pop-up; chagai.31 made it a real updater.

All of it is fork code in `features/preferences/impl/.../chagai/`:

| File | What |
|---|---|
| `AppUpdates.kt` | check, download, verify, install session, the answer from Android, notification, clean-up |
| `UpdateRules.kt` | **every decision, no Android** (unit-tested in `UpdateRulesTest`, with `AppReleaseTest`) |
| `AppUpdateWorker.kt` | the periodic background check (WorkManager) |
| `UpdateInstallActivity.kt` | where the "tap to install" notification leads |
| `UpdateLine.kt` | the block at the bottom of Settings |
| `UpdateTrace.kt` | the `UPDATETRACE` log lines |
| `src/main/AndroidManifest.xml` (module, fork-owned) | permissions, receiver, activity |

Upstream files touched: `features/preferences/impl/build.gradle.kts` (+1 dependency,
`libraries.workmanager.api`). The two one-line hooks from chagai.19 (`ElementXApplication`,
`PreferencesRootView`) are unchanged.

## What happens

### "Update now" (pop-up, Settings line, or the notification)

1. `latest.json` must name an `https://chagai.website/matrix-chat/…` address, a 64-hex `sha256` and a
   `size`; anything else is refused before a byte is downloaded.
2. The APK is downloaded into the app's cache (`cache/chagai-update/`), HTTPS only (an
   `HttpsURLConnection` or nothing; redirects are not followed). A broken download continues where
   it stopped the next time; a complete, matching file from an earlier run is reused.
3. **Checked before Android sees it**: exact size, sha256, then Android reads the file — same
   package id, **same signing certificate as the installed app**, the announced build, newer than
   the installed one. Any miss: the file is deleted, nothing is installed, a clear message
   ("…is not signed with the same key as this app. Nothing was installed.").
4. The verified file goes into a `PackageInstaller` session with `USER_ACTION_NOT_REQUIRED`.
5. Android answers: installed silently (the app closes and is replaced), or "the user has to
   confirm" → Android's install prompt opens, or failed → the reason on screen.

It never opens F-Droid, Droid-ify or any other store.

### By itself (Settings → "Update automatically", default on)

`AppUpdateWorker` runs every **4 hours**, on any network, battery not low. It reads `latest.json`
and, when there is a newer version, does steps 1–4 by itself. It does **not** install when

- the switch is off;
- a call or ring is on (this app's ring / alarm / call screen or call service, or the phone's audio
  is in ringing / call mode) — it looks again every 15 minutes, up to four times;
- the app is on screen (installing closes the app; the pop-up offers the update there instead);
- Android already said "the user has to confirm" or "failed" for this version — from then on that
  version is the user's (notification, Settings line, pop-up), the background leaves it alone;
- five background attempts for this version did not get as far as an answer from Android.

When Android requires a confirmation or the install fails, there is **one notification per
version**: "Update to chagai.N ready - tap to install". Tapping it opens a small "Preparing the
update…" dialog and then Android's install prompt. It is never posted twice for the same version.

### When can Android install without asking?

All of these, per Android's rules for `USER_ACTION_NOT_REQUIRED`:

- the manifest declares `UPDATE_PACKAGES_WITHOUT_USER_ACTION` (since chagai.31);
- the app targets a recent SDK (37: yes);
- the app updates **itself** (yes) — or the installer is the installer of record;
- on Android 14+: **no other app owns the updates**. A store that did the first install can hold
  "update ownership" (F-Droid 2.0 may). Then Android always asks once; confirming an update that
  comes from Matrix Chat itself hands the ownership over, and later ones can be silent;
- "Install unknown apps" is allowed for Matrix Chat (asked once by Android).

Vendor skins (HyperOS, realme UI) can add their own confirmation on top. **This was never tested
on a phone** — see "Not verified" below.

### Settings (bottom of the Settings screen)

- **Update automatically** — switch, default on.
- **Installed by: …** — "Matrix Chat itself", "F-Droid", "Droid-ify", "a downloaded file", another
  app's name, or "unknown".
- On Android 14+, when another app owns the updates: "*F-Droid* owns this app's updates, so
  Android asks before Matrix Chat may update itself. Confirm one update from here and later ones
  should install by themselves."
- "Matrix Chat may not install updates yet · tap to allow" while "Install unknown apps" is off.
- The status line as before: Up to date · tap to check / Update available → chagai.N /
  Downloading… / Installing… / Update failed: … · tap to retry.

## Reading a failed update from the log

Every step writes one line, `UPDATETRACE step=<step> key=value …` (INFO; WARN when something
stopped an update, which also asks for an early live-log upload):

| step | says |
|---|---|
| `scheduled` | the background check was armed (`auto=true everyHours=4`) or cancelled |
| `check` | `latest=… latestCode=… installedCode=…` |
| `auto` | the background decision: `then=install attempt=N` or `then=skip why=<switched-off, nothing-newer, waiting-for-user, call-or-ring-active, app-on-screen, gave-up-after-N-attempts>` |
| `download-start` | `url= expected= resumeFrom=` or `cached=true` |
| `download-done` | `size= sha256=` |
| `verified` | size, sha256 and certificate all matched |
| `rejected` | `reason=<NotHttps, NoChecksum, WrongSize, WrongChecksum, NotAnApk, WrongPackage, WrongSignature, WrongVersion, NotNewer> detail=…` |
| `commit` | `session= interactive= installer= updateOwner= mayInstall= sdk=` |
| `result` | Android's answer: `status=` (0 success, -1 needs the user, 1–7 failures), `message=`, `then=<Nothing, ShowSystemPrompt, Notify, ShowError>` |
| `notify` / `prompt` | the notification was posted / Android's prompt was opened |
| `failed` | a download or I/O error, `why=` |
| `cleanup` | after an update: cached APK, notification and counters removed |

A silent update that worked shows `commit …` and then nothing more from the old version (the
process is replaced), followed by `cleanup installedCode=<new>` from the new one.

## latest.json

Unchanged. The fields the updater needs were already written by `tools/chagai/publish_page.py`:
`version`, `versionCode` (base code; the APK's own code is that ×10 + ABI digit) and, for the
`arm64-v8a` artifact, `url`, `sha256`, `size`. chagai.31 **requires** `sha256` and `size`; older
apps treated them as optional.

## Not verified

No phone, no emulator: none of this ran on a device. In particular unknown: whether HyperOS 3 /
realme UI honour the silent install or add their own prompt or security scan; whether F-Droid or
Droid-ify hold update ownership on his phones (Settings now says); whether the worker gets its
4-hour runs under the phones' battery managers. The decisions are unit-tested; the Android calls
are not.
