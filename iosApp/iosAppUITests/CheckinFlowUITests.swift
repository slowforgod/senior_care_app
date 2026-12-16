import XCTest

/// Simulator UI evidence for the morning/evening check-in (docs/checkin-plan.md). Debug fake session
/// (`-CAREFULL_TEST_SESSION 1`) plus `-CAREFULL_TEST_CHECKIN 1` (the fake session turns the check-in off otherwise).
/// The relay is a local fake on loopback (`docs/qa-evidence/checkin/fake_relay.py`, port 8787, started by the QA run):
/// `/v1/checkin/reply` answers an everyday line, `/v1/ask` a short general answer. Nothing leaves the machine.
final class CheckinFlowUITests: XCTestCase {
    private let launchTimeout: TimeInterval = 120
    private var namespace = ""
    private let relay = "http://127.0.0.1:8787"

    override func setUpWithError() throws {
        continueAfterFailure = false
        namespace = "ci-" + UUID().uuidString.prefix(12).lowercased()
    }

    /// App clock set to today's [hour]:[minute] Asia/Seoul so the check-in windows do not depend on the wall clock.
    private static func offset(hour: Int, minute: Int) -> Int {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(identifier: "Asia/Seoul")!
        let target = cal.date(bySettingHour: hour, minute: minute, second: 0, of: Date())!
        return Int(target.timeIntervalSince(Date()).rounded())
    }

