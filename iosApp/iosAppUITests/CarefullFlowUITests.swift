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

    /// The app never creates dose occurrences that are already past and marks old ones as no-response after 3 h, so the
    /// tests (meal times 08:00/12:00/18:00, after-meal 08:30 …) only hold before 08:30 KST. Run the app at today's 03:00
    /// KST instead: computed once per test process so relaunches inside a test share the same frame (Debug-only hook).
    private static let clockOffsetSec: Int = {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = TimeZone(identifier: "Asia/Seoul")!
        let now = Date()
        let target = cal.date(bySettingHour: 3, minute: 0, second: 0, of: now)!
        return Int(target.timeIntervalSince(now).rounded())
    }()

    private func makeApp(_ extra: [String] = [], login: Login = .off) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments += ["-CAREFULL_NAMESPACE", namespace, "-CAREFULL_CLOCK_OFFSET_SEC", String(Self.clockOffsetSec)] + extra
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

    /// Prints the frame in points so the xcodebuild log carries it as evidence; asserts the minimum height
    /// (지침 6: 56 for every control, 64 for the main button).
    private func recordTouchTarget(_ e: XCUIElement, _ id: String, min: CGFloat = 56) {
        let f = e.frame
        print("TOUCH_TARGET \(id) x=\(f.origin.x) y=\(f.origin.y) w=\(f.size.width) h=\(f.size.height) pt")
        XCTAssertGreaterThanOrEqual(f.size.height, min, "\(id) height \(f.size.height)pt < \(min)pt")
        XCTAssertGreaterThanOrEqual(f.size.width, 44, "\(id) width \(f.size.width)pt < 44pt")
    }

    /// Swipes on the screen's own scrolling area (pinned buttons and the tab bar do not scroll), else on the app.
    private func scrollTo(_ app: XCUIApplication, _ e: XCUIElement) {
        var n = 0
        while (!e.exists || !e.isHittable) && n < 40 { // at the largest text on a small phone the scroll area is only ~90pt tall
            let area = ["settings_scroll", "medication_scroll", "qa_answer_area"].map { element(app, $0) }.first { $0.exists && $0.isHittable }
            // An element above the visible area (negative y, e.g. the first dose card after a save) needs a swipe down.
            let above = e.exists && e.frame.maxY < (area?.frame.minY ?? 0)
            let target = area ?? app
            if above { target.swipeDown() } else { target.swipeUp() }
            if e.exists { waitForStableFrame(e, timeout: 3) } // isHittable while the list still moves gives "Activation point invalid"
            n += 1
        }
    }

    /// A button at the scroll area's edge reports only its visible part. Move the list in small, held drags (no fling) until
    /// the whole button is inside the scroll area: at the largest text on SE the area is only ~130pt tall, and a swipe
    /// overshoots a 71pt button every time.
    private func revealFully(_ app: XCUIApplication, _ e: XCUIElement) {
        guard let area = ["medication_scroll", "settings_scroll"].map({ element(app, $0) }).first(where: { $0.exists }) else { return }
        waitForStableFrame(e, timeout: 6)
        // A pinned bottom-bar button (save, previous step) lies outside the scroll area: there is nothing to scroll.
        if e.isHittable && !area.frame.intersects(e.frame) { return }
        for _ in 0..<30 {
            let f = e.frame, a = area.frame
            let below = f.maxY > a.maxY - 1, above = f.minY < a.minY + 1
            if !below && !above { break }
            // Move by about the distance still needed, at most 60% of the area, at least 20pt.
            let need = below ? f.maxY - a.maxY + 8 : a.minY - f.minY + 8
            let step = max(20, min(need, a.height * 0.6)) / a.height
            let (from, to): (CGFloat, CGFloat) = below ? (0.8, 0.8 - step) : (0.2, 0.2 + step)
            area.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: from))
                .press(forDuration: 0.05, thenDragTo: area.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: to)),
                       withVelocity: .slow, thenHoldForDuration: 0.3)
            waitForStableFrame(e, timeout: 6)
        }
    }

    /// Taps a bottom tab once its frame is still; retaps (logged as TAB_RETAP) if the screen did not change.
    private func selectTab(_ app: XCUIApplication, _ tab: String, until marker: String) -> Bool {
        let t = element(app, tab)
        guard t.waitForExistence(timeout: 10) else { return false }
        for attempt in 0..<3 {
            if attempt > 0 { print("TAB_RETAP \(tab) attempt=\(attempt)") }
            waitForStableFrame(t, timeout: 4)
            t.tap()
            if element(app, marker).waitForExistence(timeout: 8) { return true }
        }
        return false
    }

    /// On screen, not merely in the tree: the safety notice must be visible without scrolling (지침 10).
    private func assertOnScreen(_ app: XCUIApplication, _ id: String, _ message: String) {
        let e = element(app, id)
        XCTAssertTrue(e.waitForExistence(timeout: 10) && e.isHittable, "\(message)\n\(e.exists ? "\(e.frame)" : "missing")")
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

    /// Taps a text field and waits for the software keyboard; if the machine was too busy for the first tap to
    /// land, taps once more (logged as FOCUS_RETAP). Used only where focusing is setup, not the behaviour under test.
    private func tapToFocus(_ app: XCUIApplication, _ field: XCUIElement) {
        field.tap()
        if !app.keyboards.element.waitForExistence(timeout: 8) {
            print("FOCUS_RETAP \(field.identifier)")
            field.tap()
            _ = app.keyboards.element.waitForExistence(timeout: 8)
        }
    }

    private func type(_ app: XCUIApplication, _ id: String, _ value: String) {
        let field = element(app, id)
        XCTAssertTrue(field.waitForExistence(timeout: 20), "\(id) missing")
        // Small phones: the keyboard can cover the next field; bring it up and let the scroll settle first.
        scrollTo(app, field)
        waitForStableFrame(field, timeout: 6)
        tapToFocus(app, field)
        field.typeText(value)
    }

    /// Types, then Return (commits the time and puts the keyboard away, as a user does before the next field).
    private func typeAndCommit(_ app: XCUIApplication, _ id: String, _ value: String) {
        type(app, id, value)
        element(app, id).typeText("\n")
        _ = keyboardGone(app)
    }

    /// Software keyboard visibility. The Simulator may be set to a hardware keyboard, so a missing keyboard before
    /// the action makes the "dismissed after commit" assertion meaningless; callers assert it was visible first.
    private func keyboardGone(_ app: XCUIApplication, timeout: TimeInterval = 10) -> Bool {
        let gone = NSPredicate(format: "count == 0")
        let ex = XCTNSPredicateExpectation(predicate: gone, object: app.keyboards)
        return XCTWaiter().wait(for: [ex], timeout: timeout) == .completed
    }

    /// The medication tab's first screen (docs/ux/시니어-UX-UI-지침.md): "오늘 드실 약".
    private func homeTitle(_ app: XCUIApplication) -> XCUIElement { element(app, "today_heading") }

    /// Home → the schedule editor (새 복약 일정 추가, or 고치기 of 일정 1 with [edit]), then forward to [step]
    /// (1/3 기간, 2/3 하루에 몇 번, 3/3 알림받을 시간).
    private func openSettings(_ app: XCUIApplication, step: Int = 1, edit: Bool = false) {
        let id = edit ? "edit_schedule_1" : "add_schedule"
        let open = element(app, id)
        XCTAssertTrue(open.waitForExistence(timeout: 20), "\(id) missing")
        scrollTo(app, open)
        waitForStableFrame(open, timeout: 6) // a tap during the swipe's fling only stops the scroll
        open.tap()
        XCTAssertTrue(element(app, "settings_step").waitForExistence(timeout: 10), "settings did not open")
        if step > 1 { goToStep(app, step) }
    }

    /// Moves within settings with "다음 단계"/"이전 단계" until the step label reads "[step]/3".
    private func goToStep(_ app: XCUIApplication, _ step: Int) {
        for _ in 0..<3 {
            let label = element(app, "settings_step").label
            guard let current = Int(label.prefix(1)) else { break }
            if current == step { return }
            element(app, current < step ? "settings_next" : "settings_prev").tap()
            _ = text(app, containing: "\(current < step ? current + 1 : current - 1)/3").waitForExistence(timeout: 5)
        }
        XCTAssertTrue(element(app, "settings_step").label.hasPrefix("\(step)/3"), "not on step \(step)")
    }

    /// Settings → back to "오늘 드실 약".
    private func closeSettings(_ app: XCUIApplication) {
        let back = element(app, "settings_back")
        scrollUpTo(app, back)
        back.tap()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: 10), "home not shown after 돌아가기")
    }

    private func scrollUpTo(_ app: XCUIApplication, _ e: XCUIElement) {
        var n = 0
        while (!e.exists || !e.isHittable) && n < 40 { // at the largest text on a small phone the scroll area is only ~90pt tall
            let area = ["settings_scroll", "medication_scroll"].map { element(app, $0) }.first { $0.exists && $0.isHittable }
            if let area = area { area.swipeDown() } else { app.swipeDown() }
            n += 1
        }
    }

    /// The "복용함" check of the first (earliest) dose of today (현 2026-12-12: the only record control in the app).
    /// Checking it records 약 먹음; unchecking a checked one records 약 안 먹음 (shown as 미복용).
    private func firstTakenCheck(_ app: XCUIApplication) -> XCUIElement {
        firstElement(app, prefix: "taken_check_")
    }

    /// Regression guard for the launch crash (missing CADisableMinimumFrameDurationOnPhone): the app must come up
    /// and render the first screen with its title below the status bar.
    func testLaunchRendersMedicationScreen() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout), "home not rendered\n\(app.debugDescription)")
        XCTAssertTrue(text(app, containing: "오늘 드실 약").exists)
        let title = element(app, "medication_title") // the topmost text: it must sit below the status bar
        print("APP_TREE_BEGIN\n\(app.debugDescription)\nAPP_TREE_END")
        let statusBarBottom = app.statusBars.firstMatch.exists ? app.statusBars.firstMatch.frame.maxY : 0
        print("TITLE_FRAME y=\(title.frame.minY) h=\(title.frame.size.height) statusBarMaxY=\(statusBarBottom)")
        // Status bar height differs by device (iPhone SE 20pt, notched phones 44pt+): compare with the real one.
        XCTAssertGreaterThanOrEqual(title.frame.minY, max(statusBarBottom, 20), "title overlaps the status bar area")
        screenshot(app, "01-launch")
    }

    /// D-01: every text input must expose a meaningful accessible name (VoiceOver label) and Xcode's accessibility
    /// audit must not report "Element has no description". The visible Korean label stays on screen. The fields now sit
    /// on settings steps 2/3 (meal times) and 3/3 (alarm), so each step is audited.
    @available(iOS 17.0, *) // performAccessibilityAudit; the Simulator runtime here is iOS 26.5
    func testTextInputsExposeAccessibleNames() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout))
        var noDescription: [String] = []
        func audit() throws {
            try app.performAccessibilityAudit(for: .sufficientElementDescription) { issue in
                print("A11Y_AUDIT_ISSUE \(issue.compactDescription) element=\(issue.element?.identifier ?? "?")")
                noDescription.append(issue.compactDescription)
                return false
            }
        }
        try audit() // home: dose cards, tabs
        openSettings(app, step: 2)
        XCTAssertTrue(element(app, "dose_count_value").waitForExistence(timeout: 20), "dose count missing")
        XCTAssertTrue(element(app, "dose_count_value").label.contains("하루 1번"), "dose count label '\(element(app, "dose_count_value").label)'")
        try audit()
        element(app, "dose_count_plus").tap()
        goToStep(app, 3)
        tapStable(app, element(app, "add_time"))
        for (id, name) in [("time_0", "알림받을 시간 1"), ("time_1", "알림받을 시간 2")] {
            let field = element(app, id)
            scrollTo(app, field)
            XCTAssertTrue(field.waitForExistence(timeout: 20), "\(id) missing")
            print("A11Y_NAME \(id) label='\(field.label)' value='\(field.value as? String ?? "")'")
            XCTAssertTrue(field.label.contains(name), "\(id) accessible label '\(field.label)' lacks '\(name)'")
            XCTAssertTrue(text(app, containing: name).exists, "visible label '\(name)' missing")
        }
        XCTAssertTrue(text(app, containing: "예시:").exists, "example must be outside the fields, marked 예시")
        try audit()
        XCTAssertTrue(noDescription.isEmpty, "audit 'no description' issues: \(noDescription)")
    }

    /// D-02: at the largest Dynamic Type size, one tap on the next field after Return must focus it (meal step).
    func testLargestTextNextFieldFocusesOnFirstTapAfterReturn() throws {
        let app = makeApp(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout))
        openSettings(app, step: 2)
        tapStable(app, element(app, "dose_count_plus"))
        goToStep(app, 3)
        tapStable(app, element(app, "add_time"))
        let breakfast = element(app, "time_0")
        scrollTo(app, breakfast)
        waitForStableFrame(breakfast, timeout: 6) // a tap on a decelerating list only stops the scroll
        tapToFocus(app, breakfast)
        breakfast.typeText("21:00")
        XCTAssertFalse(keyboardGone(app, timeout: 2), "keyboard not shown (hardware keyboard connected?)")
        breakfast.typeText("\n")
        XCTAssertTrue(keyboardGone(app), "keyboard still shown after Return")
        sleep(2) // QA probe timing: let the post-keyboard layout settle before reading frames
        let next = element(app, "time_1")
        scrollTo(app, next)
        waitForStableFrame(next) // a tap while the list still decelerates only stops the scroll; measure that separately
        print("D02_BEFORE_TAP time_1 frame=\(next.frame) hittable=\(next.isHittable)")
        next.tap() // exactly one tap
        sleep(2)
        let focused = (next.value(forKey: "hasKeyboardFocus") as? Bool) ?? false
        print("D02_AFTER_TAP time_1 frame=\(next.frame) keyboards=\(app.keyboards.count) hasKeyboardFocus=\(focused)")
        XCTAssertFalse(keyboardGone(app, timeout: 5), "first tap on time_1 after Return did not focus it")
    }

    /// 현 2026-12-07: opening the alarm settings and scrolling before touching anything froze the screen. The first swipe
    /// must move (or leave a screen that already fits alone), the swipe back must return to the same place, and the
    /// buttons must still answer afterwards. Cause: the "아래에 더 있어요" hint used to resize the scroll area (reproduced at text size XXXL).
    private func assertFirstScrollInSettingsDoesNotFreeze(_ extra: [String]) {
        let app = makeApp(extra)
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout))
        openSettings(app)
        let area = element(app, "settings_scroll")
        let step = element(app, "settings_step")
        XCTAssertTrue(area.waitForExistence(timeout: 10) && step.waitForExistence(timeout: 10))
        waitForStableFrame(step, timeout: 6)
        let top = step.frame.minY
        let hintBefore = element(app, "more_below").exists
        area.swipeUp()
        waitForStableFrame(step, timeout: 6)
        let afterUp = step.frame.minY
        print("SETTINGS_FIRST_SCROLL \(extra.last ?? "default") top=\(top) afterSwipeUp=\(afterUp) hintBefore=\(hintBefore) hintAfter=\(element(app, "more_below").exists)")
        // The hint says there is more below: the first swipe must then really move the content (not snap back to the top).
        if hintBefore { XCTAssertNotEqual(afterUp, top, "hint promised more below but the first swipe did not move the screen") }
        area.swipeDown()
        waitForStableFrame(step, timeout: 6)
        XCTAssertEqual(step.frame.minY, top, accuracy: 1, "swipe back did not return to the top")
        // The screen still answers: the next step opens with one tap.
        let next = element(app, "settings_next")
        XCTAssertTrue(next.isHittable, "next button not reachable after scrolling")
        next.tap()
        XCTAssertTrue(text(app, containing: "2/3").waitForExistence(timeout: 10), "screen frozen: next step did not open")
        app.terminate()
    }

    func testFirstScrollInSettingsDoesNotFreeze() throws {
        assertFirstScrollInSettingsDoesNotFreeze([])
    }

    func testFirstScrollInSettingsDoesNotFreezeAtLargeText() throws {
        assertFirstScrollInSettingsDoesNotFreeze(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityL"])
    }

    /// Step 1 is only a little taller than the screen at some text sizes: try each, the hint must never promise a scroll
    /// the screen then refuses.
    func testFirstScrollInSettingsAtEveryTextSize() throws {
        for size in ["XL", "XXL", "XXXL", "AccessibilityM", "AccessibilityXL"] {
            namespace = "ui-" + UUID().uuidString.prefix(12).lowercased()
            assertFirstScrollInSettingsDoesNotFreeze(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategory" + size])
        }
    }

    /// No 119 button on settings (현 2026-12-07), and the field being typed in is not covered by the keyboard.
    /// Smallest phone, largest text.
    func testSettingsHasNo119ButtonAndFocusedFieldVisibleWhileTyping() throws {
        let app = makeApp(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout))
        openSettings(app, step: 2)
        XCTAssertFalse(element(app, "settings_call_119").exists, "119 button must not exist (settings)")
        tapStable(app, element(app, "dose_count_plus"))
        goToStep(app, 3)
        tapStable(app, element(app, "add_time"))
        for id in ["time_0", "time_1"] {
            let field = element(app, id)
            scrollTo(app, field)
            waitForStableFrame(field, timeout: 6)
            tapToFocus(app, field)
            field.typeText("1")
            XCTAssertFalse(keyboardGone(app, timeout: 2), "keyboard not shown (hardware keyboard connected?)")
            sleep(1)
            print("SETTINGS_TYPING \(id) field=\(field.frame) keyboard=\(app.keyboards.element.frame)")
            XCTAssertFalse(element(app, "settings_call_119").exists, "119 button must not exist while typing in \(id)")
            XCTAssertTrue(field.isHittable, "focused field \(id) is covered while typing: \(field.frame)")
            field.typeText("\n")
            _ = keyboardGone(app)
        }
    }

    /// Largest accessibility text size: records frames (whether Compose follows Dynamic Type is observed, not assumed),
    /// checks touch targets stay >= 56pt (지침 6) and that the offset label does not overlap its field or the mode rows.
    func testLargestAccessibilityTextSizeKeepsTargetsUsable() throws {
        let app = makeApp(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
        app.launch()
        let title = homeTitle(app)
        XCTAssertTrue(title.waitForExistence(timeout: launchTimeout), "title not rendered at largest text size")
        print("LARGE_TEXT title h=\(title.frame.size.height) w=\(title.frame.size.width) pt")
        XCTAssertFalse(element(app, "medication_call_119").exists, "119 button must not exist at largest text size")
        XCTAssertFalse(element(app, "medication_disclaimer").exists, "safety notice moved to 내 정보 (medication)")
        screenshot(app, "06-large-text-top")
        openSettings(app, step: 3)
        let save = element(app, "save")
        XCTAssertTrue(save.waitForExistence(timeout: 10) && save.isHittable, "save button not reachable at largest text size")
        recordTouchTarget(save, "save_large_text", min: 56)
        screenshot(app, "07-large-text-save")

        let field = element(app, "time_0")
        let label = element(app, "time_0_label")
        scrollTo(app, field)
        XCTAssertTrue(label.waitForExistence(timeout: 10), "time label missing")
        print("LARGE_TEXT_LAYOUT label=\(label.frame) field=\(field.frame)")
        XCTAssertLessThanOrEqual(label.frame.maxY, field.frame.minY, "time label overlaps its field")
        screenshot(app, "08-large-text-time-label")
    }

    /// Settings 1/3 → 2/3 meal times → 3/3 after-meal 30 min (기본값) → save → today's cards → a result straight from the card.
    func testAfterMealFlowSavesScheduleAndRecordsResult() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout))
        XCTAssertFalse(element(app, "medication_disclaimer").exists, "safety notice must not be pinned on medication")
        XCTAssertFalse(element(app, "medication_disclaimer_full").exists, "safety notice must not be on medication")
        XCTAssertFalse(element(app, "medication_call_119").exists, "119 button must not exist (medication)")

        openSettings(app)
        XCTAssertTrue(element(app, "period_no_end").exists, "period step missing")
        goToStep(app, 2)
        XCTAssertTrue(element(app, "dose_count_value").label.contains("하루 1번"), "default is one dose a day")
        element(app, "dose_count_plus").tap()
        element(app, "dose_count_plus").tap()
        XCTAssertTrue(element(app, "dose_count_value").label.contains("하루 3번"), "dose count did not reach 3")
        goToStep(app, 3)
        XCTAssertTrue(element(app, "time_0").exists && !element(app, "time_1").exists, "one time field to start with")
        XCTAssertFalse(text(app, containing: "식사").exists, "time fields are not tied to meals")
        tapStable(app, element(app, "add_time"))
        tapStable(app, element(app, "add_time"))
        XCTAssertFalse(element(app, "add_time").exists, "no more times than doses")
        typeAndCommit(app, "time_0", "08:30")
        typeAndCommit(app, "time_1", "12:30")
        type(app, "time_2", "18:30")
        XCTAssertFalse(keyboardGone(app, timeout: 2), "keyboard was not shown while typing (hardware keyboard connected?)")
        element(app, "time_2").typeText("\n") // Return/Done commits the time
        XCTAssertTrue(keyboardGone(app), "keyboard still shown after committing the time with Done")
        screenshot(app, "02-inputs")

        // Committing via the Save button must also dismiss an open keyboard.
        tapToFocus(app, element(app, "time_2"))
        XCTAssertFalse(keyboardGone(app, timeout: 2), "keyboard not shown for the time field")
        let save = element(app, "save")
        recordTouchTarget(save, "save", min: 64)
        save.tap()
        XCTAssertTrue(keyboardGone(app), "keyboard still shown after Save")
        XCTAssertTrue(text(app, containing: "저장했어요.").waitForExistence(timeout: 20), "save success message missing")
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: 10), "saving must return to the schedule list")
        for t in ["08:30", "12:30", "18:30"] {
            let e = text(app, containing: "\(t) 미복용")
            scrollTo(app, e)
            XCTAssertTrue(e.waitForExistence(timeout: 10), "occurrence \(t) not scheduled")
        }
        screenshot(app, "03-saved-today")

        let check = firstTakenCheck(app)
        scrollTo(app, check)
        XCTAssertTrue(check.waitForExistence(timeout: 10), "복용함 check missing")
        revealFully(app, check)
        recordTouchTarget(check, "taken_check", min: 56)
        XCTAssertFalse(firstElement(app, prefix: "result_").exists, "the old three result buttons are gone")
        XCTAssertFalse(text(app, containing: "08:30 복용함").exists, "showing the list recorded something")
        screenshot(app, "04-result-choices")

        tapStable(app, firstTakenCheck(app))
        XCTAssertTrue(text(app, containing: "기록했어요.").waitForExistence(timeout: 20), "result success message missing")
        let responded = text(app, containing: "08:30 복용함")
        scrollTo(app, responded)
        XCTAssertTrue(responded.exists, "08:30 not shown as 복용함")
        XCTAssertTrue(text(app, containing: "12:30 미복용").exists, "other doses must stay 미복용")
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
        // The list can still move while it settles (e.g. right after returning from settings): find it again and show all of it.
        scrollTo(app, e)
        revealFully(app, e)
        e.tap()
    }

    /// Process restart: terminate (SIGKILL-equivalent for the app process), confirm it is gone, launch a new process.
    private func restart(_ app: XCUIApplication) {
        app.terminate()
        XCTAssertEqual(app.state, .notRunning, "app process still alive after terminate")
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout), "relaunch did not render")
    }

    /// 2/3 choose the doses a day (▲), 3/3 add that many "알림받을 시간" with 시간 추가 and type them.
    private func enterDoseTimes(_ app: XCUIApplication, _ times: [String]) {
        goToStep(app, 2)
        for _ in 1..<times.count { tapStable(app, element(app, "dose_count_plus")) }
        goToStep(app, 3)
        for _ in 1..<times.count { tapStable(app, element(app, "add_time")) }
        for (i, t) in times.enumerated() { typeAndCommit(app, "time_\(i)", t) } // the pinned buttons move while the keyboard goes down
    }

    private func enterScheduleAndSave(_ app: XCUIApplication) {
        openSettings(app)
        enterDoseTimes(app, ["08:30", "12:30", "18:30"])
        tapStable(app, element(app, "save"))
        XCTAssertTrue(text(app, containing: "저장했어요.").waitForExistence(timeout: 20), "save success message missing")
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: 10), "saving must return to the schedule list")
    }

    private func checkFirstDoseTaken(_ app: XCUIApplication, message: String) {
        tapStable(app, firstTakenCheck(app))
        XCTAssertTrue(text(app, containing: message).waitForExistence(timeout: 20), "'\(message)' missing")
    }

    /// The three "알림받을 시간" (3/3) as the settings show them after a restart ("" when empty).
    private func savedSettings(_ app: XCUIApplication) -> [String] {
        openSettings(app, step: 3, edit: true)
        let times = (0..<3).map { element(app, "time_\($0)").exists ? fieldValue(app, "time_\($0)") : "" }
        closeSettings(app)
        return times
    }

    func testRestartKeepsMealTimesAlarmTodayAndTheChosenResult() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout))
        enterScheduleAndSave(app)
        checkFirstDoseTaken(app, message: "기록했어요.")
        XCTAssertTrue(text(app, containing: "08:30 복용함").exists)
        screenshot(app, "10-before-restart")

        restart(app)
        XCTAssertEqual(savedSettings(app), ["08:30", "12:30", "18:30"])
        let responded = text(app, containing: "08:30 복용함")
        scrollTo(app, responded)
        XCTAssertTrue(responded.waitForExistence(timeout: 20), "taken result lost after restart")
        for t in ["12:30", "18:30"] {
            let e = text(app, containing: "\(t) 미복용")
            scrollTo(app, e)
            XCTAssertTrue(e.exists, "unanswered occurrence \(t) must stay scheduled")
        }
        XCTAssertFalse(text(app, containing: "12:30 복용함").exists)
        screenshot(app, "11-after-restart")

        // uncheck the same dose: it asks first; 그대로 두기 keeps it, 체크 풀기 records 약 안 먹음. Restart: the latest value wins.
        tapStable(app, firstTakenCheck(app))
        XCTAssertTrue(element(app, "uncheck_confirm_text").waitForExistence(timeout: 10), "unchecking must ask first")
        tapStable(app, element(app, "cancel_uncheck"))
        XCTAssertTrue(text(app, containing: "08:30 복용함").exists, "그대로 두기 must keep 복용함")
        tapStable(app, firstTakenCheck(app))
        tapStable(app, element(app, "confirm_uncheck"))
        XCTAssertTrue(text(app, containing: "기록했어요.").waitForExistence(timeout: 20))
        restart(app)
        let changed = text(app, containing: "08:30 미복용")
        scrollTo(app, changed)
        XCTAssertTrue(changed.waitForExistence(timeout: 20), "skipped result lost after restart")
    }

    func testInjectedStorageFailureShowsErrorNeverSuccessAndRestartKeepsThePreviousValue() throws {
        let app = makeApp(["-CAREFULL_FAIL_ONCE", "record_result:record_history"])
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout))
        enterScheduleAndSave(app) // the armed fault only matches a result write, so saving works
        tapStable(app, firstTakenCheck(app))
        XCTAssertTrue(text(app, containing: "기록하지 못했어요.").waitForExistence(timeout: 20), "failure message missing")
        XCTAssertFalse(text(app, containing: "기록했어요.").exists, "success shown for a failed write")
        XCTAssertFalse(text(app, containing: "08:30 복용함").exists, "result shown although the write failed")
        screenshot(app, "12-injected-failure")

        // the app (new process, no fault armed) still shows the previous value; the same action then works
        app.terminate()
        let again = makeApp()
        again.launch()
        XCTAssertTrue(homeTitle(again).waitForExistence(timeout: launchTimeout))
        XCTAssertTrue(text(again, containing: "08:30 미복용").waitForExistence(timeout: 20), "previous value lost")
        XCTAssertFalse(text(again, containing: "08:30 복용함").exists)
        checkFirstDoseTaken(again, message: "기록했어요.")
    }

    func testPostCommitSafetyFailureStopsWritingAndRestartShowsTheCommittedResult() throws {
        let app = makeApp(["-CAREFULL_FAIL_ONCE", "record_result:after_commit"])
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout))
        enterScheduleAndSave(app)
        tapStable(app, firstTakenCheck(app))
        XCTAssertTrue(text(app, containing: "안전하게 저장할 수 없어").waitForExistence(timeout: 20), "unavailable message missing")
        XCTAssertFalse(text(app, containing: "기록했어요.").exists, "success shown although storage became unavailable")
        XCTAssertFalse(firstTakenCheck(app).isEnabled, "the 복용함 check must stay disabled")
        let add = element(app, "add_schedule")
        scrollTo(app, add)
        XCTAssertFalse(add.isEnabled, "writes must stay disabled: no new schedule")
        let edit = element(app, "edit_schedule_1")
        scrollTo(app, edit)
        XCTAssertFalse(edit.isEnabled, "writes must stay disabled: no editing")
        screenshot(app, "13-committed-unavailable")

        app.terminate()
        let again = makeApp()
        again.launch()
        let responded = text(again, containing: "08:30 복용함")
        XCTAssertTrue(responded.waitForExistence(timeout: launchTimeout), "the committed action must be durable after restart")
    }

    func testLostKeyShowsUnavailableAndNeverCreatesNewData() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout))
        enterScheduleAndSave(app)
        app.terminate()

        let lost = makeApp(["-CAREFULL_REMOVE_KEY", "1"])
        lost.launch()
        XCTAssertTrue(text(lost, containing: "안전하게 저장할 수 없어").waitForExistence(timeout: launchTimeout), "unavailable message missing")
        XCTAssertFalse(text(lost, containing: "오늘 예정된 알람이 없어요.").exists, "an empty-state claim would be false")
        let add = element(lost, "add_schedule")
        scrollTo(lost, add)
        XCTAssertFalse(add.isEnabled, "adding a schedule must be disabled")
        XCTAssertFalse(text(lost, containing: "저장했어요.").exists)
        let delete = element(lost, "delete_all")
        scrollTo(lost, delete)
        XCTAssertFalse(delete.isEnabled)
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
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout))
        enterScheduleAndSave(app)
        checkFirstDoseTaken(app, message: "기록했어요.")

        tapStable(app, element(app, "delete_all"))
        XCTAssertTrue(text(app, containing: "되돌릴 수 없어요").exists, "the confirmation must say it cannot be undone")
        tapStable(app, element(app, "cancel_delete"))
        restart(app)
        XCTAssertTrue(text(app, containing: "08:30 복용함").waitForExistence(timeout: 20), "cancelled delete must keep data")
        XCTAssertEqual(savedSettings(app)[0], "08:30")

        tapStable(app, element(app, "delete_all"))
        tapStable(app, element(app, "confirm_delete"))
        XCTAssertTrue(text(app, containing: "모든 기록을 지웠어요.").waitForExistence(timeout: 20))
        restart(app)
        XCTAssertTrue(text(app, containing: "오늘 예정된 알람이 없어요.").waitForExistence(timeout: 20), "data came back after delete+restart")
        let empty = element(app, "empty_schedules")
        scrollTo(app, empty)
        XCTAssertTrue(empty.exists, "no schedule is left after delete+restart")
        XCTAssertFalse(element(app, "edit_schedule_1").exists, "the deleted schedule must not come back")
        XCTAssertFalse(text(app, containing: "08:30 약").exists)
        screenshot(app, "15-after-delete-restart")
    }

    /// Voice Q&A by text (2026-11-30): symptom follow-up questions, the follow-up answer reaching the real relay, and the
    /// answer area staying usable while the text field is open. Needs Secrets.xcconfig (relay). The "내 질환" and
    /// "지난 대화" buttons were removed (현 2026-12-14).
    func testQaSymptomFollowUp() throws {
        let app = makeApp(login: .fakeSession)
        app.launch()
        let tab = element(app, "tab_qa")
        XCTAssertTrue(tab.waitForExistence(timeout: launchTimeout))
        tab.tap()
        XCTAssertTrue(element(app, "qa_answer_area").waitForExistence(timeout: 20))
        XCTAssertFalse(element(app, "qa_conditions").exists, "내 질환 removed")
        XCTAssertFalse(element(app, "qa_history").exists, "지난 대화 removed")

        element(app, "qa_type").tap()
        type(app, "qa_text_input", "요즘 자꾸 어지러운데 혈압 때문일까?")
        screenshot(app, "qa-02-typing")
        let area = element(app, "qa_answer_area")
        print("ANSWER_AREA_TYPING h=\(area.frame.size.height)")
        XCTAssertGreaterThanOrEqual(area.frame.size.height, 60, "answer area collapsed while typing")
        XCTAssertFalse(element(app, "qa_disclaimer").exists, "Q&A notice moved to 내 정보")
        XCTAssertFalse(element(app, "qa_call_119").exists, "119 button must not exist (Q&A)")
        element(app, "qa_send").tap()
        // The Korean IME can swallow the first tap while it commits the last syllable: tap again if nothing started.
        // The chat list scrolls to the newest line, so a long answer can push the question out of the composed items:
        // the sent signal is the send button folding away, not qa_question.
        if !element(app, "qa_send").waitForNonExistence(timeout: 5) { element(app, "qa_send").tap() }
        XCTAssertTrue(text(app, containing: "언제부터").waitForExistence(timeout: 90), "no follow-up questions\n\(app.debugDescription)")
        screenshot(app, "qa-03-follow-up")
        // 대화 기록 모두 지우기 (현 2026-12-14): offered once a conversation exists; asks first, 취소 keeps everything
        XCTAssertTrue(element(app, "qa_delete_all").waitForExistence(timeout: 30), "delete-all button")
        // The answer scrolls to its newest line; the notice must stay on screen (지침 10).
        XCTAssertFalse(element(app, "qa_disclaimer").exists, "Q&A notice moved to 내 정보")
        XCTAssertFalse(element(app, "qa_call_119").exists, "119 button must not exist under the answer (Q&A)")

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

    /// 현 2026-12-07: no "읽어 주기" / "그만 읽기" buttons and no reading switch on 건강 질문; a typed question's answer
    /// still shows. (Auto read-aloud after a voice question stays; the Simulator cannot ask by voice.)
    /// Needs Secrets.xcconfig (relay).
    func testQaAnswerHasNoReadAloudControls() throws {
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
        XCTAssertTrue(element(app, "qa_line_0").waitForExistence(timeout: 120), "no answer shown\n\(app.debugDescription)")
        sleep(3)
        for id in ["qa_read", "qa_stop_reading", "qa_reading_toggle"] {
            XCTAssertFalse(element(app, id).exists, "\(id) must not exist on 건강 질문")
        }
        screenshot(app, "qa-tts-01-answer")
    }

    /// 내 정보 > 앱 사용시 유의사항 at the largest text size: both notices in full, under the title.
    func testAccountShowsAppUsageNoticeAtLargestText() throws {
        let app = makeApp(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"], login: .fakeSession)
        app.launch()
        XCTAssertTrue(selectTab(app, "tab_account", until: "account_nickname"), "내 정보 tab did not open")
        let title = element(app, "app_usage_notice_title")
        scrollTo(app, title)
        XCTAssertTrue(title.waitForExistence(timeout: 10), "앱 사용시 유의사항 missing")
        XCTAssertEqual(title.label, "앱 사용시 유의사항")
        let med = element(app, "app_usage_notice_medication")
        scrollTo(app, med)
        XCTAssertTrue(med.waitForExistence(timeout: 10) && med.label.contains("이 앱은 위험한 수치나 응급 상황을 감지하지 않습니다."), "medication notice missing")
        XCTAssertTrue(med.label.contains("의료기관 또는 119에 연락하세요."))
        let qa0 = element(app, "app_usage_notice_qa_0")
        scrollTo(app, qa0)
        XCTAssertTrue(qa0.waitForExistence(timeout: 10) && qa0.label.contains("AI는 진단하거나 처방을 바꾸지 않아요."), "Q&A notice missing")
        let qa1 = element(app, "app_usage_notice_qa_1")
        scrollTo(app, qa1)
        XCTAssertTrue(qa1.waitForExistence(timeout: 10) && qa1.label.contains("약과 치료는 의료진과 상의하세요."), "Q&A notice 2nd sentence missing")
        screenshot(app, "account-usage-notice")
    }

    /// Login gate (MVP §6.1, project decision 2026-12-04): with a relay and no stored session the app opens on the
    /// consent screen; "다음" stays off until all three required items are checked, then leads to the Kakao login
    /// screen; the top-left "돌아가기" goes back with the ticks kept. No network is used (the relay URL is never contacted).
    func testConsentThenNextShowsKakaoLoginScreen() throws {
        let app = makeApp(login: .gate)
        app.launch()
        let next = element(app, "consent_continue")
        XCTAssertTrue(next.waitForExistence(timeout: launchTimeout), "consent screen not shown\n\(app.debugDescription)")
        XCTAssertFalse(homeTitle(app).exists, "main screen visible before login")
        XCTAssertFalse(next.isEnabled, "다음 enabled with nothing checked")
        let items = ["consent_account", "consent_health_data_server_storage", "consent_external_ai_overseas_transfer"]
        for (i, id) in items.enumerated() {
            let item = element(app, id)
            scrollTo(app, item)
            XCTAssertTrue(item.waitForExistence(timeout: 10), "\(id) missing")
            waitForStableFrame(item) // a tap during the swipe's fling only stops the scroll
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

    /// 내 정보 tab with a signed-in session: the withdrawal confirmation names what is deleted where; when the server cannot
    /// be reached nothing is deleted and the user stays signed in with an error (MVP §6.9.1, §7.1).
    func testWithdrawConfirmationListsWhatIsDeletedAndOfflineDeletesNothing() throws {
        let app = makeApp(login: .fakeSession)
        app.launch()
        let account = element(app, "tab_account")
        XCTAssertTrue(account.waitForExistence(timeout: launchTimeout), "signed-in tabs not shown\n\(app.debugDescription)")
        account.tap()
        XCTAssertTrue(element(app, "account_nickname").waitForExistence(timeout: 10))
        XCTAssertEqual(element(app, "account_title").label, "내 정보", "screen title must match the tab name")
        element(app, "account_withdraw").tap()
        let confirmText = element(app, "account_withdraw_text")
        XCTAssertTrue(confirmText.waitForExistence(timeout: 10))
        for part in ["서버: 계정·동의 기록, 질문과 답변 기록(7일), 복약 일정·기록", "이 기기: 복약 일정·기록, 질문과 답변 기록, 복약 알림",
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
    // ---- 여러 복약 일정 (multi-schedule 2026-12-11, AC-01/02/04/07) ------------------------------------------------

    /// AC-01 + AC-02 + AC-04: no 알람 설정 바꾸기; empty list; add a schedule; add a second one; the list shows both; deleting
    /// the second asks first, then removes it and keeps the first.
    func testAddTwoSchedulesThenDeleteOneKeepsTheOther() throws {
        let app = makeApp()
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout))
        XCTAssertFalse(text(app, containing: "알람 설정 바꾸기").exists, "알람 설정 바꾸기 is replaced by the schedule list")
        XCTAssertFalse(element(app, "open_alarm_settings").exists)
        let empty = element(app, "empty_schedules")
        scrollTo(app, empty)
        XCTAssertTrue(empty.exists && text(app, containing: "아직 복약 일정이 없어요").exists, "empty list text")
        XCTAssertTrue(element(app, "add_schedule").exists)
        screenshot(app, "20-schedules-empty")

        enterScheduleAndSave(app) // 일정 1: 08:30 12:30 18:30
        XCTAssertTrue(text(app, containing: "저장했어요.").exists, "the list shows the saved message")
        let first = element(app, "schedule_title_1")
        scrollTo(app, first)
        XCTAssertTrue(first.exists && first.label.contains("일정 1 · "), "일정 1 title '\(first.label)'")
        XCTAssertTrue(element(app, "schedule_times_1").label.contains("08:30"), "times line")

        openSettings(app)
        XCTAssertTrue(text(app, containing: "새 복약 일정").exists, "the editor says it adds a new schedule")
        enterDoseTimes(app, ["20:00"])
        tapStable(app, element(app, "save"))
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: 20), "saving returns to the list")
        let second = element(app, "schedule_title_2")
        scrollTo(app, second)
        XCTAssertTrue(second.waitForExistence(timeout: 10) && second.label.contains("일정 2 · "), "일정 2 title")
        XCTAssertTrue(element(app, "schedule_card_1").exists, "the first schedule is still there")
        XCTAssertTrue(element(app, "schedule_times_1").label.contains("12:30"), "the first schedule did not change")
        screenshot(app, "21-schedules-two")

        let delete = element(app, "delete_schedule_2")
        tapStable(app, delete)
        let ask = element(app, "delete_schedule_text")
        XCTAssertTrue(ask.waitForExistence(timeout: 10), "the delete asks first")
        XCTAssertTrue(ask.label.contains("알람이 더 이상 울리지 않아요") && ask.label.contains("오늘 목록에서도 사라지고"), "confirm text '\(ask.label)'")
        screenshot(app, "22-schedule-delete-confirm")
        tapStable(app, element(app, "cancel_delete_schedule"))
        XCTAssertTrue(element(app, "schedule_card_2").exists, "cancel keeps the schedule")
        tapStable(app, element(app, "delete_schedule_2"))
        tapStable(app, element(app, "confirm_delete_schedule"))
        XCTAssertTrue(text(app, containing: "일정을 지웠어요").waitForExistence(timeout: 20), "delete message")
        XCTAssertFalse(element(app, "schedule_card_2").exists, "the deleted schedule is gone from the list")
        XCTAssertTrue(element(app, "schedule_card_1").exists, "the other schedule stays")
        screenshot(app, "23-schedules-after-delete")
    }

    /// AC-07: at the largest text size the schedule card's buttons are reachable and not cut off.
    func testScheduleCardButtonsStayUsableAtLargestText() throws {
        let app = makeApp(["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"])
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout))
        enterScheduleAndSave(app)
        let edit = element(app, "edit_schedule_1")
        scrollTo(app, edit)
        revealFully(app, edit)
        recordTouchTarget(edit, "edit_schedule_1_xxxl")
        let delete = element(app, "delete_schedule_1")
        scrollTo(app, delete)
        revealFully(app, delete)
        recordTouchTarget(delete, "delete_schedule_1_xxxl")
        let screen = app.windows.firstMatch.frame
        for (id, e) in [("edit", edit), ("delete", delete)] {
            XCTAssertGreaterThanOrEqual(e.frame.minX, screen.minX, "\(id) cut off on the left")
            XCTAssertLessThanOrEqual(e.frame.maxX, screen.maxX, "\(id) cut off on the right")
        }
        XCTAssertLessThan(edit.frame.maxY, delete.frame.minY, "buttons are stacked, the second below the first")
        screenshot(app, "24-schedule-card-xxxl")
        tapStable(app, delete)
        let confirm = element(app, "confirm_delete_schedule")
        scrollTo(app, confirm)
        XCTAssertTrue(confirm.waitForExistence(timeout: 10))
        revealFully(app, confirm)
        recordTouchTarget(confirm, "confirm_delete_schedule_xxxl")
        screenshot(app, "25-schedule-confirm-xxxl")
    }

    // ---- senior UI evidence (docs/ux/시니어-UX-UI-지침.md 지침 5: smallest device, largest text) ----------------------

    /// Saves PNGs of the main screens to $SENIOR_UI_SHOTS (pass TEST_RUNNER_SENIOR_UI_SHOTS to xcodebuild); file names
    /// start with $SENIOR_UI_TAG (device and text size). SENIOR_UI_LARGE=1 launches at the largest accessibility size.
    /// Without SENIOR_UI_SHOTS the screenshots are kept only as test attachments.
    func testSeniorUiScreenshots() throws {
        let env = ProcessInfo.processInfo.environment
        let dir = env["SENIOR_UI_SHOTS"] ?? ""
        let tag = env["SENIOR_UI_TAG"] ?? "shot"
        let large = env["SENIOR_UI_LARGE"] == "1"
        let app = makeApp(large ? ["-UIPreferredContentSizeCategoryName", "UICTContentSizeCategoryAccessibilityXXXL"] : [], login: .fakeSession)
        app.launch()
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: launchTimeout), "home not shown\n\(app.debugDescription)")
        if !dir.isEmpty { try FileManager.default.createDirectory(atPath: dir, withIntermediateDirectories: true) }
        func save(_ name: String) {
            sleep(1)
            screenshot(app, "\(tag)-\(name)")
            guard !dir.isEmpty else { return }
            let url = URL(fileURLWithPath: dir).appendingPathComponent("\(tag)-\(name).png")
            do { try app.screenshot().pngRepresentation.write(to: url) } catch { XCTFail("could not write \(url): \(error)") }
            print("SENIOR_SHOT \(url.path)")
        }
        save("01-medication-empty")
        openSettings(app)
        save("02-settings-1-period")
        goToStep(app, 2)
        save("03-settings-2-dose-count")
        element(app, "dose_count_plus").tap()
        element(app, "dose_count_plus").tap()
        goToStep(app, 3)
        tapStable(app, element(app, "add_time"))
        tapStable(app, element(app, "add_time"))
        type(app, "time_0", "08:30")
        save("03b-settings-times-keyboard") // keyboard up
        element(app, "time_0").typeText("\n")
        _ = keyboardGone(app)
        typeAndCommit(app, "time_1", "12:30")
        typeAndCommit(app, "time_2", "18:30")
        save("04-settings-3-times")
        save("05-settings-3-bottom")
        tapStable(app, element(app, "save"))
        XCTAssertTrue(text(app, containing: "저장했어요.").waitForExistence(timeout: 20))
        XCTAssertTrue(homeTitle(app).waitForExistence(timeout: 10), "saving must return to the schedule list")
        save("06-medication-saved")
        save("07-medication-today")
        scrollTo(app, element(app, "schedule_card_1"))
        save("07b-medication-schedule-list")
        scrollTo(app, element(app, "delete_all"))
        save("07c-medication-bottom")
        scrollUpTo(app, element(app, "today_heading"))
        tapStable(app, firstTakenCheck(app))
        XCTAssertTrue(text(app, containing: "기록했어요.").waitForExistence(timeout: 20))
        save("08-medication-recorded")
        XCTAssertTrue(selectTab(app, "tab_qa", until: "qa_answer_area"), "건강 질문 tab did not open")
        save("09-qa")
        XCTAssertTrue(selectTab(app, "tab_account", until: "account_nickname"), "내 정보 tab did not open")
        save("10-my-info")
        scrollTo(app, element(app, "app_usage_notice_qa_1"))
        save("11-my-info-usage-notice")
    }
}
