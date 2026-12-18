package com.aether.app.platform.widget

import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.database.dao.ChatDao
import com.aether.core.database.prefs.NotificationPreferencesRepository
import com.aether.core.sync.account.AccountState
import com.aether.core.sync.account.AccountStore
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * Room-backed source of [ChatsWidgetState]: the database is only touched once this device is registered (before
 * that there is nothing to show and no key to open it with). Runs on the IO dispatcher.
 */
@Singleton
class ChatsWidgetData @Inject constructor(
    private val chats: ChatDao,
    private val preferences: NotificationPreferencesRepository,
    private val accounts: AccountStore,
    private val clock: Clock,
    private val dispatchers: AetherDispatchers,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(): Flow<ChatsWidgetState> = accounts.state
        .map { it is AccountState.Registered }
        .distinctUntilChanged()
        .flatMapLatest { registered ->
            if (!registered) {
                flowOf(ChatsWidgetState.SignedOut)
            } else {
                combine(chats.observeChatList(archived = false, includeLocked = false), preferences.lockScreenPrivacy) { items, privacy ->
                    ChatsWidgetState.of(items, privacy, Instant.ofEpochMilli(clock.nowMillis()))
                }
            }
        }
        .distinctUntilChanged()
        .catch { error ->
            SafeLogger.w(TAG, error) { "widget data unavailable" }
            emit(ChatsWidgetState.SignedOut)
        }
        .flowOn(dispatchers.io)

    private companion object {
        const val TAG = "ChatsWidget"
    }
}
