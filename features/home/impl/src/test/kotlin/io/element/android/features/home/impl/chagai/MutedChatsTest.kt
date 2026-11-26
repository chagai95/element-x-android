/*
 * Copyright (c) 2026 Chagai Friedlander
 *
 * SPDX-License-Identifier: AGPL-3.0-only
 */

package io.element.android.features.home.impl.chagai

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import io.element.android.features.home.impl.FakeDateTimeObserver
import io.element.android.features.home.impl.datasource.RoomListDataSource
import io.element.android.features.home.impl.datasource.aRoomListRoomSummaryFactory
import io.element.android.features.home.impl.filters.RoomListFilter
import io.element.android.features.home.impl.filters.RoomListFiltersEmptyStateResources
import io.element.android.features.home.impl.filters.into
import io.element.android.features.home.impl.filters.selection.DefaultFilterSelectionStrategy
import io.element.android.features.home.impl.search.RoomListSearchDataSource
import io.element.android.libraries.matrix.api.core.RoomId
import io.element.android.libraries.matrix.api.notificationsettings.NotificationSettingsService
import io.element.android.libraries.matrix.api.room.CurrentUserMembership
import io.element.android.libraries.matrix.api.room.RoomNotificationMode
import io.element.android.libraries.matrix.api.room.RoomNotificationSettings
import io.element.android.libraries.matrix.api.roomlist.RoomList
import io.element.android.libraries.matrix.api.roomlist.RoomSummary
import io.element.android.libraries.matrix.test.notificationsettings.FakeNotificationSettingsService
import io.element.android.libraries.matrix.test.room.aRoomSummary
import io.element.android.libraries.matrix.test.roomlist.FakeDynamicRoomList
import io.element.android.libraries.matrix.test.roomlist.FakeRoomListService
import io.element.android.services.analytics.test.FakeAnalyticsService
import io.element.android.tests.testutils.testCoroutineDispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import io.element.android.libraries.matrix.api.roomlist.RoomListFilter as MatrixRoomListFilter

private val NORMAL = RoomId("!normal:server")
private val NORMAL_2 = RoomId("!normal2:server")
private val MUTED = RoomId("!muted:server")
private val MUTED_2 = RoomId("!muted2:server")

private fun normal(id: RoomId = NORMAL) = aRoomSummary(roomId = id)
private fun muted(
    id: RoomId = MUTED,
    isFavorite: Boolean = false,
    unread: Long = 0,
    mentions: Long = 0,
    membership: CurrentUserMembership = CurrentUserMembership.JOINED,
) = aRoomSummary(
    roomId = id,
    userDefinedNotificationMode = RoomNotificationMode.MUTE,
    isFavorite = isFavorite,
    numUnreadMessages = unread,
    numUnreadNotifications = unread,
    numUnreadMentions = mentions,
    currentUserMembership = membership,
)

private fun List<RoomSummary>.ids() = map { it.roomId }

@OptIn(ExperimentalCoroutinesApi::class)
class MutedChatsTest {
    // ---- which chips do what ---------------------------------------------------------------

    @Test
    fun `no chip, Unread, People and Rooms leave muted chats out`() {
        assertThat(MutedChats.modeFor(emptyList())).isEqualTo(MutedChatsMode.HideMuted)
        assertThat(MutedChats.modeFor(listOf(RoomListFilter.Unread))).isEqualTo(MutedChatsMode.HideMuted)
        assertThat(MutedChats.modeFor(listOf(RoomListFilter.People))).isEqualTo(MutedChatsMode.HideMuted)
        assertThat(MutedChats.modeFor(listOf(RoomListFilter.Rooms, RoomListFilter.Unread))).isEqualTo(MutedChatsMode.HideMuted)
    }

    @Test
    fun `the Muted chip shows only muted chats, also combined with other chips`() {
        assertThat(MutedChats.modeFor(listOf(RoomListFilter.Muted))).isEqualTo(MutedChatsMode.OnlyMuted)
        assertThat(MutedChats.modeFor(listOf(RoomListFilter.Unread, RoomListFilter.Muted))).isEqualTo(MutedChatsMode.OnlyMuted)
        assertThat(MutedChats.modeFor(listOf(RoomListFilter.Favourites, RoomListFilter.Muted))).isEqualTo(MutedChatsMode.OnlyMuted)
    }

