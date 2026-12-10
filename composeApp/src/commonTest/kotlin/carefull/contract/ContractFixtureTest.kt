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
        assertEquals(29, GeneratedContractFixtures.valid.size)
        assertEquals(70, GeneratedContractFixtures.invalid.size)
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

    /** v1.1 (pill-envelope T1 §4.1): the event's own version is in the body; schedule_id is lowercased. Same strings as relay. */
    @Test
    fun v11CanonicalBodyAndFingerprintMatchIndependentGoldens() {
        // Computed independently with Python (json sort_keys + hashlib) from the fixture files.
        val goldens = mapOf(
            "19-v11-alarm-after-meal-immediate.json" to ("3234e3f7301974c67f76b43de88d486d9ada972ed10c63af06a1943240135843" to
                "{\"occurred_at\":\"1796803200.000000000\",\"operation\":\"upsert\",\"payload\":{\"alarm_type\":\"after_meal\",\"meal_slot\":\"breakfast\",\"offset_minutes\":0,\"schedule_id\":\"33333333-3333-4333-8333-333333333333\",\"time_zone\":\"Asia/Seoul\",\"type\":\"alarm_setting\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":1,\"schema_version\":\"1.1\"}"),
            "22-v11-period-envelope.json" to ("0d7215c12cc24378bd0c22f79619baeb8ee96a3e11ef701584f1372b98118d3f" to
                "{\"occurred_at\":\"1796803200.000000000\",\"operation\":\"upsert\",\"payload\":{\"end_date\":\"2026-12-15\",\"envelope_no\":2,\"schedule_id\":\"33333333-3333-4333-8333-333333333333\",\"start_date\":\"2026-12-09\",\"time_zone\":\"Asia/Seoul\",\"type\":\"medication_period\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":1,\"schema_version\":\"1.1\"}"),
            "25-v11-result-responded-taken.json" to ("47554dd88dd72e5c24702f53f168188955f9aaebecd2cbba76f4305ea23ce51e" to
                "{\"occurred_at\":\"1796803200.000000000\",\"operation\":\"upsert\",\"payload\":{\"schedule_id\":\"33333333-3333-4333-8333-333333333333\",\"scheduled_at\":\"1796859000.000000000\",\"system_status\":\"responded\",\"type\":\"medication_result\",\"user_result\":\"taken\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":2,\"schema_version\":\"1.1\"}"),
            "26-v11-envelope-counter.json" to ("886132b5ff8c16591a2be3dc0e70eabe5b5a7b00ce3e3f0e0349c4fac73fb96b" to
                "{\"occurred_at\":\"1796803200.000000000\",\"operation\":\"upsert\",\"payload\":{\"last_number\":3,\"type\":\"envelope_counter\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":1,\"schema_version\":\"1.1\"}"),
            "27-v11-delete-tombstone.json" to ("f8dc8d6fa5aa2a50e0427de6862f752f1dae40ab301758ed334b8762ee48c00c" to
                "{\"occurred_at\":\"1796803200.000000000\",\"operation\":\"delete_tombstone\",\"payload\":null,\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":4,\"schema_version\":\"1.1\"}"),
            "29-v11-schedule-id-uppercase.json" to ("87376bca58005a569c0e388d738d77322504fac407637d087c99af0864f9a868" to
                "{\"occurred_at\":\"1796803200.000000000\",\"operation\":\"upsert\",\"payload\":{\"alarm_type\":\"before_meal\",\"meal_slot\":\"lunch\",\"offset_minutes\":30,\"schedule_id\":\"aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa\",\"time_zone\":\"Asia/Seoul\",\"type\":\"alarm_setting\"},\"record_id\":\"22222222-2222-4222-8222-222222222222\",\"revision\":1,\"schema_version\":\"1.1\"}"),
        )
        for ((name, expected) in goldens) {
            val event = SyncEventCodec.decode(GeneratedContractFixtures.valid.getValue(name))
            assertEquals(SchemaVersion.V1_1, event.schemaVersion, name)
            assertEquals(expected.second, SyncEventCanonical.body(event), name)
            assertEquals(expected.first, SyncEventCanonical.fingerprint(event), name)
        }
    }

    @Test
    fun v10FixturesKeepTheirVersionAndBelongToTheLegacyEnvelope() {
        for ((name, text) in GeneratedContractFixtures.valid) {
            val event = SyncEventCodec.decode(text)
            if (name.contains("-v11-")) continue
            assertEquals(SchemaVersion.V1_0, event.schemaVersion, name)
            when (val p = event.payload) {
                is SyncPayload.MealTime, null -> assertEquals(null, p?.effectiveScheduleId, name)
                else -> assertEquals(LEGACY_SCHEDULE_ID, p.effectiveScheduleId, name)
            }
        }
        val v11 = SyncEventCodec.decode(GeneratedContractFixtures.valid.getValue("29-v11-schedule-id-uppercase.json"))
        assertEquals("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa", v11.payload!!.effectiveScheduleId)
        val counter = SyncEventCodec.decode(GeneratedContractFixtures.valid.getValue("26-v11-envelope-counter.json"))
        assertEquals(null, counter.payload!!.effectiveScheduleId)
    }

    /** AC-22: whatever a payload holds, its encoded keys stay inside the allowlist (scripts/verify-contracts.py PAYLOAD_FIELDS). */
    @Test
    fun encodedPayloadKeysStayInsideTheAc22Allowlist() {
        val allowed = setOf(
            "type", "meal_slot", "local_time", "time_zone", "alarm_type", "offset_minutes", "schedule_id", "envelope_no",
            "start_date", "end_date", "scheduled_at", "system_status", "user_result", "last_number",
        )
        for ((name, text) in GeneratedContractFixtures.valid) {
            val json = SyncEventCodec.toJson(SyncEventCodec.decode(text)) as JsonValue.JObject
            val payload = json.members.getValue("payload") as? JsonValue.JObject ?: continue
            assertTrue(allowed.containsAll(payload.members.keys), "$name: ${payload.members.keys - allowed}")
        }
    }

    @Test
    fun versionRulesHoldForDirectConstruction() {
        val ts = WireTimestamp.parse("t", "2026-12-09T08:00:00Z")
        val id = "11111111-1111-4111-8111-111111111111"
        val sid = "33333333-3333-4333-8333-333333333333"
        fun v11(p: SyncPayload) = SyncEvent(id, id, 1, Operation.Upsert, ts, p, SchemaVersion.V1_1)
        fun v10(p: SyncPayload) = SyncEvent(id, id, 1, Operation.Upsert, ts, p)
        // v1.1 needs the envelope fields
        assertFailsWith<ContractException> { v11(SyncPayload.AlarmFixed("21:00", "Asia/Seoul")) }
        assertFailsWith<ContractException> { v11(SyncPayload.MedicationPeriod("2026-12-09", null, "Asia/Seoul", sid)) }
        assertNotNull(v11(SyncPayload.MedicationPeriod("2026-12-09", null, "Asia/Seoul", sid, 1)))
        assertNotNull(v11(SyncPayload.AlarmRelative(AlarmType.AfterMeal, MealSlot.Breakfast, 0, "Asia/Seoul", sid)))
        assertNotNull(v11(SyncPayload.AlarmRelative(AlarmType.BeforeMeal, MealSlot.Bedtime, 30, "Asia/Seoul", sid)))
        assertNotNull(v11(SyncPayload.MealTime(MealSlot.Bedtime, "22:00", "Asia/Seoul")))
        // offset 0 only after a meal, bedtime only before
        assertFailsWith<ContractException> { SyncPayload.AlarmRelative(AlarmType.BeforeMeal, MealSlot.Breakfast, 0, "Asia/Seoul", sid) }
        assertFailsWith<ContractException> { SyncPayload.AlarmRelative(AlarmType.AfterMeal, MealSlot.Bedtime, 30, "Asia/Seoul", sid) }
        assertFailsWith<ContractException> { SyncPayload.AlarmRelative(AlarmType.AfterMeal, MealSlot.Lunch, -1, "Asia/Seoul", sid) }
        assertFailsWith<ContractException> { SyncPayload.AlarmFixed("21:00", "Asia/Seoul", "envelope-1") }
        assertFailsWith<ContractException> { SyncPayload.MedicationPeriod("2026-12-09", null, "Asia/Seoul", sid, MAX_ENVELOPE_NO + 1) }
        assertFailsWith<ContractException> { SyncPayload.EnvelopeCounter(0) }
        // v1.0 keeps its old rules
        assertFailsWith<ContractException> { v10(SyncPayload.AlarmRelative(AlarmType.AfterMeal, MealSlot.Breakfast, 0, "Asia/Seoul")) }
        assertFailsWith<ContractException> { v10(SyncPayload.MealTime(MealSlot.Bedtime, "22:00", "Asia/Seoul")) }
        assertFailsWith<ContractException> { v10(SyncPayload.AlarmFixed("21:00", "Asia/Seoul", sid)) }
        assertFailsWith<ContractException> { v10(SyncPayload.EnvelopeCounter(1)) }
        assertNotNull(v10(SyncPayload.AlarmRelative(AlarmType.AfterMeal, MealSlot.Breakfast, 30, "Asia/Seoul")))
        // round trip of a directly built v1.1 event
        val e = v11(SyncPayload.MedicationResult(ts, SystemStatus.Responded, UserResult.Taken, sid))
        assertEquals(e, SyncEventCodec.decode(SyncEventCodec.encode(e)))
    }
}
