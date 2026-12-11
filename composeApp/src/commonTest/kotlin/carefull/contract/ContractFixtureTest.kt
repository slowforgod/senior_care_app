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
        assertEquals(22, GeneratedContractFixtures.valid.size)
        assertEquals(61, GeneratedContractFixtures.invalid.size)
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
            // multi-schedule (2026-12-11) C2: the three schedule vectors, also computed independently with Python.
            "17-medication-period-schedule.json" to ("80ba457716dfed251e8c9224ee5e7e566cdaa675b94de03edf8f23072bcb5f92" to
                "{\"occurred_at\":\"1791360000.000000000\",\"operation\":\"upsert\",\"payload\":{\"end_date\":\"2026-12-15\",\"schedule_id\":\"5c1d0a2e-7b3f-4c9a-8e21-0f6d4b8a9c10\",\"schedule_no\":2,\"start_date\":\"2026-12-11\",\"time_zone\":\"Asia/Seoul\",\"type\":\"medication_period\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":1,\"schema_version\":\"1.0\"}"),
            "18-alarm-fixed-schedule.json" to ("34788f422975b532f2eae20c47476214aa68ea5ffac4303741164760accd8659" to
                "{\"occurred_at\":\"1791360000.000000000\",\"operation\":\"upsert\",\"payload\":{\"alarm_type\":\"fixed_time\",\"local_time\":\"08:00\",\"schedule_id\":\"5c1d0a2e-7b3f-4c9a-8e21-0f6d4b8a9c10\",\"time_zone\":\"Asia/Seoul\",\"type\":\"alarm_setting\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":1,\"schema_version\":\"1.0\"}"),
            "19-medication-responded-schedule.json" to ("c1498c2dc4bd7aa8a05cd6af542ecf5c324fafecb158176d90e7fcf948c2ecf5" to
                "{\"occurred_at\":\"1791360000.000000000\",\"operation\":\"upsert\",\"payload\":{\"schedule_id\":\"5c1d0a2e-7b3f-4c9a-8e21-0f6d4b8a9c10\",\"scheduled_at\":\"1797030000.000000000\",\"system_status\":\"responded\",\"type\":\"medication_result\",\"user_result\":\"taken\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":2,\"schema_version\":\"1.0\"}"),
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

    /** C3: an event without the schedule fields keeps exactly the canonical body it had before the fields existed. */
    @Test
    fun eventsWithoutScheduleFieldsKeepTheirCanonicalBody() {
        val withSchedule = SyncEventCodec.decode(GeneratedContractFixtures.valid.getValue("17-medication-period-schedule.json"))
        val period = withSchedule.payload as SyncPayload.MedicationPeriod
        val plain = withSchedule.copy(payload = period.copy(scheduleId = null, scheduleNo = null))
        assertEquals(
            "{\"occurred_at\":\"1791360000.000000000\",\"operation\":\"upsert\",\"payload\":{\"end_date\":\"2026-12-15\",\"start_date\":\"2026-12-11\"," +
                "\"time_zone\":\"Asia/Seoul\",\"type\":\"medication_period\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":1,\"schema_version\":\"1.0\"}",
            SyncEventCanonical.body(plain),
        )
        val encoded = SyncEventCodec.encode(plain)
        assertTrue("schedule" !in encoded, "absent fields are not written")
        // every pre-existing fixture still decodes without a schedule id
        for ((name, text) in GeneratedContractFixtures.valid.filterKeys { it.substring(0, 2).toInt() <= 16 }) {
            val p = SyncEventCodec.decode(text).payload
            val id = when (p) {
                is SyncPayload.MedicationPeriod -> p.scheduleId
                is SyncPayload.AlarmFixed -> p.scheduleId
                is SyncPayload.AlarmRelative -> p.scheduleId
                is SyncPayload.MedicationResult -> p.scheduleId
                else -> null
            }
            assertEquals(null, id, name)
        }
    }

    @Test
    fun scheduleFieldsAreCheckedOnDirectConstruction() {
        val sid = "5c1d0a2e-7b3f-4c9a-8e21-0f6d4b8a9c10"
        assertFailsWith<ContractException> { SyncPayload.MedicationPeriod("2026-12-11", null, "Asia/Seoul", sid, null) }
        assertFailsWith<ContractException> { SyncPayload.MedicationPeriod("2026-12-11", null, "Asia/Seoul", null, 1) }
        assertFailsWith<ContractException> { SyncPayload.MedicationPeriod("2026-12-11", null, "Asia/Seoul", sid, 0) }
        assertFailsWith<ContractException> { SyncPayload.MedicationPeriod("2026-12-11", null, "Asia/Seoul", sid, 1000) }
        assertFailsWith<ContractException> { SyncPayload.AlarmFixed("08:00", "Asia/Seoul", sid.uppercase()) }
        assertFailsWith<ContractException> { SyncPayload.AlarmFixed("08:00", "Asia/Seoul", "schedule-2") }
        assertNotNull(SyncPayload.MedicationPeriod("2026-12-11", null, "Asia/Seoul", sid, 999))
    }
}
