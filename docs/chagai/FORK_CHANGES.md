# Fork changes — every intentional difference from upstream Element X

**The one list to read before merging upstream.** Each entry: *what* it does, *why*, and *where*
it lives, so a merge knows what to keep. Grouped by topic; "upstream file" means a file that
exists in element-hq/element-x-android and that we edit (those are the conflict risks —
everything else is our own file and cannot conflict).

Companion docs: `UPSTREAM-SYNC.md` (merge procedure + test checklist), `BRANDING.md` (brand
file-by-file), `FEATURES.md` (what the user sees), `PUSH.md`, `CALL-REMINDERS.md`, `NOTES.md`.

Rule for new work: **a new file or module first; an upstream file only for a one-line hook** —
and add the hook to this list.

---

## 1. Identity: app id, name, version

| What / why | Where |
|---|---|
| App id `website.chagai.matrixchat`, name "Matrix Chat" — installs beside the real Element X with its own data. | upstream: `plugins/src/main/kotlin/config/BuildTimeConfig.kt` (`APPLICATION_ID`, `APPLICATION_NAME`, `METADATA_HOST_REVERSED`, OAuth/legal URLs, `PUSHER_APP_ID_*`), `appconfig/.../ApplicationConfig.kt` |
| Version `YY.MM.N-chagai.K` (`versionChagai`), signing from `-Pchagai.*` properties. | upstream: `plugins/src/main/kotlin/Versions.kt`, `app/build.gradle.kts` |
| Deep-link scheme `matrixchat://` (was `elementx://`). | upstream: `libraries/deeplink/impl/.../Constants.kt` (+ its 2 tests), `app/src/main/AndroidManifest.xml`, `tools/adb/deeplink.sh` |
| Fork-only constants (callbot user id, link-action senders, website host) in one place. | own: `appconfig/.../ChagaiConfig.kt` |

## 2. Branding: icons, splash, logos

| What / why | Where |
|---|---|
| Launcher, round, **monochrome (themed, Android 13+)** and store icons = the "[m]" mark (white m, green brackets, near-black ground). | upstream files replaced: `appicon/element/src/main/res/mipmap-*/*.webp`, `appicon/element/src/main/ic_launcher-playstore.png`, `appicon/element/src/{release,debug,nightly}/res/drawable/ic_launcher_background.xml` |
| **Notification small icon** = the same "[m]" as a white vector silhouette (was the Element logo). Overrides `libraries/designsystem`'s `ic_notification` by having the same name in the app module, so no upstream file is edited; covers messages, the push-fetch service, calls. | own: `app/src/main/res/drawable/ic_notification.xml` (generated) |
| Splash icon (Android 12+) = the mark in green. | own: `app/src/main/res/drawable-*dpi/ic_splash_logo.webp`; upstream: `app/src/main/res/values{,-night}/themes.xml` (1 line each) |
| Sign-in screen logo + headline "Your Matrix, your server". | upstream files replaced: `libraries/designsystem/src/main/res/drawable{,-night}-xxhdpi/element_logo.png`; upstream: `features/login/impl/.../onboarding/OnBoardingView.kt`, `features/login/impl/src/main/res/values*/` (headline key) |
| Store text/images. | upstream: `fastlane/metadata/android/en-US/*` |
| About → "Source code (this fork, AGPL-3.0)" — required by the AGPL. | upstream: `features/preferences/impl/.../about/ElementLegal.kt`; own: `libraries/ui-strings/src/main/res/values/chagai_fork.xml` |
| **All icons/bitmaps are generated** — never hand-edit them. | own: `tools/chagai/make_icons.py` |

Deliberately *not* rebranded: internal `io.element.android.*` packages, module names, datastore
names (would orphan app data and make every merge conflict). `element_pro_logo`/`element_foss_logo`
on "sign in with Element Classic" are left — that screen is literally about the Element app.

## 3. Default server

| What / why | Where |
|---|---|
| chagai.website pre-filled and offered as the first sign-in button; matrix.org still available. | upstream: `libraries/matrix/api/.../accountprovider/AccountProvider.kt`, `features/login/impl/.../AccountProviderDataSource.kt`, `.../ConfirmAccountProviderPresenter.kt`, `.../onboarding/OnBoarding{Presenter,State,StatePreviewParam,View}.kt` |

## 4. Ghost-room sweeper

