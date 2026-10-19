package com.ecosort.app.data.remote

import com.ecosort.app.data.sync.syncKey
import com.ecosort.app.model.ScanMode
import com.ecosort.app.model.ScanRecord
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The scan document's key and its parser, which together decide whether a scan
 * that went up from one install is recognised when it comes down on another.
 */
class ScanDocumentTest {

    private val noon: Instant = Instant.parse("2026-03-10T04:00:00Z")

    private fun scan(
        label: String = "plastic_bottle",
        confidence: Float = 0.9134f,
        capturedAt: Instant = noon,
        id: Long = 0,
    ) = ScanRecord(id = id, label = label, confidence = confidence, capturedAt = capturedAt, modelVersion = "1.0.0")

    /** What a document written by `toDocument` reads back as: Firestore stores a Float as a double. */
    private fun fieldsOf(scan: ScanRecord, mode: String? = scan.mode.name) = buildMap<String, Any?> {
        put("local_id", scan.id)
        put("label", scan.label)
        put("confidence", scan.confidence.toDouble())
        put("captured_at_ms", scan.capturedAt.toEpochMilli())
        put("model_version", scan.modelVersion)
        mode?.let { put("mode", it) }
        scan.correctness?.let { put("correctness", it) }
    }

    @Test
    fun `the key does not depend on the row id an install happened to give the scan`() {
        assertEquals(scan(id = 1).syncKey, scan(id = 107).syncKey)
    }

    /** Two bottles in one frame: same millisecond, same label, different boxes. */
    @Test
    fun `two objects logged in the same millisecond get different keys`() {
        assertNotEquals(scan(confidence = 0.9134f).syncKey, scan(confidence = 0.8871f).syncKey)
    }

    @Test
    fun `scans a millisecond apart or of different things get different keys`() {
        assertNotEquals(scan().syncKey, scan(capturedAt = noon.plusMillis(1)).syncKey)
        assertNotEquals(scan().syncKey, scan(label = "glass_bottle").syncKey)
    }

    /** The whole point: up as a document, down as a row, and still the same scan. */
    @Test
    fun `a scan keeps its key through the cloud and back`() {
        val original = scan(id = 12).copy(mode = ScanMode.LEARN, correctness = false)

        val restored = scanRecordFromFields(fieldsOf(original))!!

        assertEquals(original.syncKey, restored.syncKey)
        assertEquals(original.copy(id = 0), restored)
    }

    @Test
    fun `the document id is the key, and never contains a path separator`() {
        assertEquals(scan().syncKey, scanDocumentId(scan()))
        assertEquals(false, scanDocumentId(scan(label = "tetra/pak")).contains('/'))
    }

    /** Documents uploaded before `mode` was a field. */
    @Test
    fun `a document without a mode is a quiz answer only if it has a correctness`() {
        val answered = scan().copy(correctness = true)

        assertEquals(ScanMode.LEARN, scanRecordFromFields(fieldsOf(answered, mode = null))!!.mode)
        assertEquals(ScanMode.QUICK, scanRecordFromFields(fieldsOf(scan(), mode = null))!!.mode)
    }

    @Test
    fun `a mode this build does not know falls back the same way`() {
        assertEquals(ScanMode.QUICK, scanRecordFromFields(fieldsOf(scan(), mode = "TURBO"))!!.mode)
    }

    @Test
    fun `a document missing its label or its timestamp is skipped, not fatal`() {
        assertNull(scanRecordFromFields(fieldsOf(scan()) - "label"))
        assertNull(scanRecordFromFields(fieldsOf(scan()) - "captured_at_ms"))
        assertNull(scanRecordFromFields(emptyMap()))
    }

    /** The console writes whole numbers as longs; a confidence of exactly 1 arrives as one. */
    @Test
    fun `numbers of either width are read`() {
        val fields = fieldsOf(scan()) + mapOf("confidence" to 1L, "captured_at_ms" to noon.toEpochMilli().toDouble())

        val restored = scanRecordFromFields(fields)!!

        assertEquals(1f, restored.confidence)
        assertEquals(noon, restored.capturedAt)
    }
}
