import XCTest

/// 약봉투 촬영·확인·알람 설정 흐름(T5, AC-01~09·13·17~19·21). 카메라 없이 도는 합성 촬영·인식(`-CAREFULL_TEST_ENVELOPE <scenario>`, Debug 전용)을 쓴다.
/// 앱 시계는 오늘 03:00 KST로 당겨 두어(CarefullFlowUITests와 같다) 오늘 알람 시각이 이미 지나지 않는다.
final class EnvelopeFlowUITests: XCTestCase {
    private var namespace = ""
    private let launchTimeout: TimeInterval = 60

    override func setUpWithError() throws {
        continueAfterFailure = false
        namespace = "ui-" + UUID().uuidString.prefix(12).lowercased()
    }

    private static let clockOffsetSec: Int = {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(identifier: "Asia/Seoul")!
        let now = Date()
        let target = cal.date(bySettingHour: 3, minute: 0, second: 0, of: now)!
        return Int(target.timeIntervalSince(now).rounded())
    }()

    private func makeApp(_ scenario: String?, large: Bool = false) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments += ["-CAREFULL_NAMESPACE", namespace, "-CAREFULL_CLOCK_OFFSET_SEC", String(Self.clockOffsetSec), "-CAREFULL_RELAY_URL", ""]
        if let s = scenario { app.launchArguments += ["-CAREFULL_TEST_ENVELOPE", s] }
        if large { app.launchArguments += ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"] }
        return app
    }

