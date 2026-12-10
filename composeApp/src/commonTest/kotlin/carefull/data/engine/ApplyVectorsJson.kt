package carefull.data.engine

// GENERATED from contracts/mvp-v1/apply-vectors.json (sha256 6615d5aaac568b64…) for the Kotlin tests; do not edit.
// Regenerate when the vectors change: the relay runs the same file (relay/test), so both sides answer alike.

internal object ApplyVectorsJson {
    const val SOURCE_SHA256_PREFIX = "6615d5aaac568b64"
    val TEXT: String =
        """{"description":"Shared apply vectors (pill-envelope design T1 §4.4/§4.5). Each case starts from an empty account; steps are sent one by one in order. """ +
        """`status` is the relay answer (relay/src/sync.ts applyEvent) and the app's CareEngine.applyRemote result under the same rule. `after`: record ids left """ +
        """(sorted) and tombstone fences, as GET /v1/sync/records?schema=1.1 returns them.","cases":[{"name":"tombstone that skips dropped upserts is applied (fe""" +
        """nce = its revision)","steps":[{"event":{"schema_version":"1.0","event_id":"00000001-0000-4000-8000-000000000000","record_id":"00000001-1111-4111-8111-""" +
        """111111111111","revision":1,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"medication_period","start_date":"2026-12-""" +
        """02","end_date":"2026-12-15","time_zone":"Asia/Seoul"}},"status":"applied"},{"event":{"schema_version":"1.1","event_id":"00000002-0000-4000-8000-000000""" +
        """000000","record_id":"00000001-1111-4111-8111-111111111111","revision":4,"operation":"delete_tombstone","occurred_at":"2026-12-09T09:00:00+09:00","payl""" +
        """oad":null},"status":"applied"},{"event":{"schema_version":"1.0","event_id":"00000003-0000-4000-8000-000000000000","record_id":"00000001-1111-4111-8111""" +
        """-111111111111","revision":2,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"medication_period","start_date":"2026-12""" +
        """-02","end_date":"2026-12-15","time_zone":"Asia/Seoul"}},"status":"rejected_tombstone"},{"event":{"schema_version":"1.1","event_id":"00000004-0000-4000""" +
        """-8000-000000000000","record_id":"00000001-1111-4111-8111-111111111111","revision":5,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","pa""" +
        """yload":{"type":"medication_period","schedule_id":"00000000-0000-4000-8000-000000000001","envelope_no":1,"start_date":"2026-12-09","end_date":"2026-12-""" +
        """15","time_zone":"Asia/Seoul"}},"status":"rejected_tombstone"}],"after":{"records":[],"tombstones":{"00000001-1111-4111-8111-111111111111":4}}},{"name"""" +
        """:"tombstone of a record the server never had leaves a fence","steps":[{"event":{"schema_version":"1.1","event_id":"00000001-0000-4000-8000-00000000000""" +
        """0","record_id":"00000002-1111-4111-8111-111111111111","revision":3,"operation":"delete_tombstone","occurred_at":"2026-12-09T09:00:00+09:00","payload":""" +
        """null},"status":"applied"},{"event":{"schema_version":"1.1","event_id":"00000002-0000-4000-8000-000000000000","record_id":"00000002-1111-4111-8111-1111""" +
        """11111111","revision":1,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"alarm_setting","schedule_id":"aaaaaaaa-0000-4""" +
        """000-8000-00000000000a","alarm_type":"after_meal","meal_slot":"breakfast","offset_minutes":30,"time_zone":"Asia/Seoul"}},"status":"rejected_tombstone"}""" +
        """],"after":{"records":[],"tombstones":{"00000002-1111-4111-8111-111111111111":3}}},{"name":"an upsert still has to be the next revision","steps":[{"eve""" +
        """nt":{"schema_version":"1.1","event_id":"00000001-0000-4000-8000-000000000000","record_id":"00000003-1111-4111-8111-111111111111","revision":1,"operati""" +
        """on":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"alarm_setting","schedule_id":"aaaaaaaa-0000-4000-8000-00000000000a","alarm_t""" +
        """ype":"after_meal","meal_slot":"breakfast","offset_minutes":30,"time_zone":"Asia/Seoul"}},"status":"applied"},{"event":{"schema_version":"1.1","event_i""" +
        """d":"00000002-0000-4000-8000-000000000000","record_id":"00000003-1111-4111-8111-111111111111","revision":3,"operation":"upsert","occurred_at":"2026-12-""" +
        """09T09:00:00+09:00","payload":{"type":"alarm_setting","schedule_id":"aaaaaaaa-0000-4000-8000-00000000000a","alarm_type":"after_meal","meal_slot":"break""" +
        """fast","offset_minutes":30,"time_zone":"Asia/Seoul"}},"status":"rejected_gap"},{"event":{"schema_version":"1.1","event_id":"00000003-0000-4000-8000-000""" +
        """000000000","record_id":"00000003-1111-4111-8111-111111111111","revision":1,"operation":"delete_tombstone","occurred_at":"2026-12-09T09:00:00+09:00","p""" +
        """ayload":null},"status":"rejected_stale"}]},{"name":"fenced record: stale, next and skipping tombstones keep the old answers","steps":[{"event":{"schem""" +
        """a_version":"1.1","event_id":"00000001-0000-4000-8000-000000000000","record_id":"00000004-1111-4111-8111-111111111111","revision":1,"operation":"upsert""" +
        """","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"alarm_setting","schedule_id":"aaaaaaaa-0000-4000-8000-00000000000a","alarm_type":"after""" +
        """_meal","meal_slot":"breakfast","offset_minutes":30,"time_zone":"Asia/Seoul"}},"status":"applied"},{"event":{"schema_version":"1.1","event_id":"0000000""" +
        """2-0000-4000-8000-000000000000","record_id":"00000004-1111-4111-8111-111111111111","revision":2,"operation":"delete_tombstone","occurred_at":"2026-12-0""" +
        """9T09:00:00+09:00","payload":null},"status":"applied"},{"event":{"schema_version":"1.1","event_id":"00000003-0000-4000-8000-000000000000","record_id":"""" +
        """00000004-1111-4111-8111-111111111111","revision":2,"operation":"delete_tombstone","occurred_at":"2026-12-09T09:00:00+09:00","payload":null},"status":"""" +
        """rejected_stale"},{"event":{"schema_version":"1.1","event_id":"00000004-0000-4000-8000-000000000000","record_id":"00000004-1111-4111-8111-111111111111"""" +
        ""","revision":3,"operation":"delete_tombstone","occurred_at":"2026-12-09T09:00:00+09:00","payload":null},"status":"rejected_tombstone"},{"event":{"schem""" +
        """a_version":"1.1","event_id":"00000005-0000-4000-8000-000000000000","record_id":"00000004-1111-4111-8111-111111111111","revision":5,"operation":"delete""" +
        """_tombstone","occurred_at":"2026-12-09T09:00:00+09:00","payload":null},"status":"rejected_gap"}]},{"name":"legacy v1.0 record is updated as v1.1 of the""" +
        """ legacy envelope and back","steps":[{"event":{"schema_version":"1.0","event_id":"00000001-0000-4000-8000-000000000000","record_id":"00000005-1111-4111""" +
        """-8111-111111111111","revision":1,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"alarm_setting","alarm_type":"after_""" +
        """meal","meal_slot":"breakfast","offset_minutes":30,"time_zone":"Asia/Seoul"}},"status":"applied"},{"event":{"schema_version":"1.1","event_id":"00000002""" +
        """-0000-4000-8000-000000000000","record_id":"00000005-1111-4111-8111-111111111111","revision":2,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+""" +
        """09:00","payload":{"type":"alarm_setting","schedule_id":"00000000-0000-4000-8000-000000000001","alarm_type":"after_meal","meal_slot":"breakfast","offse""" +
        """t_minutes":30,"time_zone":"Asia/Seoul"}},"status":"applied"},{"event":{"schema_version":"1.0","event_id":"00000003-0000-4000-8000-000000000000","recor""" +
        """d_id":"00000005-1111-4111-8111-111111111111","revision":3,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"alarm_sett""" +
        """ing","alarm_type":"after_meal","meal_slot":"breakfast","offset_minutes":30,"time_zone":"Asia/Seoul"}},"status":"applied"}],"after":{"records":["000000""" +
        """05-1111-4111-8111-111111111111"],"tombstones":{}}},{"name":"per-envelope delete: results, alarms, then the period; the other envelope and person-level""" +
        """ records stay","steps":[{"event":{"schema_version":"1.1","event_id":"00000001-0000-4000-8000-000000000000","record_id":"00000010-1111-4111-8111-111111""" +
        """111111","revision":1,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"medication_period","schedule_id":"aaaaaaaa-0000""" +
        """-4000-8000-00000000000a","envelope_no":1,"start_date":"2026-12-09","end_date":"2026-12-15","time_zone":"Asia/Seoul"}},"status":"applied"},{"event":{"s""" +
        """chema_version":"1.1","event_id":"00000002-0000-4000-8000-000000000000","record_id":"00000011-1111-4111-8111-111111111111","revision":1,"operation":"up""" +
        """sert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"alarm_setting","schedule_id":"aaaaaaaa-0000-4000-8000-00000000000a","alarm_type":"a""" +
        """fter_meal","meal_slot":"breakfast","offset_minutes":30,"time_zone":"Asia/Seoul"}},"status":"applied"},{"event":{"schema_version":"1.1","event_id":"000""" +
        """00003-0000-4000-8000-000000000000","record_id":"00000012-1111-4111-8111-111111111111","revision":1,"operation":"upsert","occurred_at":"2026-12-09T09:0""" +
        """0:00+09:00","payload":{"type":"medication_result","schedule_id":"aaaaaaaa-0000-4000-8000-00000000000a","scheduled_at":"2026-12-09T08:30:00+09:00","sys""" +
        """tem_status":"responded","user_result":"taken"}},"status":"applied"},{"event":{"schema_version":"1.1","event_id":"00000004-0000-4000-8000-000000000000"""" +
        ""","record_id":"00000020-1111-4111-8111-111111111111","revision":1,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"med""" +
        """ication_period","schedule_id":"bbbbbbbb-0000-4000-8000-00000000000b","envelope_no":2,"start_date":"2026-12-09","end_date":"2026-12-15","time_zone":"As""" +
        """ia/Seoul"}},"status":"applied"},{"event":{"schema_version":"1.1","event_id":"00000005-0000-4000-8000-000000000000","record_id":"00000021-1111-4111-811""" +
        """1-111111111111","revision":1,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"alarm_setting","schedule_id":"bbbbbbbb-""" +
        """0000-4000-8000-00000000000b","alarm_type":"after_meal","meal_slot":"breakfast","offset_minutes":30,"time_zone":"Asia/Seoul"}},"status":"applied"},{"ev""" +
        """ent":{"schema_version":"1.1","event_id":"00000006-0000-4000-8000-000000000000","record_id":"00000030-1111-4111-8111-111111111111","revision":1,"operat""" +
        """ion":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"meal_time","meal_slot":"bedtime","local_time":"22:00","time_zone":"Asia/Seo""" +
        """ul"}},"status":"applied"},{"event":{"schema_version":"1.1","event_id":"00000007-0000-4000-8000-000000000000","record_id":"00000040-1111-4111-8111-1111""" +
        """11111111","revision":1,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"envelope_counter","last_number":2}},"status":""" +
        """"applied"},{"event":{"schema_version":"1.1","event_id":"00000008-0000-4000-8000-000000000000","record_id":"00000012-1111-4111-8111-111111111111","revi""" +
        """sion":2,"operation":"delete_tombstone","occurred_at":"2026-12-09T09:00:00+09:00","payload":null},"status":"applied"},{"event":{"schema_version":"1.1",""" +
        """"event_id":"00000009-0000-4000-8000-000000000000","record_id":"00000011-1111-4111-8111-111111111111","revision":2,"operation":"delete_tombstone","occu""" +
        """rred_at":"2026-12-09T09:00:00+09:00","payload":null},"status":"applied"},{"event":{"schema_version":"1.1","event_id":"00000010-0000-4000-8000-00000000""" +
        """0000","record_id":"00000010-1111-4111-8111-111111111111","revision":2,"operation":"delete_tombstone","occurred_at":"2026-12-09T09:00:00+09:00","payloa""" +
        """d":null},"status":"applied"},{"event":{"schema_version":"1.1","event_id":"00000011-0000-4000-8000-000000000000","record_id":"00000012-1111-4111-8111-1""" +
        """11111111111","revision":1,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"medication_result","schedule_id":"aaaaaaaa""" +
        """-0000-4000-8000-00000000000a","scheduled_at":"2026-12-09T08:30:00+09:00","system_status":"responded","user_result":"taken"}},"status":"rejected_tombst""" +
        """one"}],"after":{"records":["00000020-1111-4111-8111-111111111111","00000021-1111-4111-8111-111111111111","00000030-1111-4111-8111-111111111111","00000""" +
        """040-1111-4111-8111-111111111111"],"tombstones":{"00000010-1111-4111-8111-111111111111":2,"00000011-1111-4111-8111-111111111111":2,"00000012-1111-4111-""" +
        """8111-111111111111":2}}},{"name":"a record keeps its kind across versions","steps":[{"event":{"schema_version":"1.0","event_id":"00000001-0000-4000-800""" +
        """0-000000000000","record_id":"00000006-1111-4111-8111-111111111111","revision":1,"operation":"upsert","occurred_at":"2026-12-09T09:00:00+09:00","payloa""" +
        """d":{"type":"medication_period","start_date":"2026-12-02","end_date":"2026-12-15","time_zone":"Asia/Seoul"}},"status":"applied"},{"event":{"schema_vers""" +
        """ion":"1.1","event_id":"00000002-0000-4000-8000-000000000000","record_id":"00000006-1111-4111-8111-111111111111","revision":2,"operation":"upsert","occ""" +
        """urred_at":"2026-12-09T09:00:00+09:00","payload":{"type":"envelope_counter","last_number":1}},"status":"invalid"}]}]}"""
}
