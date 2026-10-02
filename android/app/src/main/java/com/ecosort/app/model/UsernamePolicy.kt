package com.ecosort.app.model

/**
 * The single, shared rule for account usernames.
 *
 * A username in EcoSort is a *label*, never an identifier: the Firebase UID
 * owns identity, Room/Firestore keys, sync, leaderboard ownership and the
 * security rules, and two accounts are free to share a username. The rule is
 * therefore about presentation only -- a trimmed, non-blank string capped so it
 * fits the Impact header and the leaderboard rows.
 *
 * Registration ([com.ecosort.app.ui.auth.AuthViewModel]) and the Impact
 * "edit username" dialog ([com.ecosort.app.ui.impact.ImpactViewModel]) both call
 * [validate] on an already-trimmed value, so the two entry points cannot drift
 * apart. Callers trim before validating; this policy never trims, because the
 * trimmed length is what the cap applies to.
 */
object UsernamePolicy {

    /** Inclusive upper bound on the trimmed username, in characters. */
    const val MAX_LENGTH = 30

    /**
     * Validates an already-trimmed username.
     *
     * @return `null` when the username is acceptable, otherwise the reason it
     *   is not so each caller can map it to its own message.
     */
    fun validate(trimmedUsername: String): UsernameError? = when {
        trimmedUsername.isBlank() -> UsernameError.BLANK
        trimmedUsername.length > MAX_LENGTH -> UsernameError.TOO_LONG
        else -> null
    }
}

/** Why a username was rejected by [UsernamePolicy.validate]. */
enum class UsernameError {
    /** Empty, or whitespace only, after trimming. */
    BLANK,

    /** Longer than [UsernamePolicy.MAX_LENGTH] characters after trimming. */
    TOO_LONG,
}