    @Test
    fun `Favourites and Invites are not touched`() {
        assertThat(MutedChats.modeFor(listOf(RoomListFilter.Favourites))).isEqualTo(MutedChatsMode.ShowAll)
        assertThat(MutedChats.modeFor(listOf(RoomListFilter.Favourites, RoomListFilter.Unread))).isEqualTo(MutedChatsMode.ShowAll)
        assertThat(MutedChats.modeFor(listOf(RoomListFilter.Invites))).isEqualTo(MutedChatsMode.ShowAll)
    }

    @Test
    fun `the Muted chip sits between Favourites and Invites and excludes only Invites`() {
        assertThat(RoomListFilter.entries).containsExactly(
            RoomListFilter.Unread,
            RoomListFilter.People,
            RoomListFilter.Rooms,
            RoomListFilter.Favourites,
            RoomListFilter.Muted,
            RoomListFilter.Invites,
        ).inOrder()
        assertThat(RoomListFilter.Muted.incompatibleFilters).containsExactly(RoomListFilter.Invites)
        assertThat(RoomListFilter.Invites.incompatibleFilters).contains(RoomListFilter.Muted)
        val strategy = DefaultFilterSelectionStrategy()
        strategy.select(RoomListFilter.Muted)
        strategy.select(RoomListFilter.Unread)
        strategy.select(RoomListFilter.Invites)
        assertThat(strategy.filterSelectionStates.value.filter { it.isSelected }.map { it.filter })
            .containsExactly(RoomListFilter.Muted, RoomListFilter.Unread).inOrder()
        assertThat(strategy.filterSelectionStates.value.map { it.filter }).doesNotContain(RoomListFilter.Invites)
    }

    @Test
    fun `the Muted chip has its own empty text`() {
        val resources = RoomListFiltersEmptyStateResources.fromSelectedFilters(listOf(RoomListFilter.Muted), isSpaceFilterSelected = false)
        assertThat(resources?.title).isEqualTo(io.element.android.features.home.impl.R.string.chagai_roomlist_filter_muted_empty_state_title)
    }

    // ---- the list itself -------------------------------------------------------------------

    @Test
    fun `default list - muted chats are left out, order of the rest is kept`() {
        val raw = listOf(muted(), normal(), muted(MUTED_2), normal(NORMAL_2))
        val visible = MutedChats.visible(raw, MutedChatsMode.HideMuted, emptySet())
        assertThat(visible.summaries.ids()).containsExactly(NORMAL, NORMAL_2).inOrder()
        assertThat(visible.hiddenCount).isEqualTo(2)
    }

    @Test
    fun `default list - a muted chat with unread messages or a mention is still left out`() {
        val raw = listOf(muted(unread = 5), muted(MUTED_2, unread = 1, mentions = 1), normal())
        val visible = MutedChats.visible(raw, MutedChatsMode.HideMuted, emptySet())
        assertThat(visible.summaries.ids()).containsExactly(NORMAL)
    }

    @Test
    fun `default list - a muted favourite is left out, the Favourites chip shows it`() {
        val raw = listOf(muted(isFavorite = true), normal())
        assertThat(MutedChats.visible(raw, MutedChatsMode.HideMuted, emptySet()).summaries.ids()).containsExactly(NORMAL)
        val favourites = MutedChats.visible(raw, MutedChats.modeFor(listOf(RoomListFilter.Favourites)), emptySet())
        assertThat(favourites.summaries.ids()).containsExactly(MUTED, NORMAL).inOrder()
        assertThat(favourites.hiddenCount).isEqualTo(0)
    }

    @Test
    fun `default list - a room muted in the push rules is left out even when its row does not say so yet`() {
        val raw = listOf(normal(MUTED), normal())
        val visible = MutedChats.visible(raw, MutedChatsMode.HideMuted, setOf(MUTED))
        assertThat(visible.summaries.ids()).containsExactly(NORMAL)
    }

    @Test
    fun `default list - an invitation is never hidden`() {
        val raw = listOf(muted(membership = CurrentUserMembership.INVITED), normal())
        val visible = MutedChats.visible(raw, MutedChatsMode.HideMuted, setOf(MUTED))
        assertThat(visible.summaries.ids()).containsExactly(MUTED, NORMAL).inOrder()
    }

    @Test
    fun `nothing muted - the very same list is passed through`() {
        val raw = listOf(normal(), normal(NORMAL_2))
        val visible = MutedChats.visible(raw, MutedChatsMode.HideMuted, emptySet())
        assertThat(visible.summaries).isSameInstanceAs(raw)
        assertThat(visible.rawRange(0..1)).isEqualTo(0..1)
    }

