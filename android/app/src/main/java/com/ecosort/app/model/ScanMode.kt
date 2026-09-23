package com.ecosort.app.model

/**
 * How the Scan tab behaves once something is recognised.
 *
 * QUICK reports and gets out of the way; LEARN conceals the label and runs a
 * guess-before-reveal loop instead (WBS 2.4.3). Both write
 * [ScanRecord.correctness]; Quick Mode's auto-saves just leave it null.
 *
 * Lives in `model/` rather than `ui/scan/` because a persisted [ScanRecord]
 * now carries which mode produced it (WBS 2.6 / FR8): the domain must not
 * depend on the UI layer, so the enum the record stores belongs here.
 */
enum class ScanMode { QUICK, LEARN }
