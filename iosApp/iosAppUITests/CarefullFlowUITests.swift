import XCTest

/// Simulator UI evidence for the synthetic in-memory vertical flow (AC-08 / G5).
/// Elements are found by Compose `Modifier.testTag`, which Compose Multiplatform exposes as the iOS accessibility identifier.
final class CarefullFlowUITests: XCTestCase {
    private let launchTimeout: TimeInterval = 120 // the host is heavily loaded; first launch can be slow

    /// Every test runs against its own store (separate directory + Keychain item) so nothing leaks between tests and the
    /// real app data is never touched. Restart tests relaunch with the same namespace.
    private var namespace = ""

    override func setUpWithError() throws {
        continueAfterFailure = false
        namespace = "ui-" + UUID().uuidString.prefix(12).lowercased()
    }

    /// How the login gate is set up for a test (2026-12-05, review W-6).
    enum Login {
        /// No relay (`-CAREFULL_RELAY_URL ""`): no login gate, no Q&A; the medication screen opens directly.
        case off
        /// The build's relay with a fake signed-in session (`-CAREFULL_TEST_SESSION 1`, Debug only): main screens and
        /// Q&A tabs; account calls never leave the device, Q&A sends the build's install token.
        case fakeSession
        /// A relay URL that is never contacted, no stored session: the app opens on the consent screen.
        case gate
    }

