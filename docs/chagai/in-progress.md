# In progress: updater installs by itself

Branch: `chagai/feat/updater-installs-by-itself`
Started: 2026-12-06

## What it should do

- "Update now" always downloads from chagai.website and installs directly, never via a store app;
  size, sha256 and signing certificate are checked first; HTTPS only.
- `UPDATE_PACKAGES_WITHOUT_USER_ACTION` declared, so a self-update can be silent where Android allows.
- Background check every 4 h (any network, battery not low): installs by itself; one notification
  per version when Android wants a confirmation or the install fails; not during a call.
- Settings: "Update automatically" (default on), "Installed by: …", update-owner hint.
- `UPDATETRACE` log lines. Detail: `UPDATER.md`.

## Changelog entry (paste into ./release.sh --notes)

The app now updates itself: Update now downloads the new version straight from chagai.website and installs it (checked first: size, checksum, same signing key) instead of sending you to F-Droid. With "Update automatically" on (Settings, default), it checks every few hours and installs by itself where Android allows; otherwise one notification "Update to … ready - tap to install". Never during a call. Settings also shows who installed the app and whether another app owns its updates.
