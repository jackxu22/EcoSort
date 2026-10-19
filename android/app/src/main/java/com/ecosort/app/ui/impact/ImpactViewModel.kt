package com.ecosort.app.ui.impact

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.ecosort.app.EcoSortApplication
import com.ecosort.app.R
import com.ecosort.app.data.AuthErrorType
import com.ecosort.app.data.AuthException
import com.ecosort.app.data.AuthRepository
import com.ecosort.app.data.StatsRepository
import com.ecosort.app.data.UserRepository
import com.ecosort.app.data.authErrorMessageRes
import com.ecosort.app.model.AuthState
import com.ecosort.app.model.EcoSortUser
import com.ecosort.app.model.UserState
import com.ecosort.app.model.UsernameError
import com.ecosort.app.model.UsernamePolicy
import java.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything the Impact dashboard needs, combined from two sources.
 *
 * [UserRepository.observeCurrentUserState] follows the identity (Firebase UID
 * or guest id) and emits the gamification profile behind it.
 * [AuthRepository.authState] carries the session, which decides whether the
 * header shows a real name, a "Guest Account" tag, or a sign-in prompt.
 *
 * Combining them in one ViewModel rather than in the composable means the
 * screen never has to reason about two independent streams that can disagree
 * during a sign-in transition.
 *
 * The EPA numbers and the streak are *mapped* here rather than left to the
 * composable: both need a rule ([UserState.totalTreesSaved] for the seedling
 * equivalent, [UserState.effectiveStreak] for whether the stored run is still
 * alive today), and a rule belongs next to the stream it reads, not inside a
 * layout that recomposes for unrelated reasons.
 *
 * [clock] supplies "now" for that read-time streak check. It is injected rather
 * than read from the system clock inline so the mapping can be pinned to a fixed
 * instant in a test.
 */
class ImpactViewModel(
    userRepository: UserRepository,
    statsRepository: StatsRepository,
    private val authRepository: AuthRepository,
    private val clock: Clock = Clock.systemDefaultZone(),
) : ViewModel() {

    /**
     * Ends the session (SCRUM-109).
     *
     * Nothing else to do here: `authState` is the stream the header already
     * renders from, so the screen returns to its signed-out form on the next
     * emission rather than being navigated anywhere. The account's scans stay
     * in the database -- signing out is not a request to forget what the
     * device has recorded -- but they are filed under the account, so the
     * totals and History switch to the guest's along with the profile and
     * come back with the next sign-in.
     *
     * The confirmation the ticket asks for lives in the UI. This is the
     * irreversible half, and it does not get to decide whether the user meant
     * it.
     */
    fun signOut() {
        viewModelScope.launch { authRepository.signOut() }
    }

    private val _profileEdit = MutableStateFlow(ProfileEditState())

    /**
     * Transient state for the "Edit username" dialog: whether a save is in
     * flight, the recoverable error to show, and the name that was just saved
     * (the signal for the dialog to close). Kept separate from [uiState] so a
     * dialog dismissal or a hero recomposition never disturbs the dashboard.
     */
    val profileEdit: StateFlow<ProfileEditState> = _profileEdit.asStateFlow()

    init {
        // The rename dialog is bound to whichever account is signed in. When that
        // account changes -- a switch, a sign-out, or a guest upgrade -- an open
        // editor and any half-typed or in-flight state belong to the previous
        // identity, so drop them rather than let a stale save carry over to the
        // new account. Keyed on the UID so a successful rename (same UID) never
        // disturbs the dialog that is still showing its confirmation.
        viewModelScope.launch {
            var lastUid: String? = null
            authRepository.authState.collect { state ->
                val uid = (state as? AuthState.Authenticated)?.user?.uid
                if (uid != lastUid) {
                    lastUid = uid
                    _profileEdit.value = ProfileEditState()
                }
            }
        }
    }

    /**
     * Validates and persists a new username for the signed-in account.
     *
     * The rule is the shared [UsernamePolicy], identical to registration. On
     * success the repository publishes the renamed user through
     * [AuthRepository.authState], which [uiState] already combines -- so the
     * hero updates on the next emission without a logout or restart, and the
     * name survives both because it is written to the Firebase Auth profile.
     *
     * On failure the previous name stays: [uiState] is only ever driven by the
     * repository's stream, and a failed save never publishes, so the screen
     * keeps showing the old name while the dialog surfaces the error. Duplicate
     * saves are blocked by [ProfileEditState.isSaving]; the repository serializes
     * the write with sign-in/sign-out so a delayed save cannot land on a
     * different account.
     */
    fun updateDisplayName(rawName: String) {
        if (_profileEdit.value.isSaving) return
        val trimmed = rawName.trim()
        val usernameError = UsernamePolicy.validate(trimmed)
        if (usernameError != null) {
            _profileEdit.update { it.copy(errorMessageRes = usernameError.toMessageRes()) }
            return
        }
        // Bind the rename to the account signed in *now* -- the one the dialog is
        // showing. If the session switches before the repository acquires its
        // lock, the repository rejects the rename rather than apply it to the
        // new account.
        val expectedUid = authRepository.currentUser?.uid
        _profileEdit.update { it.copy(isSaving = true, errorMessageRes = null) }
        viewModelScope.launch {
            try {
                val result = if (expectedUid == null) {
                    Result.failure<EcoSortUser>(
                        AuthException(
                            AuthErrorType.SESSION_MISMATCH, "No signed-in user to rename",
                        ),
                    )
                } else {
                    authRepository.updateDisplayName(trimmed, expectedUid)
                }
                result
                    .onSuccess {
                        _profileEdit.update {
                            it.copy(isSaving = false, savedName = trimmed, errorMessageRes = null)
                        }
                    }
                    .onFailure { error ->
                        _profileEdit.update {
                            it.copy(isSaving = false, errorMessageRes = renameErrorMessageRes(error))
                        }
                    }
            } finally {
                _profileEdit.update { it.copy(isSaving = false) }
            }
        }
    }

    /** Resets the dialog state once it has closed, so it reopens clean. */
    fun onProfileEditDismissed() {
        _profileEdit.value = ProfileEditState()
    }

    private fun UsernameError.toMessageRes(): Int = when (this) {
        UsernameError.BLANK -> R.string.auth_error_blank_username
        UsernameError.TOO_LONG -> R.string.auth_error_username_too_long
    }

    /**
     * Maps a failed rename to the message the *Edit username* dialog shows.
     *
     * A profile-write failure or a session mismatch surfaced here is a "couldn't
     * save your username" moment. It must not reuse
     * [R.string.auth_error_profile_update] ("Account created, but…"), which is
     * worded for registration and reads as nonsense on a rename of an account
     * that already existed. Every other failure keeps the shared mapping.
     */
    @StringRes
    private fun renameErrorMessageRes(error: Throwable): Int =
        when ((error as? AuthException)?.type) {
            AuthErrorType.PROFILE_UPDATE_FAILED, AuthErrorType.SESSION_MISMATCH ->
                R.string.impact_edit_username_error
            else -> authErrorMessageRes(error)
        }

    /**
     * Lifetime totals for the achievements, from the per-day aggregate -- one
     * indexed range read, never a scan of `scan_records`. The upper bound is
     * open-ended rather than today, so a screen left open past midnight still
     * counts the new day's scans.
     */
    private val lifetime = statsRepository.observeRange(FIRST_DAY_KEY, LAST_DAY_KEY)
        .map { days -> Lifetime(total = days.sumOf { it.totalScans }, glass = days.sumOf { it.glassCount }) }

    val uiState: StateFlow<ImpactUiState> = combine(
        userRepository.observeCurrentUserState(),
        authRepository.authState,
        lifetime,
    ) { userState, authState, totals ->
        ImpactUiState(
            userState = userState,
            authState = authState,
            user = (authState as? AuthState.Authenticated)?.user,
            metrics = ImpactMetrics.from(userState),
            // The zone the ledger wrote the streak under is the device zone, so
            // the badge's "today" is the same midnight the scan was counted in.
            streakDays = userState.effectiveStreak(clock.millis(), clock.zone),
            totalScans = totals.total,
            badges = achievementsFor(
                totalScans = totals.total,
                glassScans = totals.glass,
                longestStreak = userState.longestStreak,
            ),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ImpactUiState(),
    )

    private data class Lifetime(val total: Int, val glass: Int)

    companion object {
        /** `daily_stats` keys are ISO dates; these bracket every one there can be. */
        private const val FIRST_DAY_KEY = "1970-01-01"
        private const val LAST_DAY_KEY = "9999-12-31"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY] as EcoSortApplication
                ImpactViewModel(
                    userRepository = app.container.userRepository,
                    statsRepository = app.container.statsRepository,
                    authRepository = app.container.authRepository,
                )
            }
        }
    }
}