    private func makeApp(_ extra: [String] = [], login: Login = .off) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments += ["-CAREFULL_NAMESPACE", namespace] + extra
        switch login {
        case .off: app.launchArguments += ["-CAREFULL_RELAY_URL", ""]
        case .fakeSession: app.launchArguments += ["-CAREFULL_TEST_SESSION", "1"]
        case .gate: app.launchArguments += ["-CAREFULL_RELAY_URL", "https://relay.invalid"]
        }
        return app
    }

    private func element(_ app: XCUIApplication, _ id: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: id).firstMatch
    }

    private func firstElement(_ app: XCUIApplication, prefix: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH %@", prefix)).firstMatch
    }

    private func text(_ app: XCUIApplication, containing s: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", s)).firstMatch
    }

    private func screenshot(_ app: XCUIApplication, _ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot())
        a.name = name
        a.lifetime = .keepAlways
        add(a)
    }

    /// Prints the frame in points so the xcodebuild log carries it as evidence; asserts the 44pt iOS minimum.
    private func recordTouchTarget(_ e: XCUIElement, _ id: String) {
        let f = e.frame
        print("TOUCH_TARGET \(id) x=\(f.origin.x) y=\(f.origin.y) w=\(f.size.width) h=\(f.size.height) pt")
        XCTAssertGreaterThanOrEqual(f.size.height, 44, "\(id) height \(f.size.height)pt < 44pt")
        XCTAssertGreaterThanOrEqual(f.size.width, 44, "\(id) width \(f.size.width)pt < 44pt")
    }

    private func scrollTo(_ app: XCUIApplication, _ e: XCUIElement) {
        var n = 0
        while (!e.exists || !e.isHittable) && n < 8 {
            app.swipeUp()
            n += 1
        }
    }

    /// Polls until the element's frame is unchanged across two reads 0.4s apart (scroll/layout has settled).
    private func waitForStableFrame(_ e: XCUIElement, timeout: TimeInterval = 10) {
        let end = Date().addingTimeInterval(timeout)
        var last = e.frame
        while Date() < end {
            Thread.sleep(forTimeInterval: 0.4)
            let now = e.frame
            if now == last { return }
            last = now
        }
        print("FRAME_NEVER_STABLE \(e.identifier) \(last)")
    }

    private func type(_ app: XCUIApplication, _ id: String, _ value: String) {
        let field = element(app, id)
        XCTAssertTrue(field.waitForExistence(timeout: 20), "\(id) missing")
        field.tap()
        field.typeText(value)
    }

    /// Software keyboard visibility. The Simulator may be set to a hardware keyboard, so a missing keyboard before
    /// the action makes the "dismissed after commit" assertion meaningless; callers assert it was visible first.
    private func keyboardGone(_ app: XCUIApplication, timeout: TimeInterval = 10) -> Bool {
        let gone = NSPredicate(format: "count == 0")
        let ex = XCTNSPredicateExpectation(predicate: gone, object: app.keyboards)
        return XCTWaiter().wait(for: [ex], timeout: timeout) == .completed
    }

    /// Regression guard for the launch crash (missing CADisableMinimumFrameDurationOnPhone): the app must come up
    /// and render the first screen with its title below the status bar.
    func testLaunchRendersMedicationScreen() throws {
        let app = makeApp()
        app.launch()
        let title = text(app, containing: "복약 시간 관리")
        XCTAssertTrue(title.waitForExistence(timeout: launchTimeout), "title not rendered\n\(app.debugDescription)")
        print("APP_TREE_BEGIN\n\(app.debugDescription)\nAPP_TREE_END")
        let statusBarBottom = app.statusBars.firstMatch.exists ? app.statusBars.firstMatch.frame.maxY : 0
        print("TITLE_FRAME y=\(title.frame.minY) h=\(title.frame.size.height) statusBarMaxY=\(statusBarBottom)")
        XCTAssertGreaterThanOrEqual(title.frame.minY, 44, "title overlaps the status bar area")
        screenshot(app, "01-launch")
    }

    /// D-01: every text input must expose a meaningful accessible name (VoiceOver label) and Xcode's accessibility
    /// audit must not report "Element has no description". The visible Korean label stays on screen.
    @available(iOS 17.0, *) // performAccessibilityAudit; the Simulator runtime here is iOS 26.5
    func testTextInputsExposeAccessibleNames() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(text(app, containing: "복약 시간 관리").waitForExistence(timeout: launchTimeout))
        let expected: [(String, String)] = [
            ("meal_breakfast", "아침 식사 시간"),
            ("meal_lunch", "점심 식사 시간"),
            ("meal_dinner", "저녁 식사 시간"),
            ("offset", "식사 몇 분"),
        ]
        for (id, name) in expected {
            let field = element(app, id)
            scrollTo(app, field)
            XCTAssertTrue(field.waitForExistence(timeout: 20), "\(id) missing")
            print("A11Y_NAME \(id) label='\(field.label)' value='\(field.value as? String ?? "")'")
            XCTAssertTrue(field.label.contains(name), "\(id) accessible label '\(field.label)' lacks '\(name)'")
            XCTAssertTrue(text(app, containing: name).exists, "visible label '\(name)' missing")
        }
        element(app, "mode_Fixed").tap()
        let fixed = element(app, "fixed_time")
        scrollTo(app, fixed)
        XCTAssertTrue(fixed.waitForExistence(timeout: 10), "fixed_time missing")
        print("A11Y_NAME fixed_time label='\(fixed.label)'")
        XCTAssertTrue(fixed.label.contains("알람 시각"), "fixed_time accessible label '\(fixed.label)'")

        var noDescription: [String] = []
        try app.performAccessibilityAudit(for: .sufficientElementDescription) { issue in
            print("A11Y_AUDIT_ISSUE \(issue.compactDescription) element=\(issue.element?.identifier ?? "?")")
            noDescription.append(issue.compactDescription)
            return false
        }
        XCTAssertTrue(noDescription.isEmpty, "audit 'no description' issues: \(noDescription)")
    }

    /// D-02: at the largest Dynamic Type size, one tap on the next field after Return must focus it.
    func testLargestTextNextFieldFocusesOnFirstTapAfterReturn() throws {
        let app = makeApp(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
        app.launch()
        XCTAssertTrue(text(app, containing: "복약 시간 관리").waitForExistence(timeout: launchTimeout))
        let breakfast = element(app, "meal_breakfast")
        scrollTo(app, breakfast)
        breakfast.tap()
        breakfast.typeText("21:00")
        XCTAssertFalse(keyboardGone(app, timeout: 2), "keyboard not shown (hardware keyboard connected?)")
        breakfast.typeText("\n")
        XCTAssertTrue(keyboardGone(app), "keyboard still shown after Return")
        sleep(2) // QA probe timing: let the post-keyboard layout settle before reading frames
        // QA repro (D-02): tap the offset field exactly once right after Return; its frame moves while the layout settles.
        let offset = element(app, "offset")
        scrollTo(app, offset)
        waitForStableFrame(offset) // a tap while the list still decelerates only stops the scroll; measure that separately
        print("D02_BEFORE_TAP offset frame=\(offset.frame) hittable=\(offset.isHittable)")
        offset.tap() // exactly one tap
        sleep(2)
        let focused = (offset.value(forKey: "hasKeyboardFocus") as? Bool) ?? false
        print("D02_AFTER_TAP offset frame=\(offset.frame) keyboards=\(app.keyboards.count) hasKeyboardFocus=\(focused)")
        XCTAssertFalse(keyboardGone(app, timeout: 5), "first tap on offset after Return did not focus it")
    }

    /// Largest accessibility text size: records the title/button frames so they can be compared with the default
    /// launch (whether Compose follows Dynamic Type is observed, not assumed), and checks touch targets stay >= 44pt.
    func testLargestAccessibilityTextSizeKeepsTargetsUsable() throws {
        let app = makeApp(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
        app.launch()
        let title = text(app, containing: "복약 시간 관리")
        XCTAssertTrue(title.waitForExistence(timeout: launchTimeout), "title not rendered at largest text size")
        print("LARGE_TEXT title h=\(title.frame.size.height) w=\(title.frame.size.width) pt")
        screenshot(app, "06-large-text-top")
        let save = element(app, "save")
        scrollTo(app, save)
        XCTAssertTrue(save.exists, "save button not reachable at largest text size")
        recordTouchTarget(save, "save_large_text")
        screenshot(app, "07-large-text-save")

        // The offset label must sit between the mode chips and its field without overlapping either (it used to
        // wrap inside a floating label and overlap the chips).
        let offset = element(app, "offset")
        let label = element(app, "offset_label")
        scrollTo(app, offset)
        XCTAssertTrue(label.waitForExistence(timeout: 10), "offset label missing")
        let chip = element(app, "mode_After")
        print("LARGE_TEXT_LAYOUT chip=\(chip.frame) label=\(label.frame) field=\(offset.frame)")
        XCTAssertLessThanOrEqual(label.frame.maxY, offset.frame.minY, "offset label overlaps its field")
        if chip.exists && chip.frame.minY < label.frame.minY {
            XCTAssertLessThanOrEqual(chip.frame.maxY, label.frame.minY, "offset label overlaps the mode chips")
        }
        screenshot(app, "08-large-text-offset-label")
    }

    /// Meal times -> after-meal 30 min (default) -> save -> today's schedule -> open alarm -> pick result.
    func testAfterMealFlowSavesScheduleAndRecordsResult() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(text(app, containing: "복약 시간 관리").waitForExistence(timeout: launchTimeout))

        type(app, "meal_breakfast", "08:00")
        type(app, "meal_lunch", "12:00")
        type(app, "meal_dinner", "18:00")
        XCTAssertFalse(keyboardGone(app, timeout: 2), "keyboard was not shown while typing (hardware keyboard connected?)")
        element(app, "meal_dinner").typeText("\n") // Return/Done commits the time
        XCTAssertTrue(keyboardGone(app), "keyboard still shown after committing the time with Done")
        element(app, "mode_After").tap()
        let offset = element(app, "offset")
        XCTAssertEqual(offset.value as? String ?? offset.label, "30", "default after-meal offset is not 30")
        screenshot(app, "02-inputs")

        // Committing via the Save button must also dismiss an open keyboard.
        offset.tap()
        XCTAssertFalse(keyboardGone(app, timeout: 2), "keyboard not shown for the offset field")
        let save = element(app, "save")
        scrollTo(app, save)
        recordTouchTarget(save, "save")
        save.tap()
        XCTAssertTrue(keyboardGone(app), "keyboard still shown after Save")
        XCTAssertTrue(text(app, containing: "저장했습니다.").waitForExistence(timeout: 20), "save success message missing")
        for t in ["08:30", "12:30", "18:30"] {
            XCTAssertTrue(text(app, containing: "\(t) 예정").waitForExistence(timeout: 10), "occurrence \(t) not scheduled")
        }
        screenshot(app, "03-saved-today")

        let open = firstElement(app, prefix: "open_")
        scrollTo(app, open)
        waitForStableFrame(open)
        recordTouchTarget(open, "open_alarm")
        open.tap()
        // Opening the alarm alone must not record anything.
        XCTAssertFalse(text(app, containing: "응답함").exists, "opening an alarm changed the status")

        for id in ["result_taken", "result_skipped", "result_unsure"] {
            let b = element(app, id)
            scrollTo(app, b)
            XCTAssertTrue(b.waitForExistence(timeout: 10), "\(id) missing")
            recordTouchTarget(b, id)
        }
        screenshot(app, "04-result-choices")

        element(app, "result_taken").tap()
        XCTAssertTrue(text(app, containing: "기록했습니다.").waitForExistence(timeout: 20), "result success message missing")
        let responded = text(app, containing: "08:30 응답함: 복용함")
        scrollTo(app, responded)
        XCTAssertTrue(responded.exists, "08:30 not shown as responded/taken")
        XCTAssertTrue(text(app, containing: "12:30 예정").exists, "other occurrences must stay scheduled")
        screenshot(app, "05-result-recorded")
    }

    // ---- installed-app persistence (AC-03/04/08/09/12): the process is killed and started again ---------------------

    private func fieldValue(_ app: XCUIApplication, _ id: String) -> String {
        let e = element(app, id)
        scrollTo(app, e)
        return (e.value as? String) ?? ""
    }

    /// Scroll to the element, wait until its frame stops moving (a tap on a decelerating list only stops the scroll), tap.
    private func tapStable(_ app: XCUIApplication, _ e: XCUIElement) {
        scrollTo(app, e)
        XCTAssertTrue(e.waitForExistence(timeout: 10), "\(e) missing")
        waitForStableFrame(e, timeout: 6)
        e.tap()
    }

    /// Process restart: terminate (SIGKILL-equivalent for the app process), confirm it is gone, launch a new process.
    private func restart(_ app: XCUIApplication) {
        app.terminate()
        XCTAssertEqual(app.state, .notRunning, "app process still alive after terminate")
        app.launch()
        XCTAssertTrue(text(app, containing: "복약 시간 관리").waitForExistence(timeout: launchTimeout), "relaunch did not render")
    }

    private func enterScheduleAndSave(_ app: XCUIApplication) {
        type(app, "meal_breakfast", "08:00")
        type(app, "meal_lunch", "12:00")
        type(app, "meal_dinner", "18:00")
        element(app, "meal_dinner").typeText("\n")
        element(app, "mode_After").tap()
        tapStable(app, element(app, "save"))
        XCTAssertTrue(text(app, containing: "저장했습니다.").waitForExistence(timeout: 20), "save success message missing")
    }

    private func chooseResultForFirstAlarm(_ app: XCUIApplication, _ id: String, message: String) {
        tapStable(app, firstElement(app, prefix: "open_"))
        let b = element(app, id)
        XCTAssertTrue(b.waitForExistence(timeout: 10), "\(id) missing")
        tapStable(app, b)
        XCTAssertTrue(text(app, containing: message).waitForExistence(timeout: 20), "'\(message)' missing")
    }

    func testRestartKeepsMealTimesAlarmTodayAndTheChosenResult() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(text(app, containing: "복약 시간 관리").waitForExistence(timeout: launchTimeout))
        enterScheduleAndSave(app)
        chooseResultForFirstAlarm(app, "result_taken", message: "기록했습니다.")
        XCTAssertTrue(text(app, containing: "08:30 응답함: 복용함").exists)
        screenshot(app, "10-before-restart")

        restart(app)
        XCTAssertEqual(fieldValue(app, "meal_breakfast"), "08:00")
        XCTAssertEqual(fieldValue(app, "meal_lunch"), "12:00")
        XCTAssertEqual(fieldValue(app, "meal_dinner"), "18:00")
        XCTAssertEqual(fieldValue(app, "offset"), "30")
        let responded = text(app, containing: "08:30 응답함: 복용함")
        scrollTo(app, responded)
        XCTAssertTrue(responded.waitForExistence(timeout: 20), "taken result lost after restart")
        XCTAssertTrue(text(app, containing: "12:30 예정").exists, "unanswered occurrence must stay scheduled")
        XCTAssertTrue(text(app, containing: "18:30 예정").exists, "unanswered occurrence must stay scheduled")
        XCTAssertFalse(text(app, containing: "12:30 응답함").exists)
        screenshot(app, "11-after-restart")

        // change the same occurrence's result, restart again: the latest value wins
        tapStable(app, firstElement(app, prefix: "open_"))
        tapStable(app, element(app, "result_skipped"))
        XCTAssertTrue(text(app, containing: "기록했습니다.").waitForExistence(timeout: 20))
        restart(app)
        let changed = text(app, containing: "08:30 응답함: 건너뜀")
        scrollTo(app, changed)
        XCTAssertTrue(changed.waitForExistence(timeout: 20), "skipped result lost after restart")
    }

    func testInjectedStorageFailureShowsErrorNeverSuccessAndRestartKeepsThePreviousValue() throws {
        let app = makeApp(["-CAREFULL_FAIL_ONCE", "record_result:record_history"])
        app.launch()
        XCTAssertTrue(text(app, containing: "복약 시간 관리").waitForExistence(timeout: launchTimeout))
        enterScheduleAndSave(app) // the armed fault only matches a result write, so saving works
        tapStable(app, firstElement(app, prefix: "open_"))
        tapStable(app, element(app, "result_taken"))
        XCTAssertTrue(text(app, containing: "기록하지 못했습니다.").waitForExistence(timeout: 20), "failure message missing")
        XCTAssertFalse(text(app, containing: "기록했습니다.").exists, "success shown for a failed write")
        XCTAssertFalse(text(app, containing: "응답함").exists, "result shown although the write failed")
        screenshot(app, "12-injected-failure")

        // the app (new process, no fault armed) still shows the previous value; the same action then works
        app.terminate()
        let again = makeApp()
        again.launch()
        XCTAssertTrue(text(again, containing: "복약 시간 관리").waitForExistence(timeout: launchTimeout))
        XCTAssertTrue(text(again, containing: "08:30 예정").waitForExistence(timeout: 20), "previous value lost")
        XCTAssertFalse(text(again, containing: "응답함").exists)
        chooseResultForFirstAlarm(again, "result_taken", message: "기록했습니다.")
    }

    func testPostCommitSafetyFailureStopsWritingAndRestartShowsTheCommittedResult() throws {
        let app = makeApp(["-CAREFULL_FAIL_ONCE", "record_result:after_commit"])
        app.launch()
        XCTAssertTrue(text(app, containing: "복약 시간 관리").waitForExistence(timeout: launchTimeout))
        enterScheduleAndSave(app)
        tapStable(app, firstElement(app, prefix: "open_"))
        tapStable(app, element(app, "result_taken"))
        XCTAssertTrue(text(app, containing: "안전하게 저장할 수 없어").waitForExistence(timeout: 20), "unavailable message missing")
        XCTAssertFalse(text(app, containing: "기록했습니다.").exists, "success shown although storage became unavailable")
        let save = element(app, "save")
        scrollTo(app, save)
        XCTAssertFalse(save.isEnabled, "writes must stay disabled")
        screenshot(app, "13-committed-unavailable")

        app.terminate()
        let again = makeApp()
        again.launch()
        let responded = text(again, containing: "08:30 응답함: 복용함")
        XCTAssertTrue(responded.waitForExistence(timeout: launchTimeout), "the committed action must be durable after restart")
    }

    func testLostKeyShowsUnavailableAndNeverCreatesNewData() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(text(app, containing: "복약 시간 관리").waitForExistence(timeout: launchTimeout))
        enterScheduleAndSave(app)
        app.terminate()

        let lost = makeApp(["-CAREFULL_REMOVE_KEY", "1"])
        lost.launch()
        XCTAssertTrue(text(lost, containing: "안전하게 저장할 수 없어").waitForExistence(timeout: launchTimeout), "unavailable message missing")
        let save = element(lost, "save")
        scrollTo(lost, save)
        XCTAssertFalse(save.isEnabled, "save must be disabled")
        XCTAssertFalse(text(lost, containing: "저장했습니다.").exists)
        XCTAssertFalse(text(lost, containing: "오늘 예정된 알람이 없습니다.").exists, "an empty-state claim would be false")
        XCTAssertFalse(element(lost, "delete_all").isEnabled)
        screenshot(lost, "14-key-lost")

        // relaunch without removing again: the key must not have been re-created, still unavailable
        lost.terminate()
        let still = makeApp()
        still.launch()
        XCTAssertTrue(text(still, containing: "안전하게 저장할 수 없어").waitForExistence(timeout: launchTimeout))
    }

    func testDeleteCancelKeepsDataConfirmEmptiesAcrossRestart() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(text(app, containing: "복약 시간 관리").waitForExistence(timeout: launchTimeout))
        enterScheduleAndSave(app)
        chooseResultForFirstAlarm(app, "result_taken", message: "기록했습니다.")

        tapStable(app, element(app, "delete_all"))
        tapStable(app, app.buttons["취소"].firstMatch)
        restart(app)
        XCTAssertTrue(text(app, containing: "08:30 응답함: 복용함").waitForExistence(timeout: 20), "cancelled delete must keep data")
        XCTAssertEqual(fieldValue(app, "meal_breakfast"), "08:00")

        tapStable(app, element(app, "delete_all"))
        tapStable(app, element(app, "confirm_delete"))
        XCTAssertTrue(text(app, containing: "모든 기록을 삭제했습니다.").waitForExistence(timeout: 20))
        restart(app)
        XCTAssertTrue(text(app, containing: "오늘 예정된 알람이 없습니다.").waitForExistence(timeout: 20), "data came back after delete+restart")
        XCTAssertEqual(fieldValue(app, "meal_breakfast"), "")
        XCTAssertEqual(fieldValue(app, "offset"), "30")
        XCTAssertFalse(text(app, containing: "응답함").exists)
        screenshot(app, "15-after-delete-restart")
    }

    /// Voice Q&A by text (2026-11-30): conditions screen, symptom follow-up questions, the follow-up answer reaching the
    /// real relay, and the answer area staying usable while the text field is open. Needs Secrets.xcconfig (relay).
    func testQaConditionsAndSymptomFollowUp() throws {
        let app = makeApp(login: .fakeSession)
        app.launch()
        let tab = element(app, "tab_qa")
        XCTAssertTrue(tab.waitForExistence(timeout: launchTimeout))
        tab.tap()

        element(app, "qa_conditions").tap()
        let hypertension = element(app, "condition_hypertension")
        XCTAssertTrue(hypertension.waitForExistence(timeout: 20))
        hypertension.tap()
        XCTAssertTrue(text(app, containing: "저장했어요").waitForExistence(timeout: 10))
        screenshot(app, "qa-01-conditions")
        element(app, "conditions_back").tap()

        element(app, "qa_type").tap()
        type(app, "qa_text_input", "요즘 자꾸 어지러운데 혈압 때문일까?")
        screenshot(app, "qa-02-typing")
        let area = element(app, "qa_answer_area")
        print("ANSWER_AREA_TYPING h=\(area.frame.size.height)")
        XCTAssertGreaterThanOrEqual(area.frame.size.height, 60, "answer area collapsed while typing")
        element(app, "qa_send").tap()
        XCTAssertTrue(text(app, containing: "언제부터").waitForExistence(timeout: 90), "no follow-up questions\n\(app.debugDescription)")
        screenshot(app, "qa-03-follow-up")

        element(app, "qa_type").tap()
        type(app, "qa_text_input", "사흘 전부터 아침에 일어날 때 핑 돌아. 혈압약 먹고 있어.")
        screenshot(app, "qa-04-detail-typed")
        element(app, "qa_send").tap()
        let advice = text(app, containing: "진료")
        let found = advice.waitForExistence(timeout: 120)
        screenshot(app, "qa-05-detail-answer")
        XCTAssertTrue(found, "no visit advice\n\(app.debugDescription)")
        print("SYMPTOM_ANSWER \(advice.label)")
    }

    /// Cloud read-aloud (2026-12-03): a typed question's answer is read with "읽어 주기" through the relay's /v1/speech.
    /// The sound itself is not asserted (Simulator); the relay log shows the speech calls. Needs Secrets.xcconfig (relay).
    func testQaAnswerIsReadAloudByCloudVoice() throws {
        let app = makeApp(login: .fakeSession)
        app.launch()
        let tab = element(app, "tab_qa")
        XCTAssertTrue(tab.waitForExistence(timeout: launchTimeout))
        tab.tap()
        element(app, "qa_type").tap()
        type(app, "qa_text_input", "혈압 목표는 얼마예요?")
        element(app, "qa_send").tap()
        // The Korean IME can swallow the first tap while it commits the last syllable: tap again if nothing started.
        if !element(app, "qa_question").waitForExistence(timeout: 5) { element(app, "qa_send").tap() }
        XCTAssertTrue(element(app, "qa_question").waitForExistence(timeout: 10), "question not sent\n\(app.debugDescription)")
        let read = element(app, "qa_read")
        XCTAssertTrue(read.waitForExistence(timeout: 120), "no finished answer\n\(app.debugDescription)")
        screenshot(app, "qa-tts-01-answer")
        read.tap()
        let stop = element(app, "qa_stop_reading")
        XCTAssertTrue(stop.exists)
        sleep(20) // let the clips be fetched and played
        XCTAssertEqual(app.state, .runningForeground, "app went away while reading")
        screenshot(app, "qa-tts-02-after-reading")
    }

    /// Login gate (MVP §6.1, project decision 2026-12-04): with a relay and no stored session the app opens on the
    /// consent screen; "다음" stays off until all three required items are checked, then leads to the Kakao login
    /// screen; "동의 화면으로" goes back with the ticks kept. No network is used (the relay URL is never contacted).
    func testConsentThenNextShowsKakaoLoginScreen() throws {
        let app = makeApp(login: .gate)
        app.launch()
        let next = element(app, "consent_continue")
        XCTAssertTrue(next.waitForExistence(timeout: launchTimeout), "consent screen not shown\n\(app.debugDescription)")
        XCTAssertFalse(text(app, containing: "복약 시간 관리").exists, "main screen visible before login")
        XCTAssertFalse(next.isEnabled, "다음 enabled with nothing checked")
        let items = ["consent_account", "consent_health_data_server_storage", "consent_external_ai_overseas_transfer"]
        for (i, id) in items.enumerated() {
            let item = element(app, id)
            scrollTo(app, item)
            XCTAssertTrue(item.waitForExistence(timeout: 10), "\(id) missing")
            item.tap()
            if i < items.count - 1 { XCTAssertFalse(next.isEnabled, "다음 enabled after \(i + 1) of 3") }
        }
        screenshot(app, "auth-01-consent-all-checked")
        scrollTo(app, next)
        waitForStableFrame(next) // a tap during the swipe's fling only stops the scroll
        XCTAssertTrue(next.isEnabled, "다음 still disabled after all three")
        next.tap()
        let kakao = element(app, "kakao_login")
        XCTAssertTrue(kakao.waitForExistence(timeout: 20), "login screen not shown\n\(app.debugDescription)")
        XCTAssertTrue(text(app, containing: "카카오로 로그인").exists)
        recordTouchTarget(kakao, "kakao_login")
        screenshot(app, "auth-02-login")
        element(app, "login_back").tap()
        XCTAssertTrue(next.waitForExistence(timeout: 10))
        scrollTo(app, next)
        XCTAssertTrue(next.isEnabled, "ticks lost after going back")
    }

    /// 내 계정 with a signed-in session: the withdrawal confirmation names what is deleted where; when the server cannot
    /// be reached nothing is deleted and the user stays signed in with an error (MVP §6.9.1, §7.1).
    func testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing() throws {
        let app = makeApp(login: .fakeSession)
        app.launch()
        let account = element(app, "tab_account")
        XCTAssertTrue(account.waitForExistence(timeout: launchTimeout), "signed-in tabs not shown\n\(app.debugDescription)")
        account.tap()
        XCTAssertTrue(element(app, "account_nickname").waitForExistence(timeout: 10))
        element(app, "account_withdraw").tap()
        let confirmText = element(app, "account_withdraw_text")
        XCTAssertTrue(confirmText.waitForExistence(timeout: 10))
        for part in ["서버: 계정·동의 기록, 질문과 답변 기록(7일), 복약 일정·기록, 등록한 질병", "이 기기: 등록한 질병",
                     "30일 안에 완전히 지워져요", "카카오 연결"] {
            XCTAssertTrue(text(app, containing: part).exists, "confirmation does not mention \(part)")
        }
        screenshot(app, "auth-03-withdraw-confirm")
        element(app, "account_withdraw_confirm").tap()
        XCTAssertTrue(text(app, containing: "탈퇴하지 못했어요").waitForExistence(timeout: 20), "no failure message\n\(app.debugDescription)")
        XCTAssertTrue(element(app, "account_nickname").exists, "signed out although nothing was deleted")
        XCTAssertTrue(element(app, "account_withdraw").exists, "withdrawal not offered again after the failure")
        screenshot(app, "auth-04-withdraw-failed-kept")
    }
}
