package com.ecosort.app.data

import com.ecosort.app.model.ScanRecord

/**
 * The one write path a saved scan takes: persisting the record, the day's
 * aggregate and the user's profile as a single all-or-nothing unit (SCRUM-52).
 *
 * Splitting it into three repository calls would leave the app able to show a
 * scan in History that the streak and the day's counters never accounted for --
 * the kind of inconsistency a user notices, because the three numbers appear on
 * the same screen.
 */
interface ScanLedger {

    /**
     * Records [scan] and folds it into the day's counters and the user profile.
     *
     * All three writes are dated by [ScanRecord.capturedAt] rather than by the
     * moment the transaction happens to run. A detection captured at 23:59 and
     * persisted a second later belongs to the day the user was holding the phone,
     * and letting the daily bucket use one clock while the streak uses another is
     * precisely the disagreement this ledger exists to make impossible.
     *
     * @return the id of the inserted `scan_records` row.
     */
    suspend fun recordScanTransaction(scan: ScanRecord): Long

    /**
     * Reverses [recordScanTransaction] for the row [scan] identifies (`scan.id`
     * must be the id that call returned): deletes it and folds the same
     * contribution back out of the day's counters and the profile, as one
     * transaction (WBS 2.4.2's 5-second undo).
     *
     * A ledger is free to no-op the profile/day half of this if it no longer
     * holds what it needs to reverse them correctly -- see
     * [com.ecosort.app.model.UserState.afterUndoingScan] for why that can
     * legitimately happen -- but the row itself must always end up deleted.
     */
    suspend fun unrecordScanTransaction(scan: ScanRecord)
}