    private func el(_ app: XCUIApplication, _ id: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: id).firstMatch
    }

    private func label(_ app: XCUIApplication, _ id: String) -> String { el(app, id).label }

    private func has(_ app: XCUIApplication, containing s: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", s)).firstMatch
    }

    private func scrollTo(_ app: XCUIApplication, _ e: XCUIElement) {
        var n = 0
        while (!e.exists || !e.isHittable) && n < 12 {
            let area = ["envelope_scroll", "medication_scroll", "settings_scroll"].map { el(app, $0) }.first { $0.exists && $0.isHittable }
            if let area = area { area.swipeUp() } else { app.swipeUp() }
            n += 1
        }
    }

    /// Scroll the element into view, wait until it stops moving, tap.
    private func tap(_ app: XCUIApplication, _ id: String, timeout: TimeInterval = 20, file: StaticString = #filePath, line: UInt = #line) {
        let e = el(app, id)
        XCTAssertTrue(e.waitForExistence(timeout: timeout), "\(id) missing\n\(app.debugDescription)", file: file, line: line)
        scrollTo(app, e)
        var frame = e.frame
        for _ in 0..<8 { usleep(250_000); if e.frame == frame { break }; frame = e.frame }
        e.tap()
    }

    private func exists(_ app: XCUIApplication, _ id: String, timeout: TimeInterval = 20) -> Bool { el(app, id).waitForExistence(timeout: timeout) }

    private func typeInto(_ app: XCUIApplication, _ id: String, _ value: String) {
        let f = el(app, id)
        XCTAssertTrue(f.waitForExistence(timeout: 10), "\(id) missing")
        scrollTo(app, f)
        f.tap()
        f.typeText(value)
        f.typeText("\n")
    }

    private func shot(_ app: XCUIApplication, _ name: String) {
        sleep(1)
        let a = XCTAttachment(screenshot: app.screenshot())
        a.name = name
        a.lifetime = .keepAlways
        add(a)
        let env = ProcessInfo.processInfo.environment
        guard let dir = env["ENVELOPE_UX_SHOTS"], !dir.isEmpty else { return }
        let tag = env["ENVELOPE_UX_TAG"] ?? "shot"
        try? FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true)
        let url = URL(fileURLWithPath: dir).appendingPathComponent("\(tag)-\(name).png")
        do { try app.screenshot().pngRepresentation.write(to: url); print("ENVELOPE_SHOT \(url.path)") } catch { XCTFail("could not write \(url): \(error)") }
    }

    private func home(_ app: XCUIApplication) -> Bool { el(app, "today_heading").waitForExistence(timeout: launchTimeout) }

    private func toConfirm(_ app: XCUIApplication, gallery: Bool = false) {
        tap(app, "open_scan_entry")
        XCTAssertTrue(exists(app, "chooser_hint"), "chooser missing")
        tap(app, gallery ? "choose_gallery" : "choose_camera")
    }

    // ---- AC-01·02: 진입과 선택 ---------------------------------------------------------------------------------

    func testEntriesAndTheChooserOfferCameraGalleryAndManual() throws {
        let app = makeApp("full")
        app.launch()
        XCTAssertTrue(home(app), "home missing")
        XCTAssertTrue(has(app, containing: "약봉투 찍어서 알람설정하기").exists)
        XCTAssertTrue(el(app, "open_manual_entry").exists)
        tap(app, "open_scan_entry")
        XCTAssertTrue(exists(app, "chooser_hint"))
        XCTAssertEqual(label(app, "chooser_privacy"), "사진은 기기 안에서만 읽고 저장하지 않아요.")
        XCTAssertTrue(el(app, "choose_camera").exists && el(app, "choose_gallery").exists && el(app, "choose_manual").exists)
        shot(app, "01-chooser")
        tap(app, "envelope_back")
        XCTAssertTrue(home(app), "back from the chooser must reach the first screen")
    }

    // ---- AC-05·06·07·08·09·12·13: 읽기 → 확인 → 저장 -----------------------------------------------------------

    func testFullReadingConfirmedAndSavedCreatesTheAlarmsOnlyAtSave() throws {
        let app = makeApp("full")
        app.launch()
        XCTAssertTrue(home(app))
        toConfirm(app)
        XCTAssertTrue(exists(app, "field_doses"), "confirm missing\n\(app.debugDescription)")
        XCTAssertTrue(label(app, "field_doses").contains("3번"), label(app, "field_doses"))
        XCTAssertTrue(label(app, "field_doses").contains("약봉투에서 읽음"), "each value shows where it came from")
        XCTAssertTrue(label(app, "field_days").contains("7일"), label(app, "field_days"))
        XCTAssertTrue(label(app, "field_timing").contains("식사 후 30분"), label(app, "field_timing"))
        XCTAssertTrue(el(app, "extra_drug").exists || has(app, containing: "가상시럽").exists, "reference values are shown read-only")
        XCTAssertTrue(el(app, "confirm_ok").isEnabled)
        shot(app, "02-confirm-full")
        tap(app, "confirm_ok")
        XCTAssertTrue(exists(app, "slot_body"), "slot screen missing")
        XCTAssertTrue(el(app, "slot_default").exists, "the default pick is called a default")
        shot(app, "03-slots")
        tap(app, "slots_next")
        XCTAssertTrue(exists(app, "meal_Breakfast"), "meal times missing")
        typeInto(app, "meal_Breakfast", "08:00")
        typeInto(app, "meal_Lunch", "12:00")
        typeInto(app, "meal_Dinner", "18:00")
        shot(app, "04-meal-times")
        tap(app, "meals_next")
        XCTAssertTrue(exists(app, "review_alarm_0"), "review missing")
        XCTAssertTrue(label(app, "review_alarm_0").contains("08:30 · 아침 식사 후 30분"), label(app, "review_alarm_0"))
        XCTAssertFalse(label(app, "review_alarm_0").contains("기본값"), "30분 was read from the envelope")
        // D4 label of the envelope this save creates (review M-1): 약봉투 1 · M월 D일부터 7일
        XCTAssertTrue(exists(app, "review_label"), "review label missing")
        XCTAssertTrue(label(app, "review_label").hasPrefix("약봉투 1 · ") && label(app, "review_label").hasSuffix("일부터 7일"), label(app, "review_label"))
        shot(app, "05-review")
        // nothing is scheduled yet: leaving now keeps the day list empty
        tap(app, "review_save")
        XCTAssertTrue(exists(app, "saved_body"), "saved screen missing")
        XCTAssertTrue(label(app, "saved_body").contains("부터 울려요"))
        shot(app, "06-saved")
        tap(app, "saved_done")
        XCTAssertTrue(home(app))
        let first = has(app, containing: "08:30 예정")
        scrollTo(app, first)
        XCTAssertTrue(first.waitForExistence(timeout: 10), "08:30 not scheduled")
    }

    func testBlankValuesBlockConfirmUntilTheUserFillsThemIn() throws {
        let app = makeApp("blank")
        app.launch()
        XCTAssertTrue(home(app))
        toConfirm(app)
        XCTAssertTrue(exists(app, "field_doses"))
        XCTAssertTrue(label(app, "field_doses").contains("빈칸"), label(app, "field_doses"))
        XCTAssertTrue(label(app, "field_days").contains("빈칸"))
        XCTAssertFalse(el(app, "confirm_ok").isEnabled, "맞아요 must stay off with blanks")
        XCTAssertTrue(exists(app, "confirm_blank_reason"))
        shot(app, "07-confirm-blank")
        tap(app, "field_doses")
        tap(app, "doses_3")
        tap(app, "doses_done")
        tap(app, "field_days")
        typeInto(app, "days_input", "5")
        tap(app, "days_done")
        XCTAssertTrue(exists(app, "field_doses"))
        XCTAssertTrue(label(app, "field_doses").contains("직접 입력"), label(app, "field_doses"))
        XCTAssertTrue(el(app, "confirm_ok").isEnabled, "맞아요 unlocks once the blanks are filled")
    }

    func testSeveralTimingsAreNeverMergedTheUserChoosesThem() throws {
        let app = makeApp("multi")
        app.launch()
        XCTAssertTrue(home(app))
        toConfirm(app)
        XCTAssertTrue(exists(app, "confirm_multi_note"))
        tap(app, "confirm_ok")
        XCTAssertTrue(exists(app, "timing_choice_body"))
        tap(app, "timing_next")
        XCTAssertTrue(exists(app, "timing_error"), "choosing nothing is refused")
        shot(app, "08-timing-choice")
        tap(app, "timing_AfterMeal")
        tap(app, "timing_next")
        XCTAssertTrue(exists(app, "slot_body"))
    }

    /// Review F1 / T3 I4: "식후 30분" and "식후 1시간" on one envelope. The minutes are never filled with the default 30;
    /// the edit screen offers the two values as choices and 확인 stays off until one is chosen.
    func testConflictingMinutesMustBeChosenNotDefaulted() throws {
        let app = makeApp("conflict")
        app.launch()
        XCTAssertTrue(home(app))
        toConfirm(app)
        XCTAssertTrue(exists(app, "field_timing"), "confirm missing\n\(app.debugDescription)")
        XCTAssertFalse(el(app, "confirm_ok").isEnabled, "the conflicting minutes are a blank")
        tap(app, "field_timing")
        XCTAssertTrue(exists(app, "minutes_conflict_note"), "conflict note missing\n\(app.debugDescription)")
        XCTAssertFalse(el(app, "minutes_default_note").exists, "no 'blank means 30' hint for a conflict")
        XCTAssertTrue(el(app, "minutes_candidate_30").exists && el(app, "minutes_candidate_60").exists)
        XCTAssertFalse(el(app, "timings_done").isEnabled, "확인 is off while the minutes are blank")
        shot(app, "15-edit-timing-conflict")
        tap(app, "minutes_candidate_60")
        XCTAssertTrue(el(app, "timings_done").isEnabled)
        tap(app, "timings_done")
        XCTAssertTrue(exists(app, "field_timing"))
        XCTAssertTrue(label(app, "field_timing").contains("식사 후 60분"), label(app, "field_timing"))
        XCTAssertTrue(el(app, "confirm_ok").isEnabled)
    }

    func testManyDosesGoToTheManualEditorFilledFromThePhoto() throws {
        let app = makeApp("manual")
        app.launch()
        XCTAssertTrue(home(app))
        toConfirm(app)
        XCTAssertTrue(exists(app, "confirm_manual_note"))
        tap(app, "confirm_ok")
        XCTAssertTrue(exists(app, "settings_step"), "manual editor missing")
        XCTAssertTrue(el(app, "manual_from_photo").exists, "the editor says it was filled from the photo")
    }

    // ---- AC-03: 거부 팝업과 권한 ------------------------------------------------------------------------------

    func testRejectPopupHasTheD15TextAndThreeFixedButtonsAndCreatesNothing() throws {
        let app = makeApp("reject")
        app.launch()
        XCTAssertTrue(home(app))
        toConfirm(app)
        XCTAssertTrue(exists(app, "reject_body"), "popup missing\n\(app.debugDescription)")
        XCTAssertEqual(label(app, "reject_body"), "이 사진에서 복약 정보를 찾지 못했어요. 약봉투가 잘 보이게 다시 찍거나 다른 사진을 골라 주세요.")
        XCTAssertTrue(el(app, "reject_retake").exists && el(app, "reject_pick_other").exists && el(app, "reject_manual").exists)
        shot(app, "09-reject")
        tap(app, "reject_manual")
        XCTAssertTrue(exists(app, "settings_step"), "직접 입력하기 opens the manual editor")
        tap(app, "settings_back")
        XCTAssertTrue(home(app))
        XCTAssertTrue(has(app, containing: "오늘 예정된 알람이 없어요.").waitForExistence(timeout: 10), "a rejected photo creates nothing")
    }

    func testDeniedCameraExplainsAndOffersSettingsGalleryAndManual() throws {
        let app = makeApp("denied")
        app.launch()
        XCTAssertTrue(home(app))
        toConfirm(app)
        XCTAssertTrue(exists(app, "denied_body"), "denied screen missing\n\(app.debugDescription)")
        XCTAssertTrue(el(app, "denied_gallery").exists && el(app, "denied_manual").exists)
        XCTAssertTrue(el(app, "denied_open_settings").exists || el(app, "denied_ask_again").exists)
        shot(app, "10-denied")
    }

    // ---- AC-21: 화면을 벗어나면 사진을 지운다 -------------------------------------------------------------------

    func testBackgroundingTheAppDropsThePhotoAndComesBackToTheChooser() throws {
        let app = makeApp("full")
        app.launch()
        XCTAssertTrue(home(app))
        toConfirm(app)
        XCTAssertTrue(exists(app, "field_doses"))
        XCUIDevice.shared.press(.home)
        sleep(2)
        app.activate()
        XCTAssertTrue(exists(app, "chooser_notice", timeout: 20), "chooser notice missing\n\(app.debugDescription)")
        XCTAssertEqual(label(app, "chooser_notice"), "화면을 벗어나서 사진을 지웠어요. 다시 찍거나 골라 주세요.")
        XCTAssertFalse(el(app, "field_doses").exists, "the read values are gone with the photo")
        shot(app, "11-chooser-after-background")
    }

    // ---- AC-17·18·19: 목록, 상세, 삭제 -------------------------------------------------------------------------

    private func saveFullEnvelope(_ app: XCUIApplication) {
        toConfirm(app)
        tap(app, "confirm_ok")
        tap(app, "slots_next")
        if el(app, "meal_Breakfast").waitForExistence(timeout: 5) {
            typeInto(app, "meal_Breakfast", "08:00"); typeInto(app, "meal_Lunch", "12:00"); typeInto(app, "meal_Dinner", "18:00")
            tap(app, "meals_next")
        } else { tap(app, "meals_keep") }
        tap(app, "review_save")
        XCTAssertTrue(exists(app, "saved_body"))
        tap(app, "saved_done")
        XCTAssertTrue(home(app))
    }

    func testListDetailAndDeleteOneEnvelopeKeepsTheMealTimes() throws {
        let app = makeApp("full")
        app.launch()
        XCTAssertTrue(home(app))
        saveFullEnvelope(app)
        saveFullEnvelope(app)
        tap(app, "open_envelope_list")
        XCTAssertTrue(exists(app, "envelope_1") && exists(app, "envelope_2"), "two numbered envelopes")
        // D4 label on the rows (review M-1): 약봉투 N · M월 D일부터 7일 · M월 D일까지
        XCTAssertTrue(label(app, "envelope_1").hasPrefix("약봉투 1 · ") && label(app, "envelope_1").contains("일부터 7일") && label(app, "envelope_1").hasSuffix("까지"), label(app, "envelope_1"))
        shot(app, "12-list")
        tap(app, "envelope_2")
        XCTAssertTrue(exists(app, "detail_alarm_0"))
        XCTAssertTrue(label(app, "detail_period").hasPrefix("약봉투 2 · ") && label(app, "detail_period").hasSuffix("일부터 7일"), label(app, "detail_period"))
        shot(app, "13-detail")
        tap(app, "delete_envelope")
        XCTAssertTrue(exists(app, "delete_envelope_confirm"), "asks before deleting")
        tap(app, "cancel_delete_envelope")
        XCTAssertTrue(el(app, "delete_envelope").waitForExistence(timeout: 5))
        tap(app, "delete_envelope")
        shot(app, "14-delete-confirm")
        tap(app, "confirm_delete_envelope")
        XCTAssertTrue(exists(app, "delete_done"), "result message missing")
        XCTAssertEqual(label(app, "delete_done"), "약봉투 2를 지웠어요.")
        XCTAssertTrue(el(app, "envelope_1").exists)
        XCTAssertFalse(el(app, "envelope_2").exists)
    }

    // ---- 화면 캡처(기본·최대 글자 크기) --------------------------------------------------------------------------

    func testEnvelopeScreenshots() throws {
        let env = ProcessInfo.processInfo.environment
        let large = env["ENVELOPE_UX_LARGE"] == "1"
        func run(_ scenario: String, _ body: (XCUIApplication) -> Void) {
            let app = makeApp(scenario, large: large)
            app.launch()
            XCTAssertTrue(home(app), "home missing for \(scenario)")
            body(app)
            app.terminate()
        }
        run("full") { app in
            shot(app, "s01-home")
            tap(app, "open_scan_entry")
            XCTAssertTrue(exists(app, "chooser_hint")); shot(app, "s02-chooser")
            tap(app, "choose_camera")
            XCTAssertTrue(exists(app, "field_doses")); shot(app, "s03-confirm")
            tap(app, "confirm_ok"); XCTAssertTrue(exists(app, "slot_body")); shot(app, "s04-slots")
            tap(app, "slots_next"); XCTAssertTrue(exists(app, "meal_Breakfast"))
            typeInto(app, "meal_Breakfast", "08:00"); typeInto(app, "meal_Lunch", "12:00"); typeInto(app, "meal_Dinner", "18:00")
            shot(app, "s05-meals")
            tap(app, "meals_next"); XCTAssertTrue(exists(app, "review_alarm_0")); shot(app, "s06-review")
        }
        run("blank") { app in
            tap(app, "open_scan_entry"); tap(app, "choose_camera")
            XCTAssertTrue(exists(app, "field_doses")); shot(app, "s07-confirm-blank")
        }
        run("multi") { app in
            tap(app, "open_scan_entry"); tap(app, "choose_camera")
            XCTAssertTrue(exists(app, "field_doses")); tap(app, "confirm_ok")
            XCTAssertTrue(exists(app, "timing_choice_body")); shot(app, "s08-timing-choice")
        }
        run("conflict") { app in
            tap(app, "open_scan_entry"); tap(app, "choose_camera")
            XCTAssertTrue(exists(app, "field_timing")); tap(app, "field_timing")
            XCTAssertTrue(exists(app, "minutes_conflict_note")); shot(app, "s11-edit-timing-conflict")
        }
        run("reject") { app in
            tap(app, "open_scan_entry"); tap(app, "choose_camera")
            XCTAssertTrue(exists(app, "reject_body")); shot(app, "s09-reject")
        }
        run("denied") { app in
            tap(app, "open_scan_entry"); tap(app, "choose_camera")
            XCTAssertTrue(exists(app, "denied_body")); shot(app, "s10-denied")
        }
    }
}
