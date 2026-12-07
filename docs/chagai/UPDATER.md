# The self-updater (chagai.31, reworked in chagai.35)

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
| `UpdateScreen.kt` | **what is shown at each step, no Android** (`UpdateScreenTest`) — block, dialog and notification all draw this |
| `UpdateTexts.kt` | the words for it |
| `UpdateProgressDialog.kt` | the dialog "Update now" opens (bar, MB, %, reason, Install / Retry / Hide) |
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
4. The verified file goes into a `PackageInstaller` session — `USER_ACTION_NOT_REQUIRED` on a first
   try on a phone nothing is known about, **`USER_ACTION_REQUIRED` (Android's prompt) on a phone that
   refused a silent install before, and for every Install / Retry** (chagai.35).
5. Android answers: installed silently (the app closes and is replaced), or "the user has to
   confirm" → Android's install prompt opens, or failed → the reason on screen, or "aborted" — see
   "What he sees" below; none of them ends in silence any more.

It never opens F-Droid, Droid-ify or any other store. A manual tap runs at once in the app's own
process: no WorkManager, no network or battery condition, mobile data included.

### What he sees (chagai.35)

The same state ([`UpdateScreen`]) in three places: the **progress dialog** that the pop-up's
"Update now" opens, the **block at the bottom of Settings**, and the **notification**.

| State | Shown | Button |
|---|---|---|
| Available | "Update available → chagai.N" | **Update now** |
| Downloading | "Downloading chagai.N…", a bar, "34.5 of 114.3 MB · 30 %" (ongoing notification with the same bar) | – |
| Verifying | "Checking chagai.N…" – size, checksum, signing key | – |
| Installing | "Installing chagai.N…" (handed to Android) | – |
| Confirming | "Android is asking to install chagai.N" – "If you don't see it, tap Install" | **Install** |
| Ready | "chagai.N is ready to install" + why it waits (left the app / cancelled / Android refused / no answer in 60 s / prompt could not be opened) | **Install** |
| Failed | "The update to chagai.N did not work" + the reason, kept on screen | **Retry** |

- The state lives in `AppUpdates` (process-wide), so leaving Settings and coming back shows the same
  thing. After the app was killed, a complete download in the cache comes back as "Ready".
- **Hide** on the dialog only closes the dialog; the update goes on.
- He left the app meanwhile → the verified file is kept and "Update to chagai.N ready - tap to
  install" is posted (Android may only show its prompt over a visible app). A failure while he is
  away → "Update to chagai.N failed: reason - tap to retry".
- **"Last update attempt: 7 Dec, 14:41 — chagai.N: result"** under the block and in the dialog
  (started / handed to Android / Android asked you to confirm / waiting for Install / failed — why /
  installed). "installed" is written by the new version at its first start.
- No toast is used for any of this.

### The finding behind chagai.35 (Xiaomi, HyperOS 3, Android 16 — 7 Dec 2026)

```
13:40:56 check ok latest=…chagai.34
13:41:00 download-start … expected=119855167
13:41:11 download-done size=119855167 sha256=03288959…
13:41:12 verified size=ok sha256=ok certificate=same-as-installed
13:41:12 commit session=1517060774 interactive=true installer=website.chagai.matrixchat mayInstall=true sdk=36
13:41:13 result status=3 meaning=Cancelled message=INSTALL_FAILED_ABORTED: Permission denied onScreen=true then=Nothing
```

Everything worked up to Android. The session asked for an install *without user action* (allowed
by AOSP's rules: self-update, the app is its own installer of record) and **HyperOS refused it**
with "aborted: Permission denied" — no prompt, nothing on screen. chagai.31–.34 treated every
"aborted" as "he cancelled Android's prompt" and said nothing. The night before (00:31 UTC) the
same refusal happened, and a second tap 30 s later got Android's prompt and installed — most
likely AOSP's 30-second silent-update throttle, which turns a repeated silent request into a
normal prompt. (Reading; not confirmed in HyperOS source.)

chagai.35: such an answer (`silent` session, no prompt was requested for it, message "Permission
denied") is `UPDATETRACE step=silent-refused`; the phone is remembered (`silent_install_refused`
in the updater's prefs; Settings says "This phone does not let apps update without asking…") and,
when he is looking at the app, the install is committed again at once with
`USER_ACTION_REQUIRED` → Android's prompt.

### By itself (Settings → "Update automatically", default on)

`AppUpdateWorker` runs every **4 hours**, on any network, battery not low. It reads `latest.json`
and, when there is a newer version, does steps 1–4 by itself. It does **not** install when

- the switch is off;
- a call or ring is on (this app's ring / alarm / call screen or call service, or the phone's audio
  is in ringing / call mode) — it looks again every 15 minutes, up to four times;
- the app is on screen (installing closes the app; the pop-up offers the update there instead);
- Android already said "the user has to confirm" or "failed" for this version — from then on that
  version is the user's (notification, Settings line, pop-up), the background leaves it alone;
- five background attempts for this version did not get as far as an answer from Android
  (chagai.35: a run the system stopped mid-download is not counted — on the realme five such runs
  within 25 s once used up all five);
- chagai.35: the phone is known to refuse silent installs (his Xiaomi) — then the background run
  downloads and verifies, stops at "ready", hands the version to him and posts the notification.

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
| `tap` (.35) | he tapped: `from=<pop-up, settings-updatenow, settings-install, settings-retry, dialog-install, dialog-retry, notification>`, `state=`, `onScreen=` |
| `verifying`, `download-end` (.35) | between the last byte and the checks |
| `ready` (.35) | verified, waiting for him: `why=<app-not-on-screen, phone-refuses-silent-installs>` |
| `silent-refused` (.35) | the phone refused an install without its prompt; `then=<RetryWithPrompt, WaitForUser>` |
| `timeout` (.35) | Android did not answer a commit within 60 s; the block offers Install again |
| `installed`, `replaced` (.35) | first start of the new version (`MY_PACKAGE_REPLACED` starts it) |
| `restore` (.35) | at process start a waiting download was put back on screen |

`commit` and `result` also carry `silent=` and `session=` (.35); a `result … stale=true` is the
"aborted" of an older session that a new install replaced, and changes nothing.

**Log upload (.35):** besides every WARN line, an upload is requested at `commit`, at every result
that is not a success, at `ready`, and by the new version at its first start — so the lines above
are on the server within about half a minute of an attempt, not at the next quarter hour.

A silent update that worked shows `commit …` and then nothing more from the old version (the
process is replaced), followed by `cleanup installedCode=<new>` from the new one.

## latest.json

Unchanged. The fields the updater needs were already written by `tools/chagai/publish_page.py`:
`version`, `versionCode` (base code; the APK's own code is that ×10 + ABI digit) and, for the
`arm64-v8a` artifact, `url`, `sha256`, `size`. chagai.31 **requires** `sha256` and `size`; older
apps treated them as optional.

## Not verified

chagai.35 was not run on a phone or emulator either: the rules and the screen model are
unit-tested (`UpdateRulesTest` 50, `UpdateScreenTest` 11), the Android parts (dialog, block,
notifications, the second session with `USER_ACTION_REQUIRED`, `MY_PACKAGE_REPLACED`) are not.
What the logs of 7 Dec do show on real phones: a session that ends in "the user has to confirm"
opens Android's prompt and installs (Xiaomi 00:31 UTC, realme 09:22 UTC).

chagai.31: no phone, no emulator: none of this ran on a device. In particular unknown: whether HyperOS 3 /
realme UI honour the silent install or add their own prompt or security scan; whether F-Droid or
Droid-ify hold update ownership on his phones (Settings now says); whether the worker gets its
4-hour runs under the phones' battery managers. The decisions are unit-tested; the Android calls
are not.