/**
 * Snapshot of the Impact dashboard.
 *
 * [userState] is always present (a zeroed profile before the first scan), so
 * the level/XP/streak section never has to render a "loading" placeholder.
 * [user] is `null` when nobody is signed in -- not even anonymously -- which
 * is the signal for the header to show the sign-in prompt.
 *
 * [metrics] and [streakDays] are derived from [userState] on every emission, so
 * saving a scan moves all three numbers on the next frame the Room stream
 * delivers -- which is the same frame the profile header moves on.
 */
data class ImpactUiState(
    val userState: UserState = UserState.empty(""),
    val authState: AuthState = AuthState.Loading,
    val user: EcoSortUser? = null,
    val metrics: ImpactMetrics = ImpactMetrics.EMPTY,
    val streakDays: Int = 0,
    val totalScans: Int = 0,
    val badges: List<AchievementBadge> = achievementsFor(0, 0, 0),
)

/**
 * State of the "Edit username" dialog on the Impact account row.
 *
 * [isSaving] disables Save/Cancel and shows a spinner so a slow profile write
 * cannot be tapped twice. [errorMessageRes] carries a recoverable validation or
 * network error to render inline. [savedName] is set only after the repository
 * confirms the rename, and is the signal for the dialog to close; the hero
 * itself updates from [AuthRepository.authState], not from this field.
 */
data class ProfileEditState(
    val isSaving: Boolean = false,
    @StringRes val errorMessageRes: Int? = null,
    val savedName: String? = null,
)

/**
 * The three EPA figures the dashboard reports (SCRUM-63).
 *
 * A projection of [UserState], not a second store: CO2 and water are the lifetime
 * columns the ledger accumulates, and trees saved is [UserState.totalTreesSaved]
 * -- the EPA 2023 seedling equivalent of the CO2 total. Nothing here is
 * persisted, so the numbers cannot drift from the profile they came from.
 */
data class ImpactMetrics(
    val co2AvoidedKg: Float,
    val waterPreservedLitres: Float,
    val treesSaved: Float,
) {
    companion object {
        /** A profile nobody has scanned against yet. */
        val EMPTY = ImpactMetrics(0f, 0f, 0f)

        fun from(userState: UserState): ImpactMetrics = ImpactMetrics(
            co2AvoidedKg = userState.totalCo2Saved.toFloat(),
            waterPreservedLitres = userState.totalWaterSaved.toFloat(),
            treesSaved = userState.totalTreesSaved.toFloat(),
        )
    }
}
