package carefull.contract

import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.fixtures.GeneratedContractFixtures
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ContractFixtureTest {
    @Test
    fun fixtureSetsAreNotEmpty() {
        assertEquals(16, GeneratedContractFixtures.valid.size)
        assertEquals(50, GeneratedContractFixtures.invalid.size)
    }

    @Test
    fun validFixturesRoundTripToTheSameJson() {
        for ((name, text) in GeneratedContractFixtures.valid) {
            val event = SyncEventCodec.decode(text)
            val reencoded = StrictJson.parse(SyncEventCodec.encode(event))
            assertEquals(StrictJson.parse(text), reencoded, "round-trip mismatch: $name")
        }
    }

    @Test
    fun invalidFixturesAreRejectedWithContractException() {
        for ((name, text) in GeneratedContractFixtures.invalid) {
            assertFailsWith<ContractException>("accepted invalid fixture: $name") { SyncEventCodec.decode(text) }
        }
    }

    @Test
    fun explicitNullIsDistinctFromAbsentUserResult() {
        val scheduled = GeneratedContractFixtures.valid.getValue("06-medication-scheduled.json")
        val event = SyncEventCodec.decode(scheduled)
        val json = SyncEventCodec.toJson(event) as JsonValue.JObject
        val payload = json.members.getValue("payload") as JsonValue.JObject
        assertTrue("user_result" !in payload.members)
    }

    @Test
    fun timestampTextIsPreservedOnEncode() {
        val event = SyncEventCodec.decode(GeneratedContractFixtures.valid.getValue("13-timestamp-offset-fraction.json"))
        assertEquals("2026-10-07T08:00:00.5+09:00", event.occurredAt.raw)
        assertTrue(SyncEventCodec.encode(event).contains("2026-10-07T07:30:00.123456789+09:00"))
    }

    @Test
    fun canonicalBodyAndFingerprintMatchIndependentGoldens() {
        // Expected values were computed independently with Python (json sort_keys + hashlib), not by this code.
        val goldens = mapOf(
            "01-meal-time-breakfast.json" to ("8cb7a4d04e408d2a83a9da1223b5047014a72e2f92e663d80569bed330d8d056" to
                "{\"occurred_at\":\"1791360000.000000000\",\"operation\":\"upsert\",\"payload\":{\"local_time\":\"08:00\",\"meal_slot\":\"breakfast\",\"time_zone\":\"Asia/Seoul\",\"type\":\"meal_time\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":1,\"schema_version\":\"1.0\"}"),
            "07-medication-responded-taken.json" to ("16dc8eca8130a6730d3b4a9e5e3cefc98e1a71718a164cab443eb04d0dd85bc8" to
                "{\"occurred_at\":\"1791360000.000000000\",\"operation\":\"upsert\",\"payload\":{\"scheduled_at\":\"1791325800.000000000\",\"system_status\":\"responded\",\"type\":\"medication_result\",\"user_result\":\"taken\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":2,\"schema_version\":\"1.0\"}"),
            "12-delete-tombstone.json" to ("8cb0d7b34cbe948e6e2d7b0d828fe78bb5b11597c4d5d946b23a7f864123eb53" to
                "{\"occurred_at\":\"1791360000.000000000\",\"operation\":\"delete_tombstone\",\"payload\":null,\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":3,\"schema_version\":\"1.0\"}"),
            "13-timestamp-offset-fraction.json" to ("ff99c55f316f20513cdae3143e80dc6dd699ab312affaff76a8dfd6da57b8174" to
                "{\"occurred_at\":\"1791327600.500000000\",\"operation\":\"upsert\",\"payload\":{\"scheduled_at\":\"1791325800.123456789\",\"system_status\":\"scheduled\",\"type\":\"medication_result\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":1,\"schema_version\":\"1.0\"}"),
        )
        for ((name, expected) in goldens) {
            val event = SyncEventCodec.decode(GeneratedContractFixtures.valid.getValue(name))
            assertEquals(expected.second, SyncEventCanonical.body(event), name)
            assertEquals(expected.first, SyncEventCanonical.fingerprint(event), name)
        }
    }

    /** The same string relay/test/cloud-history.test.ts pins for the relay's canonicalBody (cloud-history parity). */
    @Test
    fun canonicalBodyMatchesTheRelayVector() {
        val event = SyncEventCodec.decode(GeneratedContractFixtures.valid.getValue("13-timestamp-offset-fraction.json"))
        assertEquals(
            "{\"occurred_at\":\"1791327600.500000000\",\"operation\":\"upsert\",\"payload\":{\"scheduled_at\":\"1791325800.123456789\"," +
                "\"system_status\":\"scheduled\",\"type\":\"medication_result\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":1,\"schema_version\":\"1.0\"}",
            SyncEventCanonical.body(event),
        )
    }

    @Test
    fun fingerprintIgnoresEventIdKeyOrderAndWhitespaceButNotMeaning() {
        val base = GeneratedContractFixtures.valid.getValue("01-meal-time-breakfast.json")
        val a = SyncEventCodec.decode(base)
        val reordered = SyncEventCodec.decode(
            "{ \"payload\": {\"time_zone\":\"Asia/Seoul\",\"local_time\":\"08:00\",\"meal_slot\":\"breakfast\",\"type\":\"meal_time\"}," +
                "\"revision\":1,\"operation\":\"upsert\",\"occurred_at\":\"2026-10-07T08:00:00Z\"," +
                "\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"event_id\":\"33333333-3333-4333-8333-333333333333\",\"schema_version\":\"1.0\"}",
        )
        assertEquals(SyncEventCanonical.fingerprint(a), SyncEventCanonical.fingerprint(reordered))
        val changed = SyncEventCodec.decode(base.replace("08:00\"", "08:30\""))
        assertTrue(SyncEventCanonical.fingerprint(a) != SyncEventCanonical.fingerprint(changed))
    }

    @Test
    fun directConstructionRunsTheSameInvariants() {
        val ts = WireTimestamp.parse("t", "2026-10-07T08:00:00Z")
        val id = "11111111-1111-4111-8111-111111111111"
        assertFailsWith<ContractException> {
            SyncEvent(id, id, 1, Operation.Upsert, ts, SyncPayload.MedicationResult(ts, SystemStatus.Responded, null))
        }
        assertFailsWith<ContractException> {
            SyncEvent(id, id, 1, Operation.Upsert, ts, SyncPayload.MedicationResult(ts, SystemStatus.Scheduled, UserResult.Taken))
        }
        assertFailsWith<ContractException> { SyncEvent(id, id, 0, Operation.DeleteTombstone, ts, null) }
        assertFailsWith<ContractException> { SyncEvent("uuid", id, 1, Operation.DeleteTombstone, ts, null) }
        assertNotNull(SyncEvent(id, id, 1, Operation.DeleteTombstone, ts, null))
    }
}
