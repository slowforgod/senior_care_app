package carefull.data.engine

import carefull.contract.SyncEventCodec
import carefull.core.json.JsonValue
import carefull.core.json.StrictJson
import carefull.data.ApplySyncResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The app's [CareEngine.applyRemote] gives the relay's answer for every shared vector (contracts/mvp-v1/apply-vectors.json,
 * T1 §4.4/§4.5): tombstone gaps, fences, legacy v1.0 records and per-envelope deletes are decided alike on both sides.
 */
class ApplyVectorsTest {
    private fun statusOf(r: ApplySyncResult): String = when (r) {
        ApplySyncResult.Applied -> "applied"
        ApplySyncResult.DuplicateEvent -> "duplicate"
        ApplySyncResult.ConflictEventBody -> "conflict"
        ApplySyncResult.RejectedByTombstone -> "rejected_tombstone"
        ApplySyncResult.RejectedRevisionGap -> "rejected_gap"
        ApplySyncResult.RejectedStaleRevision -> "rejected_stale"
        is ApplySyncResult.ContractError -> "invalid"
    }

    @Test
    fun everySharedVectorGetsTheRelaysAnswer() {
        val cases = ((StrictJson.parse(ApplyVectorsJson.TEXT) as JsonValue.JObject).members.getValue("cases") as JsonValue.JArray).items
        assertTrue(cases.size >= 7)
        for (c in cases) {
            val m = (c as JsonValue.JObject).members
            val name = (m.getValue("name") as JsonValue.JString).value
            var state = CareState.Empty
            for ((i, step) in (m.getValue("steps") as JsonValue.JArray).items.withIndex()) {
                val s = (step as JsonValue.JObject).members
                val want = (s.getValue("status") as JsonValue.JString).value
                val got = try {
                    val t = CareEngine.applyRemote(state, SyncEventCodec.fromJson(s.getValue("event")))
                    state = t.state
                    statusOf(t.result)
                } catch (e: carefull.contract.ContractException) {
                    "invalid"
                }
                assertEquals(want, got, "$name, step ${i + 1}")
            }
            val after = m["after"] as? JsonValue.JObject ?: continue
            val records = (after.members.getValue("records") as JsonValue.JArray).items.map { (it as JsonValue.JString).value }
            val tombstones = (after.members.getValue("tombstones") as JsonValue.JObject).members.mapValues { (_, v) -> (v as JsonValue.JNumber).lexeme.toLong() }
            assertEquals(records, state.records.keys.sorted(), "$name: records left")
            assertEquals(tombstones, state.fences, "$name: tombstone fences")
        }
    }
}