    @Test
    fun `Muted chip - the rows the SDK returns are shown as they are`() {
        val raw = listOf(muted(), muted(MUTED_2, unread = 3))
        val visible = MutedChats.visible(raw, MutedChatsMode.OnlyMuted, setOf(MUTED, MUTED_2))
        assertThat(visible.summaries).isSameInstanceAs(raw)
    }

    @Test
    fun `Muted chip - the SDK is asked for exactly the muted rooms on top of the other chips`() {
        val base = MatrixRoomListFilter.All(listOf(RoomListFilter.Muted.into(), RoomListFilter.Unread.into()))
        assertThat(MutedChats.sdkFilter(base, MutedChatsMode.OnlyMuted, setOf(MUTED_2, MUTED))).isEqualTo(
            MatrixRoomListFilter.all(base, MatrixRoomListFilter.Identifiers(listOf(MUTED_2, MUTED)))
        )
        assertThat(MutedChats.sdkFilter(base, MutedChatsMode.HideMuted, setOf(MUTED))).isSameInstanceAs(base)
        assertThat(MutedChats.sdkFilter(base, MutedChatsMode.ShowAll, setOf(MUTED))).isSameInstanceAs(base)
    }

    // ---- loading more rooms when rows are left out -----------------------------------------

    @Test
    fun `positions of shown rows are translated back to the SDK list`() {
        // raw: 0 muted, 1 normal, 2 muted, 3 muted, 4 normal, 5 muted
        val raw = listOf(muted(), normal(), muted(MUTED_2), muted(RoomId("!m3:s")), normal(NORMAL_2), muted(RoomId("!m4:s")))
        val visible = MutedChats.visible(raw, MutedChatsMode.HideMuted, emptySet())
        assertThat(visible.rawRange(0..0)).isEqualTo(1..1)
        // the last shown row (or anything beyond it) means everything loaded has been seen
        assertThat(visible.rawRange(0..1)).isEqualTo(1..5)
        assertThat(visible.rawRange(0..7)).isEqualTo(1..5)
        assertThat(visible.rawRange(IntRange.EMPTY).isEmpty()).isTrue()
    }

    @Test
    fun `when every loaded row is muted, the whole SDK list counts as seen`() {
        val visible = MutedChats.visible(listOf(muted(), muted(MUTED_2)), MutedChatsMode.HideMuted, emptySet())
        assertThat(visible.summaries).isEmpty()
        assertThat(visible.rawRange(0..0)).isEqualTo(0..1)
    }

    @Test
    fun `more rooms are requested only while too few rows are left, once per list size`() {
        val few = MutedChats.visible(listOf(muted(), normal()), MutedChatsMode.HideMuted, emptySet())
        assertThat(MutedChats.needsMoreRows(few, lastRequestedAtRawSize = -1)).isTrue()
        assertThat(MutedChats.needsMoreRows(few, lastRequestedAtRawSize = 2)).isFalse()
        val nothingHidden = MutedChats.visible(listOf(normal()), MutedChatsMode.HideMuted, emptySet())
        assertThat(MutedChats.needsMoreRows(nothingHidden, -1)).isFalse()
        val enough = MutedChats.visible(
            listOf(muted()) + List(MutedChats.MIN_VISIBLE_ROWS) { normal(RoomId("!n$it:s")) },
            MutedChatsMode.HideMuted,
            emptySet(),
        )
        assertThat(MutedChats.needsMoreRows(enough, -1)).isFalse()
    }

    // ---- where "muted" comes from ----------------------------------------------------------

    @Test
    fun `muted rooms are read from the push rules - only the rooms whose own rule says mute`() = runTest {
        val service = FakeRules(
            mapOf(
                MUTED to RoomNotificationMode.MUTE,
                NORMAL to RoomNotificationMode.ALL_MESSAGES,
                NORMAL_2 to RoomNotificationMode.MENTIONS_AND_KEYWORDS_ONLY,
            )
        )
        assertThat(MutedChats.loadMutedIds(service)).containsExactly(MUTED)
    }

    @Test
    fun `unreadable push rules keep the previous answer`() = runTest {
        val service = FakeRules(emptyMap(), fail = true)
        assertThat(MutedChats.loadMutedIds(service)).isNull()
    }

    // ---- wired into the chat list ----------------------------------------------------------

