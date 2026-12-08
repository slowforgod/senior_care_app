package carefull.data.sql

import carefull.checkin.CheckinDayState
import carefull.checkin.CheckinSettings
import carefull.checkin.CheckinSlot
import carefull.checkin.CheckinSlotSetting
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus

/**
 * Schema v6 (2026-12-07, check-in): the device-only check-in tables and the two nullable `qa_turn` columns that tell
 * a check-in exchange from an ordinary question (docs/checkin-plan.md §2, §4).
 * - `checkin_setting`: one row per slot (`morning`, `night`): on/off and the time as minutes after midnight. Written
 *   together; no row means the user never changed the settings.
 * - `checkin_day`: per Asia/Seoul day and slot, `answered` or `skipped`. One row per slot and day, the first write wins;
 *   rows older than [KEEP_DAYS] days are dropped on the next write.
 * - `qa_turn.origin` / `qa_turn.prompt`: `checkin_morning` / `checkin_night` and the question the app asked (null otherwise).
 * None of it is part of [carefull.data.engine.CareState], and none of it reaches the sync outbox.
 */
internal object SqlCheckinCodec {
    const val KEEP_DAYS = 30

    val ALTER_V6 = listOf(
        "ALTER TABLE qa_turn ADD COLUMN origin TEXT",
        "ALTER TABLE qa_turn ADD COLUMN prompt TEXT",
    )

    /** The `qa_turn` columns of a v6 store, in table order. */
    val QA_TURN_V6_EXTRA = listOf("origin", "prompt")

    val EXPECTED_COLUMNS_V6: Map<String, List<String>> = mapOf(
        "checkin_setting" to listOf("slot", "enabled", "minute_of_day"),
        "checkin_day" to listOf("local_date", "slot", "state"),
    )

    val CREATE_V6 = ALTER_V6 + listOf(
        "CREATE TABLE checkin_setting(slot TEXT PRIMARY KEY, enabled INTEGER NOT NULL, minute_of_day INTEGER NOT NULL)",
        "CREATE TABLE checkin_day(local_date TEXT NOT NULL, slot TEXT NOT NULL, state TEXT NOT NULL, PRIMARY KEY(local_date, slot))",
    )

    /**
     * Part of "delete all data" (and so of withdrawal): the answered/skipped days go, and the settings are replaced by
     * the default times with both slots OFF. Deleting the rows would make the next start look like a first consented
     * start and write the defaults ON again (docs/checkin-plan.md §11); a user who turned the check-in off, or who wiped
     * everything, must turn it on again by choice.
     */
    val WIPE = listOf(
        "DELETE FROM checkin_setting",
        "DELETE FROM checkin_day",
        "INSERT INTO checkin_setting(slot, enabled, minute_of_day) VALUES ('morning', 0, 480)",
        "INSERT INTO checkin_setting(slot, enabled, minute_of_day) VALUES ('night', 0, 1260)",
    )

    /** Null when nothing was saved, or when the rows are not a complete, valid pair (the defaults apply then). */
    fun settings(session: SqlSession): CheckinSettings? {
        val rows = session.query("SELECT slot, enabled, minute_of_day FROM checkin_setting") { c ->
            buildMap { while (c.next()) put(c.text("slot"), c.integer("enabled") to c.integer("minute_of_day")) }
        }
        fun slot(s: CheckinSlot): CheckinSlotSetting? {
            val (enabled, minute) = rows[s.wire] ?: return null
            if ((enabled != 0L && enabled != 1L) || minute !in 0L..1439L) return null
            return CheckinSlotSetting(enabled == 1L, LocalTime((minute / 60).toInt(), (minute % 60).toInt()))
        }
        val morning = slot(CheckinSlot.MORNING) ?: return null
        val night = slot(CheckinSlot.NIGHT) ?: return null
        return CheckinSettings(morning, night).takeIf { it.valid() }
    }

    fun saveSettings(session: SqlSession, settings: CheckinSettings) {
        require(settings.valid()) { "checkin settings" }
        session.execute("DELETE FROM checkin_setting")
        for (slot in CheckinSlot.entries) {
            val s = settings.slot(slot)
            check(
                session.execute(
                    "INSERT INTO checkin_setting(slot, enabled, minute_of_day) VALUES (?, ?, ?)",
                    listOf(slot.wire, if (s.enabled) 1L else 0L, (s.time.hour * 60 + s.time.minute).toLong()),
                ) == 1,
            )
        }
    }

    fun dayState(session: SqlSession, date: LocalDate, slot: CheckinSlot): CheckinDayState =
        session.query("SELECT state FROM checkin_day WHERE local_date = ? AND slot = ?", listOf(date.toString(), slot.wire)) { c ->
            if (c.next()) runCatching { CheckinDayState.fromWire(c.text("state")) }.getOrDefault(CheckinDayState.None) else CheckinDayState.None
        }

    /** True when this call wrote the row (the first write for the slot and day wins). */
    fun markDay(session: SqlSession, date: LocalDate, slot: CheckinSlot, state: CheckinDayState): Boolean {
        require(state != CheckinDayState.None) { "checkin state" }
        val written = session.execute(
            "INSERT OR IGNORE INTO checkin_day(local_date, slot, state) VALUES (?, ?, ?)",
            listOf(date.toString(), slot.wire, state.wire),
        ) == 1
        session.execute("DELETE FROM checkin_day WHERE local_date < ?", listOf(date.minus(DatePeriod(days = KEEP_DAYS)).toString()))
        return written
    }
}
