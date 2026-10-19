package com.ecosort.app.data.remote

import android.util.Log
import android.util.SparseArray
import com.ecosort.app.data.RecyclePointException
import com.ecosort.app.data.RecyclePointFailure
import com.ecosort.app.model.GeoCoordinate
import com.ecosort.app.model.RecyclePointDraft
import com.ecosort.app.model.RecyclePointSource
import com.ecosort.app.model.RecyclePointStatus
import com.ecosort.app.model.RecyclePointType
import com.ecosort.app.model.WasteCategory
import com.google.android.gms.tasks.Tasks
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.QuerySnapshot
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.MockedConstruction
import org.mockito.MockedStatic
import org.mockito.Mockito.RETURNS_SELF
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockConstruction
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.verify

class FirestoreRecyclePointRepositoryTest {
    private lateinit var logs: MockedStatic<Log>
    private lateinit var sparseArrays: MockedConstruction<SparseArray<*>>
    private lateinit var firestore: FirebaseFirestore
    private lateinit var repository: FirestoreRecyclePointRepository

    private val campus = GeoCoordinate(3.0640, 101.6007)

    @Before fun setUp() {
        logs = mockStatic(Log::class.java)
        // Firestore's error-code enum initializes an Android SparseArray.
        sparseArrays = mockConstruction(SparseArray::class.java)
        firestore = mock(FirebaseFirestore::class.java)
        repository = FirestoreRecyclePointRepository(firestore)
    }

    @After fun tearDown() {
        sparseArrays.close()
        logs.close()
    }

    private fun fields(
        name: Any? = "Sunway recycling centre",
        latitude: Any? = 3.0733,
        longitude: Any? = 101.6071,
        type: Any? = "centre",
        status: Any? = "approved",
        categories: Any? = listOf("paper", "metal"),
    ) = mapOf(
        "name" to name,
        "latitude" to latitude,
        "longitude" to longitude,
        "geohash" to "w2832pk",
        "type" to type,
        "categories" to categories,
        "status" to status,
        "source" to "osm",
        "note" to "Behind the car park",
    )

    private fun document(id: String, data: Map<String, Any?>): DocumentSnapshot {
        val snapshot = mock(DocumentSnapshot::class.java)
        `when`(snapshot.id).thenReturn(id)
        `when`(snapshot.data).thenReturn(data)
        return snapshot
    }

    @Test fun parsesEveryFieldOfAWellFormedDocument() {
        val point = FirestoreRecyclePointRepository.recyclePointFromFields("osm_node_1", fields())

        assertNotNull(point)
        point!!
        assertEquals("osm_node_1", point.id)
        assertEquals("Sunway recycling centre", point.name)
        assertEquals(GeoCoordinate(3.0733, 101.6071), point.location)
        assertEquals(RecyclePointType.CENTRE, point.type)
        assertEquals(setOf(WasteCategory.PAPER, WasteCategory.METAL), point.acceptedCategories)
        assertEquals(RecyclePointStatus.APPROVED, point.status)
        assertEquals(RecyclePointSource.OSM, point.source)
        assertEquals("Behind the car park", point.note)
        assertNull(point.createdBy)
    }

    @Test fun integerCoordinatesFromTheConsoleStillParse() {
        val point = FirestoreRecyclePointRepository.recyclePointFromFields("p", fields(latitude = 3L, longitude = 101L))
        assertEquals(GeoCoordinate(3.0, 101.0), point?.location)
    }

    @Test fun unknownCategoryLabelsAreDroppedNotFatal() {
        val point = FirestoreRecyclePointRepository.recyclePointFromFields(
            "p",
            fields(categories = listOf("paper", "organic", 42)),
        )
        assertEquals(setOf(WasteCategory.PAPER), point?.acceptedCategories)
    }

    @Test fun aDocumentMissingWhatTheMapNeedsIsSkipped() {
        val broken = listOf(
            fields(name = null),
            fields(name = "  "),
            fields(latitude = null),
            fields(latitude = 91.0),
            fields(longitude = "101.6"),
            fields(type = "landfill"),
            fields(status = "rejected"),
        )
        broken.forEach { assertNull(it.toString(), FirestoreRecyclePointRepository.recyclePointFromFields("p", it)) }
    }

    @Test fun submissionFieldsAreExactlyTheKeysTheRulesAllow() {
        val point = FirestoreRecyclePointRepository.recyclePointFromFields("p", fields())!!.copy(
            source = RecyclePointSource.COMMUNITY,
            createdBy = "alice",
        )

        val written = FirestoreRecyclePointRepository.submissionFields(point)

        // firestore.rules: validRecyclePointSubmission's hasAll/hasOnly list.
        assertEquals(
            setOf(
                "name", "latitude", "longitude", "geohash", "type", "categories",
                "status", "source", "note", "created_by", "created_at",
            ),
            written.keys,
        )
        assertEquals("approved", written["status"])
        assertEquals("community", written["source"])
        assertEquals(listOf("metal", "paper"), written["categories"])
        assertEquals(FieldValue.serverTimestamp(), written["created_at"])
    }

