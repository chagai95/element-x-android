# Staying on top of upstream Element X

> **Before resolving any conflict, read `docs/chagai/FORK_CHANGES.md`** — the complete list of
> every intentional difference from upstream, with the files each one lives in. Keep all of them.

The fork follows `element-hq/element-x-android` release tags (`vYY.MM.N`, weekly). A weekly job
on the server (`~/matrix-os/bin/upstream-sync.py`, Monday 05:00) fetches the newest tag,
trial-merges it onto `chagai/main` in a throwaway worktree, and — when the merge is clean — keeps
a **local** branch `upstream-merge/<tag>` and runs the unit tests of our own modules. It never
pushes or releases. Conflict resolutions made once are remembered (`git rerere`, trained from our
past merge commits), so the same hunk resolves itself next time.

Applying a report: `git checkout chagai/main && git merge upstream-merge/<tag>` (or resolve the
listed conflicts by hand), walk the checklist below, then `./release.sh --notes "Based on Element X <tag>"`.

## Feature checklist (what must survive every upstream merge)

| # | Feature (see FEATURES.md) | Automated check | Manual check on the phone / emulator |
|---|---|---|---|
| 1 | chagai.website pre-filled as the account provider | `:features:login:impl:testDebugUnitTest` | fresh install → sign-in screen offers chagai.website |
| 2 | Installs beside Element X (`website.chagai.matrixchat`) | `aapt dump badging app-fdroid-*.apk \| grep package` | both apps installed side by side |
| 3 | Branding (name, icons, splash, About → fork source link) | build succeeds with the branded resources | launcher label "Matrix Chat"; About screen link |
| 4 | Call reminders — full-screen, loud alarm, Call now / Done / Snooze | `:features:callreminders:impl:testDebugUnitTest` | ring test page http://chagai.website:8777/ → alarm over lock screen (TEST-LOG-round3.md) |
| 5 | Notes in a Matrix "📝 Notes" room + version history | `:features:notes:impl:testDebugUnitTest` | create/edit/restore a note; it appears in the room from another client |
| 6 | Push sets itself up (pusher before verification, reachable gateway) | `:libraries:push:impl:testDebugUnitTest` | Settings → Notifications shows UnifiedPush distributor; a message wakes the phone (PUSH.md) |
| 8 | Matrix Chat notification icon ("[m]", not Element's) | `app/src/main/res/drawable/ic_notification.xml` exists and wins the merge | a notification shows the [m] |
| 9 | Callbot "Open call" action (Jitsi app) + per-chat "Ring like a call" + incoming-call screen (bridged calls of every app → Open <App>; follow-ups folded into the ring) | `:features:callreminders:impl:testDebugUnitTest` (IncomingRingDeciderTest, BridgedCallsTest, FollowUpRingTest), `:libraries:push:impl:testDebugUnitTest` (MessageLinksTest, InstagramLinksTest, OpenLinkActionFactoryTest, NotificationTextTest, SilentEventsTest, FallbackRoomTest) | Settings → Call reminders → Test the call screen |
| 10 | Muted chats stay out of the main chat list, Muted chip, search still finds them | `:features:home:impl:testDebugUnitTest` (`MutedChatsTest`) | mute a chat that just got a message → gone from the list, present under Muted and in search; unmute → back |
| 7 | No analytics / crash reporting, fdroid flavour only | `grep -r posthog\|sentry` keys empty in BuildTimeConfig | — |

## Where our code lives (keep it this way — it is why merges are small)
- **Own modules** (never conflict): `features/callreminders/{api,impl}`, `features/notes/{api,impl}`,
  `tools/chagai/`, `docs/chagai/`, `CHANGELOG-chagai.md`, `feature.sh`, `release.sh`, `env.sh`.
- **Config over code**: branding/server/keys in `plugins/src/main/kotlin/config/BuildTimeConfig.kt`
  and `Versions.kt`; resources in `app/src/main/res`.
- **Never rename internal packages** (BRANDING.md §7).

### Merged v26.12.3 (2026-12-22, from v26.09.4, 1,404 upstream commits) — what clashed and how
- Translations (`features/login/.../values-*/translations.xml`, 41 files): took upstream's file and only removed
  `screen_onboarding_welcome_title` again (our headline lives in `values/localazy.xml`). Upstream also dropped `..._welcome_subtitle`.
- Read-elsewhere cherry-pick (`LoggedInEventProcessor(.kt|Test)`, `LoggedInFlowNode`, `FakeNotificationCleaner`): upstream's
  newer version taken; our `clearFallback` fake lambda kept. `DefaultNotificationDrawerManager`: upstream tag parsing + our
  "summary left behind" fix (`justCancelled`).
- `MatrixSessionCache` (+tests): our four session observers + upstream's `AppMigrationRunner`.
- `ModerationAction` `when`s are exhaustive upstream now → our `OpenChat` branch + `KickUser, BanUser, UnbanUser` (no `else`).
- Calls: upstream's Answer now goes through `IncomingCallActivity` (`EXTRA_ANSWER_IMMEDIATELY`, native-call flag); our call-link
  Answer (`CallLinkAnswerActivity`) still replaces it for link/classic calls; `startCall` checks the link first, then upstream's
  native/WebView choice. Upstream moved call tests to `features.call.impl.*` packages.
- `RustMatrixClient` is `@AssistedInject` now; ghost-room sweep kept next to upstream's search backfill.
- Removed upstream deps we had kept by accident (`constraintlayout` in messages), `gradle.properties` isolated projects off.
- Kept our `matrixchat://open` intent-filter although upstream removed theirs (see FORK_CHANGES §1).

## Hot spots — upstream files we edit (watch these on every merge)
| File | Why we touch it | Lines |
|---|---|---|
| `app/build.gradle.kts` | applicationId, signing, version suffix | +21/-1 |
| `appnav/build.gradle.kts` | depend on our two feature modules | +2 — **conflicted with v26.10.0** |
| `appnav/.../loggedin/LoggedInPresenter.kt` | start the reminder/notes session observers | +18/-17 |
| `appnav/.../session/MatrixSessionCache.kt` (+ tests) | hook our observers into session lifecycle | small |
| `plugins/.../config/BuildTimeConfig.kt`, `plugins/.../Versions.kt` | branding, server, version | +17/-12, +13/-2 |
| `features/login/.../AccountProviderDataSource.kt`, `onboarding/*` | default provider | +3/-3 |
| `features/home/impl/.../datasource/RoomListDataSource.kt`, `.../filters/RoomListFilter.kt`, `.../filters/RoomListFiltersEmptyStateResources.kt`, `.../roomlist/RoomListPresenter.kt` | muted chats left out of the main list + the Muted chip (logic in own `chagai/MutedChats.kt`). If upstream ships its own low-priority chip (strings `screen_roomlist_filter_low_priority*` are already there, the SDK has `LowPriority`/`NonLowPriority` filters), keep both: ours is about the mute setting, not the tag | ~+75, +7, +4, +2 |
| `libraries/push/impl/.../DefaultPushService.kt`, `pushproviders/unifiedpush/.../UnifiedPushConfig.kt` | push self-setup, gateway | +11/-2, +20 |
| `features/preferences/.../ElementLegal.kt`, `NotificationSettingsState.kt` | About link, push status | small |
| `features/login/impl/src/main/res/values-*/translations.xml` | branded strings — **conflicted (values-ro) with v26.10.0**; prefer `values/strings_chagai.xml` overrides over editing upstream translation files | — |
| `app/src/main/AndroidManifest.xml` | intent/scheme — upstream deleted its deep-link filter in v26.12, ours stays | +9 |
| `gradle.properties` | isolated projects off (capped Gradle home has no configuration cache) | 1 |
| `libraries/push/impl/.../model/NotifiableMessageEvent.kt`, `DefaultNotifiableEventResolver.kt`, `factories/NotificationCreator.kt` | callbot link (`linkUrl`) + Instagram link (`instagramUrl`, chagai.25) + Open link action; chagai.26: tidy body, silent poll answers (resolver), fallback notification opens its chat (creator) | +2, +5, +21 |
| `libraries/push/impl/.../notifications/NotificationBroadcastReceiver{,Handler}.kt` | Open link / Dismiss mark read: handler returns the started `Job?`, receiver `goAsync`s on it (chagai.23) | ~+12, ~+8 |
| `libraries/push/impl/.../push/DefaultPushHandler.kt` (+ `DefaultPushHandlerTest` factory) | badge push clears read notifications (logic in own `chagai/ReadElsewhere.kt`) | ~+15 |
| `appnav/.../session/MatrixSessionCache.kt` (+ `MatrixSessionCacheTest`, `RootFlowNodeTest` constructors) | starts the fork's PushSessionObserver (pusher keep-alive, read-elsewhere catch-up), next to the call-reminder/notes observers | +7 |
| `libraries/pushproviders/unifiedpush/.../VectorUnifiedPushMessagingReceiver.kt` | endpoint on his own ntfy → its own gateway (`chagai/OwnPushServer`) | +2 |
| cherry-pick `b76548f9a2` (from v26.10.0) | read-elsewhere dismissal | identical to upstream — git will see it as already applied |
| `libraries/push/impl/.../notifications/DefaultNotificationDrawerManager.kt` (+ its test) | no empty summary left after clearing (async cancel), `clearAllMessagesEvents` cancels tagged room notifications | ~+35 / -16; if upstream rewrites `clearSummaryNotificationIfNeeded`, re-check the quick reply → Mark as read case |
| `libraries/push/impl/.../factories/NotificationCreator.kt` | open/reply-to event never the quick reply's made-up id (`QuickReplyEvents`) | 2 lines + 1 import |
| `appconfig/build.gradle.kts` | bug-report URL = `chagai.bugReportUrl` property, never Element's | 1 value |
| `features/roomdetails/impl/.../notificationsettings/RoomNotificationSettings{Node,View}.kt` | per-chat "Ring like a call" slot | +15, +7 |
| `features/roommembermoderation/{api,impl}` (`ModerationAction.OpenChat`, state field, presenter + view hooks), `features/messages/impl/.../{MessagesNode,threads/ThreadedMessagesNode}.kt`, `features/roomdetails/impl/.../{members/RoomMemberListNode,RoomDetailsFlowNode}.kt`, `features/userprofile/impl/.../UserProfilePresenter.kt` | "Open chat" in the member sheet + profile Message opens the existing bridged chat (`OPEN-CHAT.md`) | small hooks, each marked `Fork (Matrix Chat)`; a new `ModerationAction` subtype means every upstream `when (action)` needs the branch |

Rule of thumb for new work: a new module or a new file first; an upstream file only for a
one-line hook, and record it in this table.