    @Test
    fun `chat list - muted chats are not shown, muted with unread included`() = runTest {
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(muted(unread = 2), normal(), muted(MUTED_2, isFavorite = true))))
        val dataSource = createDataSource(roomList)
        dataSource.roomSummariesFlow.test {
            dataSource.launchIn(backgroundScope)
            assertThat(awaitItem().map { it.roomId }).containsExactly(NORMAL)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `chat list - Favourites chip shows a muted favourite, back to default hides it again`() = runTest {
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(muted(isFavorite = true), normal())))
        val dataSource = createDataSource(roomList)
        dataSource.launchIn(backgroundScope)
        runCurrent()
        assertThat(dataSource.roomSummariesFlow.first().map { it.roomId }).containsExactly(NORMAL)
        val favourites = MatrixRoomListFilter.All(listOf(RoomListFilter.Favourites.into()))
        dataSource.updateFilter(favourites, MutedChats.modeFor(listOf(RoomListFilter.Favourites)))
        runCurrent()
        assertThat(roomList.currentFilter.value).isEqualTo(favourites)
        assertThat(dataSource.roomSummariesFlow.first().map { it.roomId }).containsExactly(MUTED, NORMAL).inOrder()
        dataSource.updateFilter(MatrixRoomListFilter.all(), MutedChats.modeFor(emptyList()))
        runCurrent()
        assertThat(dataSource.roomSummariesFlow.first().map { it.roomId }).containsExactly(NORMAL)
    }

    @Test
    fun `chat list - Muted chip asks the SDK for the muted rooms and follows mute and unmute`() = runTest {
        val rules = FakeRules(mapOf(MUTED to RoomNotificationMode.MUTE))
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(muted(), normal())))
        val dataSource = createDataSource(roomList, rules)
        dataSource.launchIn(backgroundScope)
        runCurrent()
        val base = MatrixRoomListFilter.All(listOf(RoomListFilter.Muted.into()))
        dataSource.updateFilter(base, MutedChats.modeFor(listOf(RoomListFilter.Muted)))
        runCurrent()
        assertThat(roomList.currentFilter.value).isEqualTo(MatrixRoomListFilter.all(base, MatrixRoomListFilter.Identifiers(listOf(MUTED))))
        // The (fake) SDK answers with the muted room only; it is shown, not hidden.
        roomList.summaries.value = listOf(muted())
        runCurrent()
        assertThat(dataSource.roomSummariesFlow.first().map { it.roomId }).containsExactly(MUTED)

        // He mutes a second chat: the push rules change, the chip follows.
        rules.modes = mapOf(MUTED to RoomNotificationMode.MUTE, MUTED_2 to RoomNotificationMode.MUTE)
        rules.changes.emit(Unit)
        advanceTimeBy(1_000)
        runCurrent()
        assertThat(roomList.currentFilter.value).isEqualTo(MatrixRoomListFilter.all(base, MatrixRoomListFilter.Identifiers(listOf(MUTED_2, MUTED))))

        // He unmutes both.
        rules.modes = emptyMap()
        rules.changes.emit(Unit)
        advanceTimeBy(1_000)
        runCurrent()
        assertThat(roomList.currentFilter.value).isEqualTo(MatrixRoomListFilter.all(base, MatrixRoomListFilter.Identifiers(emptyList())))
    }

    @Test
    fun `chat list - a chat muted in the push rules leaves the default list before its row is refreshed`() = runTest {
        val rules = FakeRules(emptyMap())
        // Both rows look unmuted (the SDK has not refreshed them yet).
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(normal(MUTED), normal())))
        val dataSource = createDataSource(roomList, rules)
        dataSource.launchIn(backgroundScope)
        runCurrent()
        assertThat(dataSource.roomSummariesFlow.first().map { it.roomId }).containsExactly(MUTED, NORMAL).inOrder()
        rules.modes = mapOf(MUTED to RoomNotificationMode.MUTE)
        rules.changes.emit(Unit)
        advanceTimeBy(1_000)
        runCurrent()
        assertThat(dataSource.roomSummariesFlow.first().map { it.roomId }).containsExactly(NORMAL)
        // and comes back when unmuted
        rules.modes = emptyMap()
        rules.changes.emit(Unit)
        advanceTimeBy(1_000)
        runCurrent()
        assertThat(dataSource.roomSummariesFlow.first().map { it.roomId }).containsExactly(MUTED, NORMAL).inOrder()
    }

    @Test
    fun `chat list - a first page full of muted chats loads more instead of looking empty`() = runTest {
        var loadMoreCalls = 0
        val summaries = MutableStateFlow(listOf(muted(), muted(MUTED_2)))
        val roomList = FakeDynamicRoomList(
            summaries = summaries,
            loadMoreLambda = {
                loadMoreCalls++
                // the next page brings a normal chat, then the list is complete
                summaries.value = listOf(muted(), muted(MUTED_2), normal())
            },
        )
        val dataSource = createDataSource(roomList)
        dataSource.launchIn(backgroundScope)
        runCurrent()
        assertThat(dataSource.roomSummariesFlow.first().map { it.roomId }).containsExactly(NORMAL)
        // one request for the 2-row list, one for the 3-row list, then it stops: the list did not grow any more
        assertThat(loadMoreCalls).isEqualTo(2)
    }

    @Test
    fun `chat list - scrolling to the last shown row loads more although muted rows are left out`() = runTest {
        var loadMoreCalls = 0
        val many = List(30) { normal(RoomId("!n$it:s")) } + List(100) { muted(RoomId("!m$it:s")) }
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(many), loadMoreLambda = { loadMoreCalls++ })
        val dataSource = createDataSource(roomList)
        dataSource.launchIn(backgroundScope)
        runCurrent()
        assertThat(dataSource.roomSummariesFlow.first()).hasSize(30)
        assertThat(loadMoreCalls).isEqualTo(0)
        // Row 5 of 30 shown: far from the end of the 130 loaded rows.
        dataSource.updateVisibleRange(0..5)
        assertThat(loadMoreCalls).isEqualTo(0)
        // The last shown row: without the translation this is position 29 of 130 and nothing would load.
        dataSource.updateVisibleRange(20..29)
        assertThat(loadMoreCalls).isEqualTo(1)
    }

    // ---- search ----------------------------------------------------------------------------

    @Test
    fun `search - muted chats are found`() = runTest {
        val roomList = FakeDynamicRoomList(summaries = MutableStateFlow(listOf(muted(unread = 1), normal())))
        val searchDataSource = RoomListSearchDataSource(
            coroutineScope = backgroundScope,
            roomListService = FakeRoomListService(createRoomListLambda = { roomList }),
            coroutineDispatchers = testCoroutineDispatchers(),
            roomSummaryFactory = aRoomListRoomSummaryFactory(),
        )
        searchDataSource.setSearchQuery("chess", additionalFilters = null)
        // search hands the name to the SDK and nothing else: no muted filter
        assertThat(roomList.currentFilter.value).isEqualTo(MatrixRoomListFilter.NormalizedMatchRoomName("chess"))
        assertThat(searchDataSource.roomSummaries.first().map { it.roomId }).containsExactly(MUTED, NORMAL).inOrder()
    }

    private fun TestScope.createDataSource(
        roomList: FakeDynamicRoomList,
        rules: NotificationSettingsService = FakeRules(emptyMap()),
    ) = RoomListDataSource(
        roomListService = FakeRoomListService(createRoomListLambda = { roomList }),
        roomListRoomSummaryFactory = aRoomListRoomSummaryFactory(),
        coroutineDispatchers = testCoroutineDispatchers(),
        notificationSettingsService = rules,
        sessionCoroutineScope = backgroundScope,
        dateTimeObserver = FakeDateTimeObserver(),
        analyticsService = FakeAnalyticsService(),
    )
}

/** Push rules as far as the chat list reads them: which rooms have a rule of their own, and what it says. */
private class FakeRules(
    var modes: Map<RoomId, RoomNotificationMode>,
    private val fail: Boolean = false,
    private val delegate: NotificationSettingsService = FakeNotificationSettingsService(),
) : NotificationSettingsService by delegate {
    val changes = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    override val notificationSettingsChangeFlow: SharedFlow<Unit> = changes

    override suspend fun getRoomsWithUserDefinedRules(): Result<List<RoomId>> {
        return if (fail) Result.failure(IllegalStateException("no rules")) else Result.success(modes.keys.toList())
    }

    override suspend fun getRoomNotificationSettings(roomId: RoomId, isEncrypted: Boolean, isOneToOne: Boolean): Result<RoomNotificationSettings> {
        val mode = modes[roomId]
        return Result.success(RoomNotificationSettings(mode = mode ?: RoomNotificationMode.ALL_MESSAGES, isDefault = mode == null))
    }
}