    @Test fun geohashOfACoordinateHasThePrefixOfItsCell() {
        // w281rvz is Monash Malaysia's 7-character cell (about 150 m square).
        assertTrue(FirestoreRecyclePointRepository.geohashOf(campus).startsWith("w281rvz"))
        assertEquals(10, FirestoreRecyclePointRepository.geohashOf(campus).length)
    }

    @Test fun fetchNearbyMergesTheCellQueriesAndDropsWhatIsOutsideTheRadius() = runTest {
        val collection = mock(CollectionReference::class.java, RETURNS_SELF)
        `when`(firestore.collection("recycle_points")).thenReturn(collection)
        // Built before stubbing the snapshot: each document() call stubs a mock of its own.
        val rows = listOf(
            document("near", fields(latitude = 3.0733, longitude = 101.6071)), // ~1.3 km
            document("far", fields(latitude = 3.1579, longitude = 101.7123)), // ~16 km
            document("broken", fields(type = "landfill")),
        )
        val snapshot = mock(QuerySnapshot::class.java)
        `when`(snapshot.documents).thenReturn(rows)
        // Every geohash range returns the same rows: they must come back once.
        `when`(collection.get()).thenReturn(Tasks.forResult(snapshot))

        val found = repository.fetchNearby(campus, radiusMeters = 5_000.0)

        assertEquals(listOf("near"), found.map { it.id })
        verify(collection, org.mockito.Mockito.atLeastOnce()).whereEqualTo("status", "approved")
    }

    @Test fun firestoreErrorsBecomeRecyclePointFailures() = runTest {
        val collection = mock(CollectionReference::class.java, RETURNS_SELF)
        `when`(firestore.collection("recycle_points")).thenReturn(collection)
        val cases = listOf(
            FirebaseFirestoreException.Code.PERMISSION_DENIED to RecyclePointFailure.ACCESS_DENIED,
            FirebaseFirestoreException.Code.FAILED_PRECONDITION to RecyclePointFailure.CONFIGURATION,
            FirebaseFirestoreException.Code.UNAVAILABLE to RecyclePointFailure.NETWORK,
        )
        for ((code, expected) in cases) {
            // A mock, not a real instance: the constructor calls Android's TextUtils.
            val firestoreError = mock(FirebaseFirestoreException::class.java)
            `when`(firestoreError.code).thenReturn(code)
            `when`(firestoreError.message).thenReturn("test")
            `when`(collection.get()).thenReturn(Tasks.forException(firestoreError))
            try {
                repository.fetchNearby(campus, radiusMeters = 1_000.0)
                fail("expected $code to throw")
            } catch (error: RecyclePointException) {
                assertEquals(expected, error.failure)
            }
        }
    }

    @Test fun submitWritesAnApprovedCommunityPointAndReturnsIt() = runTest {
        val collection = mock(CollectionReference::class.java, RETURNS_SELF)
        `when`(firestore.collection("recycle_points")).thenReturn(collection)
        val newDocument = mock(DocumentReference::class.java)
        `when`(collection.document()).thenReturn(newDocument)
        `when`(newDocument.id).thenReturn("auto-id")
        `when`(newDocument.set(org.mockito.ArgumentMatchers.anyMap<String, Any?>())).thenReturn(Tasks.forResult(null))

        val point = repository.submit(
            userId = "alice",
            draft = RecyclePointDraft(
                name = "  Block B bins  ",
                location = campus,
                type = RecyclePointType.BIN,
                acceptedCategories = setOf(WasteCategory.GLASS),
                note = " lobby ",
            ),
        )

        assertEquals("auto-id", point.id)
        assertEquals("Block B bins", point.name)
        assertEquals("lobby", point.note)
        assertEquals(RecyclePointStatus.APPROVED, point.status)
        assertEquals("alice", point.createdBy)
        @Suppress("UNCHECKED_CAST")
        val captor = ArgumentCaptor.forClass(Map::class.java) as ArgumentCaptor<Map<String, Any?>>
        verify(newDocument).set(captor.capture())
        assertEquals("alice", captor.value["created_by"])
        assertEquals("Block B bins", captor.value["name"])
        assertEquals(listOf("glass"), captor.value["categories"])
        // What the rules require of a create: no client can file a hidden point.
        assertEquals("approved", captor.value["status"])
    }
}