| What / why | Where |
|---|---|
| Chats deleted on the server while the app was closed stayed "joined" and unread for ever. 20 s after start the app compares with `/joined_rooms` and lets the SDK mark missing ones left. | own: `libraries/matrix/impl/.../room/GhostRoomSweeper.kt`; upstream: `libraries/matrix/impl/.../RustMatrixClient.kt` (one hook in `init`) |

## 5. Call reminders (alarm-style) and ring-from-server

| What / why | Where |
|---|---|
| A reminder to phone someone rings like a clock alarm: full screen over the lock screen, loud on the alarm stream, Call now / Done / Snooze, acks posted back to the chat. Armed in advance with `AlarmManager.setAlarmClock`. | own module: `features/callreminders/{api,impl}`; design: `CALL-REMINDERS.md` |
| **Ring from the server**: a "📞 RING:" message from `@me` or the callbot rings now (ttl-guarded). Push hands it over by broadcast. Since chagai.13 it starts through an exact alarm (a push is not an exemption from Android 12's background foreground-service rule; an alarm is). | own: `.../callreminders/impl/remote/RemoteRing.kt`, `receivers/RemoteRingReceiver.kt`; upstream: `libraries/push/impl/.../push/OnNotifiableEventReceived.kt` (hook) |
| Session observers started with the logged-in session. | upstream: `appnav/build.gradle.kts`, `appnav/.../loggedin/LoggedInPresenter.kt`, `appnav/.../session/MatrixSessionCache.kt` (+ tests, `appnav/src/test/.../Fake*SessionObserver.kt`) |
| Launcher shortcuts (reminders, notes). | upstream: `app/src/main/res/xml/shortcuts.xml` |
| Five original alarm tones. | own: `tools/chagai/make_tones.py`, `features/callreminders/impl/src/main/res/raw/*.ogg` |

## 6. Website callbot + "ring like a call" (chagai.13)

| What / why | Where |
|---|---|
| **Open link** action on notifications from the website's callbot (`ChagaiConfig.LINK_ACTION_SENDERS`), opening the real call link. The plain-text notification body drops every `href`, so the link is read from the formatted body and carried on the event (`NotifiableMessageEvent.linkUrl`). Android's own smart "Open link" chip (which guessed the wrong link) is switched off on those. | own: `libraries/push/impl/.../notifications/chagai/MessageLinks.kt`, `.../factories/action/OpenLinkActionFactory.kt`, `libraries/push/impl/src/main/res/values/strings_chagai.xml`; upstream: `.../model/NotifiableMessageEvent.kt` (+1 field with default), `.../DefaultNotifiableEventResolver.kt` (1 line), `.../factories/NotificationCreator.kt` (1 block) |
| **Per-chat "Notify / Ring like a call"** (wording "Website visitors" in the callbot chat). Device-local setting. | own: `features/callreminders/api/.../ringmode/{RoomRingModes,RoomRingModeSection}.kt`; upstream: `features/roomdetails/impl/.../notificationsettings/RoomNotificationSettings{Node,View}.kt` (inject room + `extraContent` slot + scrollable column), `features/roomdetails/impl/build.gradle.kts` (1 dep) |
| **Incoming-call screen** (Compose, dark, swipe-to-open + Open/Dismiss buttons, over the lock screen, rings through the call-reminder ring service, stops after 40 s leaving a "Missed" notification). Used for website visitors, ringing chats, and bridged calls ("Incoming call. Use the WhatsApp app to answer" → **Open WhatsApp**; Signal/Telegram/Messenger/Instagram recognised). | own: `features/callreminders/impl/.../incoming/*`, `.../ui/IncomingRing{Activity,Screen}.kt`, `.../ring/AlarmRingService.kt` (incoming mode), manifest `<queries>` for the bridge apps; upstream: `libraries/push/impl/.../push/OnNotifiableEventReceived.kt` (offers each message by broadcast — literal extras mirror `IncomingRingReceiver`) |
| **"Can a call wake this phone?" checklist** (chagai.16): Call reminders shows, on top whenever something is missing (and always in Settings), the full-screen call screen access (Android 14+, `canUseFullScreenIntent`), notifications, battery "no restrictions", exact alarms, and on Xiaomi a button to its lock-screen/pop-up/Autostart page — each opens the exact settings page. Without the first, Android turns the call screen into a banner and the screen stays off. | own: `features/callreminders/impl/.../ui/RingReadiness.kt`, strings in `strings_incoming_ring.xml`; `CallRemindersScreen.kt` (3 lines, fork file) |
| **WhatsApp calls open WhatsApp Business** (chagai.17). "Open WhatsApp" tried `com.whatsapp` before `com.whatsapp.w4b`, so with both installed the regular app always won. Now Call reminders → Settings → "Open WhatsApp calls in": WhatsApp Business (default) / WhatsApp; the other one stays the fallback when the chosen one isn't installed. wa.me / api.whatsapp.com / chat.whatsapp.com / whatsapp:// links on the call screen get `setPackage` to the same app. (His account has one WhatsApp login on the bridge; the Staying-in-Bern number is a separate Matrix user, so no per-number mapping is needed.) | own: `features/callreminders/impl/.../incoming/IncomingRing.kt` (`Bridge.packagesInOrder`, `isWhatsAppLink`), `IncomingRinger.primaryIntent`, `ui/CallRemindersScreen.kt` + `CallRemindersActivity.kt`, `features/callreminders/api/.../RoomRingModes.whatsAppBusiness`, strings (+ `WhatsAppAppChoiceTest`) |

## 7. Notes in Matrix

| What / why | Where |
|---|---|
| Notes as messages in a private encrypted "📝 Notes" room; checklists, colours, search, history, widget. | own module: `features/notes/{api,impl}`; design: `NOTES.md` |

## 8. Push

| What / why | Where |
|---|---|
| Pusher registers even before the session is verified (upstream silently never registered). | upstream: `libraries/push/impl/.../DefaultPushService.kt` (+ test) |
| UnifiedPush gateway pinned to the public one Synapse can reach. | upstream: `libraries/pushproviders/unifiedpush/.../UnifiedPushConfig.kt`, `.../UnifiedPushGatewayUrlResolver.kt` (+ test) |
| **Own ntfy server → its own gateway** (chagai.17). When the distributor's endpoint is on `https://matrix.chagai.website/` (his ntfy, see PUSH.md), the pusher uses `https://matrix.chagai.website/_matrix/push/v1/notify` directly instead of the public matrix.gateway.unifiedpush.org; any other endpoint (ntfy.sh) keeps the forced public gateway, so our gateway never sees a foreign pushkey (it would answer "rejected" and Synapse would delete the pusher). | own: `libraries/pushproviders/unifiedpush/.../chagai/OwnPushServer.kt` (+ test); upstream: `VectorUnifiedPushMessagingReceiver.onNewEndpoint` (1 line + import) |
| Push method always shown in Settings → Notifications. | upstream: `features/preferences/impl/.../notifications/NotificationSettingsState.kt` |
| **Notifications clear when the chat is read elsewhere** (Cinny, Element, the WhatsApp phone). Two parts: (a) upstream's own fix *cherry-picked* from v26.10.0 (`b76548f9a2`, "Dismiss notifications for rooms fully read in other devices": on each sync the app dismisses notifications of rooms with 0 unread) — **drops out by itself on the next upstream merge**; (b) fork: Synapse's count-only "badge" push (sent when a read receipt moves; no event id) was thrown away as invalid. Now 0 unread → all that account's message notifications are cleared; >0 → upstream's read-rooms check runs. Works with the app closed. | cherry-pick: `appnav/.../LoggedInEventProcessor.kt`, `LoggedInFlowNode.kt`, `libraries/push/api/.../NotificationCleaner.kt`, `DefaultNotificationDrawerManager.kt` (+tests, fake); own: `libraries/push/impl/.../notifications/chagai/CountOnlyPush.kt`; upstream: `libraries/push/impl/.../push/DefaultPushHandler.kt` (+1 constructor param, 1 call in `handleInvalid`) + its test factory |
| **Pusher keep-alive + read-elsewhere catch-up** (chagai.16). Seen 2026-11-21: Synapse *deleted* the phone's pusher (table `deleted_pushers`) after the UnifiedPush gateway rejected the pushkey (ntfy.sh refusing a message), so from ~18:16 to 18:57 the phone got no pushes at all (no messages, no read-elsewhere signal, no WhatsApp call) until the app was opened and re-registered. Now: (a) a periodic job (WorkManager, 15 min, online) re-registers the pusher like the app does on start; (b) every room-list update during any sync dismisses notifications of chats now read (younger than 15 s left alone); (c) the badge-push path clears what is already known read at once, waits up to 30 s (cold start), and handles thread notifications too. | own: `libraries/push/api/.../chagai/PushSessionObserver.kt`, `libraries/push/impl/.../notifications/chagai/{DefaultPushSessionObserver,PusherKeepAliveWorker,ReadElsewhere}.kt` (+ test); upstream: `appnav/.../session/MatrixSessionCache.kt` (+1 factory param, 4 lines; + 2 test constructors) |
| **…also when the app is closed and other chats are still unread** (chagai.15). The badge push's count is over *all* his rooms (794 with unread on 2026-11-21, the bridged groups), so it is practically never 0, and the "rooms now read" check read the app's own room info, which is stale while the app is in the background: read in Cinny at 16:14, the notification still there at 16:18. Now the rooms that still show a notification are synced first (upstream's sync-on-push mechanism: `updateIsSyncingNotificationEvent` + `subscribeToVisibleRooms`, up to 10 s, stops as soon as one reads as read), then the read ones are dismissed. | own: `libraries/push/impl/.../notifications/chagai/ReadElsewhere.kt` (+ test); upstream: `.../push/DefaultPushHandler.kt` (fork param now `ReadElsewhere`, + its test factory) |
| **No empty "Matrix Chat · now" notification left behind** (chagai.14). Android removes a cancelled notification asynchronously, so upstream's "is only the group summary left?" check (`count == 1`) still saw the room it had just cancelled and kept the summary, an empty header with nothing under it (seen after quick reply → Mark as read). Each clear path now passes what it just cancelled and those are not counted. Also `clearAllMessagesEvents` (used by the count-only push at 0 unread and by dismissing the summary) only cancelled an untagged id, which matches no room notification (they are tagged by room/thread); it now cancels each one. | upstream: `libraries/push/impl/.../notifications/DefaultNotificationDrawerManager.kt` (`clearSummaryNotificationIfNeeded` + its callers, `clearAllMessagesEvents`) (+3 tests in `DefaultNotificationDrawerManagerTest`) |
| **Tapping a notification after a quick reply no longer shows "Error — Sorry, an error occurred"** (chagai.14). The quick reply re-posts the notification with a local "Me: …" event whose id is made up on the phone (`$<uuid>`); upstream built the tap intent from it, so the room opened focused on an event the server answers 404 for (seen in Traefik's log: `GET …/event/$e47debcc-…` → 404). The same made-up id was the reply target of a second quick reply (breaks in threads). Only real events are used now; none → the room opens at the bottom. | own: `libraries/push/impl/.../notifications/chagai/QuickReplyEvents.kt` (+ test); upstream: `.../factories/NotificationCreator.kt` (2 lines) |
| **Messages don't vibrate** (chagai.18). Message notifications (DMs, groups, mentions) keep their sound and pop-up but no longer vibrate; calls, the "ring like a call" screen and call reminders still ring and vibrate (own channels, untouched). Android channels can't be changed once created, so the noisy message channel moved to a **new id** `CHAGAI_NOISY_NOTIFICATION_CHANNEL_ID_NOVIBRATE` (versioned `_v<n>` like upstream's); upstream's `DEFAULT_NOISY_NOTIFICATION_CHANNEL_ID_V2[_v<n>]` is deleted on first start, carrying the user's importance (pop on screen) and tone over. Changing the tone in the app keeps a raised importance. The builder sets no vibrate/defaults (checked). Vibration can be switched back on in Android's channel settings and then sticks. | own: `libraries/push/impl/.../notifications/channels/chagai/NoVibrateMessages.kt` (+ `NoVibrateMessagesTest`); upstream: `.../channels/NotificationChannels.kt` (base id constant, migration call in `createNotificationChannels`, `buildNoisyChannel` `setVibrationEnabled(false)` + importance/carried params, `recreateNoisyChannel` keeps importance) |
| **PUSHTRACE — every push/notification step logged** (chagai.18), for the live logs below. One greppable line per step: `PUSHTRACE kind=received|badge|result|dropped|shown|cancelled key=value…` with event/room ids, every drop reason (notifications off for the device, no permission, chat open on screen, resolve failure, filtered out), the channel and whether Android can show it, and which code path cancelled a notification. Drops/failures log at WARN and ask for an early upload. | own: `libraries/push/impl/.../notifications/chagai/PushTrace.kt` (+ `PushTraceTest`), `libraries/core/.../log/chagai/LiveLogHooks.kt`; upstream (1-line hooks): `push/DefaultPushHandler.kt` (received, badge, disabled), `history/DefaultPushHistoryService.onPushResult` (every outcome), `notifications/NotificationResultProcessor.kt` (disabled), `notifications/DefaultNotificationDrawerManager.onNotifiableEventsReceived` (chat open), `notifications/NotificationDisplayer.kt` (shown / no permission / cancelled) |
| gplay flavour = Firebase through his own Sygnal (`https://mx.chagai.website/sygnal/...`); Firebase project overlay generated from his google-services.json (app resources override the library's Element project). | upstream: `libraries/pushproviders/firebase/.../FirebaseConfig.kt` (`PUSHER_HTTP_URL`); own: `tools/chagai/firebase_overlay.py` → `app/src/gplay/res/values/firebase_chagai.xml`; detail `PUSH.md` |

## 9. Build, release, performance

| What / why | Where |
|---|---|
| One-command release: bump, build (capped Gradle, nice, memory watchdog), verify, publish to chagai.website/matrix-chat/, tag, mirror, optional GitHub push, WhatsApp link. `--flavor gplay|fdroid` (fdroid until the Firebase overlay exists), `--no-push`. | own: `release.sh`, `feature.sh`, `env.sh`, `tools/chagai/{publish_page.py,build-watchdog.sh}` |
| App baseline profile (AOT for our startup path). | upstream: `app/src/main/baseline-prof.txt` (additions) |
| No analytics/crash reporting (keys empty). | upstream: `plugins/.../BuildTimeConfig.kt` |
| **"Report a problem" goes to his own server, never to Element** (chagai.14). Upstream non-enterprise builds post logs to `rageshakes.element.io`. Now the URL is the Gradle property `chagai.bugReportUrl` (kept out of git, in the Gradle home's `gradle.properties`: `https://mx.chagai.website/rageshake/<secret>/api/submit`); unset = the menu entry is hidden. Receiver: `matrix-os/bin/rageshake-receiver.py` (systemd `matrix-rageshake-receiver`, Traefik file `rageshake.yml`), reports land in `matrix-os/data/rageshakes/<date>/`. | upstream: `appconfig/build.gradle.kts` (1 value) |
| **Live logs — the app ships its logs to his server by itself** (chagai.18). Every 15 min while online (WorkManager periodic, network constraint), 30 s after a dropped/failed push or a notification into a blocked channel, at most every 10 min after any ERROR line, and at once after a crash (the crash hook queues the upload before the process dies). Only what is new in each log file since the last run (cut at a full line, ≤ 4 MB per file and run, first run ≤ 24 h backlog), gzip, `POST …/rageshake/<secret>/api/applogs` (same secret as "Report a problem", URL derived from `chagai.bugReportUrl`); plus a status line (notifications enabled, every channel's importance/vibration, battery optimisation, standby bucket, data saver, full-screen-intent) and, on non-periodic runs, the crash text and the app's logcat. Switch "Send app logs to my server" (default on) in Settings → Notifications (troubleshoot section) and in Developer options. R8 keeps names in push/pushproviders/callreminders/live-logs packages (+ line numbers) so shipped stacks and PUSHTRACE "cancelled by" are readable. Server side: receiver endpoint, viewer `:8772/applogs`, `applogs-scan.py` (see PUSH.md "Live logs"). | own: `features/rageshake/impl/.../chagai/{LiveLogs,LiveLogsWorker,LiveLogChunks}.kt` (+ `LiveLogChunksTest`), `features/rageshake/api/.../chagai/{LiveLogsSettings,LiveLogsPreference}.kt`, `features/rageshake/api/src/main/res/values/strings_chagai_livelogs.xml`, `app/proguard/common/chagai-proguard-rules.keep`; upstream (1-line hooks): `app/.../ElementXApplication.kt` (`LiveLogs.onProcessStart`), `features/rageshake/impl/build.gradle.kts` (+workmanager api), `features/preferences/impl/.../notifications/NotificationSettingsView.kt`, `.../developer/NoopExtraDeveloperOptionsRenderer.kt` |
| Fork docs + changelog. | own: `docs/chagai/*`, `CHANGELOG-chagai.md`, `.gitignore` (+4) |
