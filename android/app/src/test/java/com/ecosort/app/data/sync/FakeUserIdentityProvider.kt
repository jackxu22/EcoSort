package com.ecosort.app.data.sync

/**
 * An identity a test can move between signed-in and guest, which is the switch
 * that decides whether the sync engine is allowed to touch the network at all.
 */
class FakeUserIdentityProvider(var identity: UserIdentity) : UserIdentityProvider {

    override suspend fun currentIdentity(): UserIdentity = identity

    fun signIn(uid: String) {
        identity = UserIdentity.Firebase(uid)
    }

    fun signOut(guestId: String = GUEST_ID) {
        identity = UserIdentity.Guest(guestId)
    }

    companion object {
        const val GUEST_ID = "guest-device-1"

        fun signedIn(uid: String) = FakeUserIdentityProvider(UserIdentity.Firebase(uid))
    }
}