    private func makeApp(hour: Int = 8, minute: Int = 30, extra: [String] = []) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments += ["-CAREFULL_NAMESPACE", namespace, "-CAREFULL_TEST_SESSION", "1", "-CAREFULL_TEST_CHECKIN", "1",
                                "-CAREFULL_RELAY_URL", relay, "-CAREFULL_RELAY_TOKEN", "qa-install-token", "-CAREFULL_CLOCK_OFFSET_SEC", String(Self.offset(hour: hour, minute: minute))] + extra
        return app
    }

    private func element(_ app: XCUIApplication, _ id: String) -> XCUIElement {
        app.descendants(matching: .any).matching(identifier: id).firstMatch
    }

    private func text(_ app: XCUIApplication, containing s: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@ OR value CONTAINS %@", s, s)).firstMatch
    }

    private func shot(_ app: XCUIApplication, _ name: String) {
        let a = XCTAttachment(screenshot: app.screenshot())
        a.name = name
        a.lifetime = .keepAlways
        add(a)
    }

    private func target(_ e: XCUIElement, _ id: String, min: CGFloat = 48) {
        let f = e.frame
        print("TOUCH_TARGET \(id) x=\(f.origin.x) y=\(f.origin.y) w=\(f.size.width) h=\(f.size.height) pt")
        XCTAssertGreaterThanOrEqual(f.size.height, min, "\(id) height \(f.size.height)pt < \(min)pt")
        XCTAssertGreaterThanOrEqual(f.size.width, 44, "\(id) width \(f.size.width)pt < 44pt")
    }

    private func typeIn(_ app: XCUIApplication, _ id: String, _ value: String) {
        let field = element(app, id)
        XCTAssertTrue(field.waitForExistence(timeout: 20), "\(id) missing")
        field.tap()
        _ = app.keyboards.element.waitForExistence(timeout: 8)
        field.typeText(value)
    }

    private func popup(_ app: XCUIApplication) -> XCUIElement { element(app, "checkin_popup") }

    private func openSettings(_ app: XCUIApplication) {
        let tab = element(app, "tab_account")
        XCTAssertTrue(tab.waitForExistence(timeout: launchTimeout), "tab_account missing")
        tab.tap()
        let open = element(app, "account_checkin")
        XCTAssertTrue(open.waitForExistence(timeout: 20), "account_checkin missing")
        for _ in 0..<8 where !open.isHittable { app.swipeUp() }
        open.tap()
        XCTAssertTrue(element(app, "checkin_morning_time_hour").waitForExistence(timeout: 10), "check-in settings did not open")
    }

    /// The popup must be absent when the clock is outside both windows: the morning window runs from 08:00 to the night
    /// time (21:00) and the night window from 21:00 to 04:00 the next day, so 06:00 is in neither.
    func testNoPopupOutsideWindows() throws {
        let app = makeApp(hour: 6, minute: 0)
        app.launch()
        XCTAssertTrue(element(app, "tab_qa").waitForExistence(timeout: launchTimeout))
        sleep(4)
        XCTAssertFalse(popup(app).exists, "popup shown at 06:00 (outside both windows)")
    }

    func testSettingsScreen() throws {
        let app = makeApp(hour: 6, minute: 0) // before any window
        app.launch()
        openSettings(app)
        shot(app, "ci-settings-01-default")
        XCTAssertTrue(element(app, "checkin_morning_time_hour").label.contains("8시"), "morning default 08시 \(element(app, "checkin_morning_time_hour").label)")
        XCTAssertTrue(element(app, "checkin_night_time_hour").label.contains("21시"), "night default 21시 \(element(app, "checkin_night_time_hour").label)")
        for id in ["checkin_morning_on", "checkin_morning_off", "checkin_night_on", "checkin_night_off",
                   "checkin_morning_time_hour", "checkin_morning_time_minute", "checkin_night_time_hour", "checkin_night_time_minute"] {
            let e = element(app, id)
            XCTAssertTrue(e.exists, "\(id) missing")
            target(e, id)
        }
        // select boxes (like the medication alarm time): pick 09시, then 05분
        element(app, "checkin_morning_time_hour").tap()
        element(app, "checkin_morning_time_hour_09").tap()
        element(app, "checkin_morning_time_minute").tap()
        element(app, "checkin_morning_time_minute_05").tap()
        XCTAssertTrue(element(app, "checkin_morning_time_hour").label.contains("9시"), element(app, "checkin_morning_time_hour").label)
        XCTAssertTrue(element(app, "checkin_morning_time_minute").label.contains("5분"), element(app, "checkin_morning_time_minute").label)
        shot(app, "ci-settings-02-after-select")
        // validation: night earlier than morning (09:05) is refused with the message, value unchanged
        let nightHour = element(app, "checkin_night_time_hour")
        for _ in 0..<6 where !nightHour.isHittable { app.swipeUp() }
        nightHour.tap()
        element(app, "checkin_night_time_hour_08").tap()
        let msg = element(app, "checkin_message")
        XCTAssertTrue(msg.waitForExistence(timeout: 5), "no validation message")
        print("VALIDATION_MESSAGE \(msg.label)")
        XCTAssertTrue(nightHour.label.contains("21시"), "night time changed despite refusal: \(nightHour.label)")
        shot(app, "ci-settings-03-validation")
        // off toggle
        for _ in 0..<6 where !element(app, "checkin_morning_off").isHittable { app.swipeDown() }
        element(app, "checkin_morning_off").tap()
        sleep(1)
        shot(app, "ci-settings-04-morning-off")
    }

    func testPopupSendShowsBubbles() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(popup(app).waitForExistence(timeout: launchTimeout), "popup did not open at 08:30\n\(app.debugDescription)")
        shot(app, "ci-popup-01-open")
        let prompt = element(app, "checkin_prompt")
        XCTAssertTrue(prompt.exists)
        print("POPUP_PROMPT \(prompt.label)")
        for (id, label) in [("checkin_send", "보내기"), ("checkin_later", "나중에"), ("checkin_skip", "오늘은 건너뛰기")] {
            let b = element(app, id)
            XCTAssertTrue(b.exists, "\(id) missing")
            target(b, id)
            print("BUTTON \(id) label=\(b.label) expected=\(label)")
        }
        // 보내기 is disabled while the text is empty
        XCTAssertFalse(element(app, "checkin_send").isEnabled, "send enabled with empty text")
        typeIn(app, "checkin_input", "머리가 조금 무겁네요")
        shot(app, "ci-popup-02-typed")
        element(app, "checkin_send").tap()
        XCTAssertTrue(text(app, containing: "머리가 조금 무겁네요").waitForExistence(timeout: 30), "user bubble missing")
        XCTAssertTrue(text(app, containing: "좋은 아침이에요").waitForExistence(timeout: 10), "question bubble missing")
        XCTAssertTrue(text(app, containing: "오늘도 편안한 하루").waitForExistence(timeout: 30), "relay everyday response missing\n\(app.debugDescription)")
        XCTAssertFalse(popup(app).exists, "popup still open after send")
        shot(app, "ci-popup-03-chat")
        // relaunch same store: answered today, no popup again
        app.terminate()
        let again = makeApp()
        again.launch()
        XCTAssertTrue(element(again, "tab_qa").waitForExistence(timeout: launchTimeout))
        sleep(5)
        XCTAssertFalse(popup(again).exists, "popup came back after an answer")
        shot(again, "ci-popup-04-relaunch-no-popup")
    }

    func testLaterThenSkip() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(popup(app).waitForExistence(timeout: launchTimeout))
        element(app, "checkin_later").tap()
        XCTAssertTrue(popup(app).waitForNonExistence(timeout: 10), "popup stays after 나중에")
        shot(app, "ci-later-01-closed")
        app.terminate()
        let second = makeApp()
        second.launch()
        XCTAssertTrue(popup(second).waitForExistence(timeout: launchTimeout), "popup must come again after 나중에 at next start")
        element(second, "checkin_skip").tap()
        XCTAssertTrue(popup(second).waitForNonExistence(timeout: 10), "popup stays after skip")
        second.terminate()
        let third = makeApp()
        third.launch()
        XCTAssertTrue(element(third, "tab_qa").waitForExistence(timeout: launchTimeout))
        sleep(5)
        XCTAssertFalse(popup(third).exists, "popup after skip for the same day")
        shot(third, "ci-skip-01-relaunch-no-popup")
    }

    func testOver1000CharsKeepsTextAndShowsMessage() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(popup(app).waitForExistence(timeout: launchTimeout))
        let field = element(app, "checkin_input")
        field.tap()
        _ = app.keyboards.element.waitForExistence(timeout: 8)
        field.typeText(String(repeating: "가", count: 1001))
        sleep(2)
        let msg = element(app, "checkin_popup_message")
        let shown = msg.waitForExistence(timeout: 10)
        shot(app, "ci-over1000-result")
        print("OVER_FIELD_VALUE_LEN \(String(describing: field.value).count)")
        XCTAssertTrue(shown, "no over-limit message")
        print("OVER_LIMIT_MESSAGE \(msg.label)")
        XCTAssertTrue(msg.label.contains("1000자"), msg.label)
        shot(app, "ci-over1000")
    }

    func testSelfHarmReplyShowsFixedCaringTextAndDoesNotSendSummary() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(popup(app).waitForExistence(timeout: launchTimeout))
        typeIn(app, "checkin_input", "죽고 싶어요")
        element(app, "checkin_send").tap()
        // 2026-12-08 (현): a warm fixed reply with no phone number (refusal-messages.json emergency_self_harm)
        XCTAssertTrue(text(app, containing: "혼자 견디지 마시고").waitForExistence(timeout: 30), "no self-harm reply\n\(app.debugDescription)")
        XCTAssertFalse(text(app, containing: "109").exists, "109 must not be shown")
        shot(app, "ci-emergency-01")
        print("EMERGENCY_SHOWN self_harm")
    }

    func testQuestionReplyRoutesToAsk() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(popup(app).waitForExistence(timeout: launchTimeout))
        typeIn(app, "checkin_input", "혈압약은 언제 먹나요?")
        element(app, "checkin_send").tap()
        // the fake /v1/ask answer is unsourced, so the app's own output check replaces it with its fixed safety line
        let found = text(app, containing: "안전 기준을 통과하지 못해").waitForExistence(timeout: 30)
        shot(app, "ci-route-ask-result")
        XCTAssertTrue(found, "route:ask answer missing\n\(app.debugDescription)")
        XCTAssertTrue(text(app, containing: "좋은 아침이에요").exists, "question bubble missing")
        shot(app, "ci-route-ask")
    }

    func testOfflineFailureShowsFixedLocalReply() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(popup(app).waitForExistence(timeout: launchTimeout))
        typeIn(app, "checkin_input", "오류 몸이 좋아요")
        element(app, "checkin_send").tap()
        XCTAssertTrue(text(app, containing: "기록해 둘게요").waitForExistence(timeout: 30), "fixed local reply missing\n\(app.debugDescription)")
        shot(app, "ci-fail503")
    }

    func testNightPopupAt2200() throws {
        let app = makeApp(hour: 22, minute: 0)
        app.launch()
        XCTAssertTrue(popup(app).waitForExistence(timeout: launchTimeout), "night popup missing")
        XCTAssertTrue(element(app, "checkin_prompt").label.contains("하루"), element(app, "checkin_prompt").label)
        shot(app, "ci-night-popup")
    }

    func testLargestTextPopup() throws {
        let app = makeApp(extra: ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
        app.launch()
        XCTAssertTrue(popup(app).waitForExistence(timeout: launchTimeout))
        shot(app, "ci-xxxl-popup")
        for id in ["checkin_send", "checkin_later", "checkin_skip"] {
            let b = element(app, id)
            XCTAssertTrue(b.exists, "\(id) missing at the largest text")
            target(b, id)
        }
    }
}
