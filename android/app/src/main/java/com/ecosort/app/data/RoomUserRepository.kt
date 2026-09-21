package com.ecosort.app.data

import com.ecosort.app.data.local.UserStateDao
import com.ecosort.app.data.sync.UserIdentity
import com.ecosort.app.data.sync.UserIdentityProvider
import com.ecosort.app.model.UserState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map

class RoomUserRepository(
    private val dao: UserStateDao,
    private val identityProvider: UserIdentityProvider,
) : UserRepository {

    override fun observeUserState(userId: String): Flow<UserState> =
        dao.observeUserState(userId)
            .map { entity -> entity?.toModel() ?: UserState.empty(userId) }

    /**
     * Follows the identity, then the row behind it. `flatMapLatest` cancels the
     * previous user's query on a sign-in or sign-out, so the stream can never
     * show two profiles at once or keep emitting the signed-out account's
     * numbers after the session changed.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeCurrentUserState(): Flow<UserState> =
        identityProvider.observeIdentity()
            .flatMapLatest { identity -> observeUserState(identity.id) }

    override suspend fun userState(userId: String): UserState? =
        dao.getUserState(userId)?.toModel()

    override suspend fun currentUserState(): UserState {
        val userId = identityProvider.currentIdentity().id
        return userState(userId) ?: UserState.empty(userId)
    }

    override suspend fun currentIdentity(): UserIdentity = identityProvider.currentIdentity()

    override suspend fun upsertUserState(state: UserState) = dao.upsert(state.toEntity())
}
