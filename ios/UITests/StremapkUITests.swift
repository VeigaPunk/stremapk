import XCTest

/// Uses the app as a person would, against tools/fixture/server.py: a Stremio addon with a film of
/// colour bars as MKV, HLS, a stream behind request headers, a missing one and a torrent. Debug
/// builds take `-resetState` (forget the page's storage), `-openHash #/…` (start
/// on a screen) and `-controlsStay` (the player's controls go away after a minute).
final class StremapkUITests: XCTestCase {
    private let app = XCUIApplication()
    private static let fixture = ProcessInfo.processInfo.environment["FIXTURE"] ?? "http://127.0.0.1:8792"

    override func setUp() { continueAfterFailure = false }

    override func tearDown() {
        if let run = testRun, run.failureCount > 0 { shot("FAIL-" + name.filter { $0.isLetter || $0.isNumber }) }
        XCUIDevice.shared.orientation = .portrait
    }

    private func shot(_ name: String) {
        guard let dir = ProcessInfo.processInfo.environment["SHOTS_DIR"] else { return }
        try? XCUIScreen.main.screenshot().pngRepresentation.write(to: URL(fileURLWithPath: dir).appendingPathComponent(name + ".png"))
    }

    private func pause(_ seconds: TimeInterval) { RunLoop.current.run(until: Date().addingTimeInterval(seconds)) }

    private func some(_ part: String) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS[c] %@", part)).firstMatch
    }

    @discardableResult
    private func see(_ part: String, _ wait: TimeInterval = 40, line: UInt = #line) -> XCUIElement {
        let found = some(part)
        XCTAssertTrue(found.waitForExistence(timeout: wait), "no “\(part)” on screen", line: line)
        return found
    }

    private func button(_ label: String, _ wait: TimeInterval = 20, line: UInt = #line) -> XCUIElement {
        let found = app.buttons[label].firstMatch
        XCTAssertTrue(found.waitForExistence(timeout: wait), "no button “\(label)”", line: line)
        return found
    }

    private func launch(reset: Bool = false, controlsStay: Bool = true, _ hash: String? = nil) {
        app.launchArguments = (controlsStay ? ["-controlsStay"] : []) + (reset ? ["-resetState"] : []) + (hash.map { ["-openHash", $0] } ?? [])
        app.launch()
    }

    /// The controls go away by themselves while a film plays; a tap brings them back.
    private func controls(line: UInt = #line) {
        if app.buttons["Subtitles"].exists { return }
        for _ in 0..<4 {
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.28)).tap()
            if app.buttons["Subtitles"].waitForExistence(timeout: 3) { return }
        }
        XCTFail("the controls did not come back", line: line)
    }

    /// Pauses the film, whose controls stay from then on.
    private func hold(line: UInt = #line) {
        for _ in 0..<4 {
            controls(line: line)
            if app.buttons["Play"].firstMatch.exists { return }
            let pause = app.buttons["Pause"].firstMatch
            if pause.exists, pause.isHittable { pause.tap() }
            if app.buttons["Play"].waitForExistence(timeout: 2) { return }
        }
        XCTFail("it does not pause", line: line)
    }

    /// Jumps to a part of the film. It is paused for that.
    private func jump(to part: CGFloat, line: UInt = #line) {
        hold(line: line)
        let bar = app.otherElements["seek"].firstMatch
        XCTAssertTrue(bar.waitForExistence(timeout: 10), "no seek bar", line: line)
        bar.coordinate(withNormalizedOffset: CGVector(dx: part, dy: 0.5)).tap()
        button("Play", line: line).tap()
    }

    /// Seconds played, from the clock under the seek bar.
    private func clock(line: UInt = #line) -> Int {
        controls(line: line)
        let label = app.staticTexts["time"].firstMatch.label
        let parts = label.components(separatedBy: " / ").first?.split(separator: ":").compactMap { Int($0) } ?? []
        return parts.reduce(0) { $0 * 60 + $1 }
    }

    private func plays(from start: Int = 1, _ wait: TimeInterval = 60, line: UInt = #line) {
        let end = Date().addingTimeInterval(wait)
        while Date() < end {
            if app.staticTexts["PLAYBACK FAILED"].exists { break }
            if clock(line: line) >= start { return }
            pause(1)
        }
        XCTFail("it does not play", line: line)
    }

    private func addAddon() {
        let address = (Self.fixture + "/manifest.json").addingPercentEncoding(withAllowedCharacters: .alphanumerics)!
        launch(reset: true, "#/addons?addon=" + address)
        see("Test Reels")
        // Torrentio is offered first, once.
        let no = some("Not now")
        if no.waitForExistence(timeout: 8) { no.tap(); pause(1) }
        shot("10-addon")
        let install = app.descendants(matching: .any).matching(NSPredicate(format: "label == 'Install'")).allElementsBoundByIndex.last
        install?.tap()
        pause(4)
        app.terminate()
    }

    private func openStream(_ name: String, controlsStay: Bool = true, line: UInt = #line) {
        launch(controlsStay: controlsStay, "#/detail/movie/reel1/reel1")
        see(name, 60, line: line).tap()
        XCTAssertTrue(app.buttons["Back"].waitForExistence(timeout: 40), "the player did not open", line: line)
    }

    func test1Browsing() {
        launch(reset: true)
        XCTAssertTrue(see("Add Torrentio?", 90).exists)
        shot("01-offer")
        some("Not now").tap()
        see("Board")
        pause(6)
        shot("02-board")
        app.terminate()
        launch("#/settings")
        see("Server online")
        shot("03-settings")
        app.terminate()
        launch("#/settings/help")
        see("unofficial iPhone port of Stremio Web")
        shot("04-help")
        app.terminate()
        launch("#/")
        see("Board")
        pause(3)
        XCTAssertFalse(some("Add Torrentio?").exists, "the answer was forgotten")
        app.open(URL(string: "stremio:///settings/streaming")!)
        see("127.0.0.1:11470")
        shot("05-streaming")
    }

    func test2APlainStream() {
        addAddon()
        openStream("Direct")
        plays()
        shot("20-player")
        hold()
        let stopped = clock()
        pause(3)
        XCTAssertEqual(clock(), stopped, "it goes on while paused")
        button("Forward 10 seconds").tap()
        pause(2)
        XCTAssertGreaterThanOrEqual(clock(), stopped + 8)

        button("Audio, speed and picture").tap()
        see("English")
        see("Portuguese").tap()
        button("1.5×").tap()
        button("Fill").tap()
        pause(1)
        shot("21-options")
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.2, dy: 0.5)).tap()
        controls()
        button("Subtitles").tap()
        see("EMBEDDED")
        shot("22-subtitles")
        some("French").tap()
        see("Subtitle could not be loaded")
        controls()
        button("Subtitles").tap()
        some("Spanish").tap()
        controls()
        button("Play").tap()
        pause(3)
        shot("23-outside-subtitle")
        controls()
        button("Subtitles").tap()
        pause(1)
        shot("24-chosen")
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Spanish'")).firstMatch.isSelected, "the outside subtitle was not kept")
        button("Large").tap()
        app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'English'")).firstMatch.tap()
        pause(3)
        shot("25-inside-subtitle")

        // Near the end: the page hears that it is over, and the film can start again.
        jump(to: 0.97)
        XCTAssertTrue(app.buttons["Replay"].waitForExistence(timeout: 40), "it does not end")
        shot("26-ended")
        app.buttons["Replay"].tap()
        plays(from: 2)
        controls()
        button("Back").tap()
        see("Playlist")
        shot("27-back")
    }

    func test3OtherStreams() {
        addAddon()
        openStream("Playlist")
        plays()
        controls()
        shot("30-playlist")
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Download'")).firstMatch.tap()
        see("cannot be downloaded")
        app.terminate()

        openStream("Headers", controlsStay: false)
        plays()
        // They go away by themselves here, and a tap brings them back.
        XCTAssertTrue(app.buttons["Subtitles"].waitForNonExistence(timeout: 20), "the controls stay")
        controls()
        shot("31-headers")
        app.terminate()

        openStream("Missing")
        see("PLAYBACK FAILED", 60)
        see("404")
        shot("32-missing")
        app.buttons["BACK"].tap()
        see("Playlist")
    }

    func test4ATorrentAndADownload() throws {
        guard ProcessInfo.processInfo.environment["TORRENT"] != nil else { throw XCTSkip("no seeder") }
        addAddon()
        openStream("Torrent")
        plays()
        shot("40-torrent")
        jump(to: 0.6)
        plays(from: 32)
        controls()
        button("Download").tap()
        see("Saved to Files", 60)
        shot("41-saved")
        XCUIDevice.shared.press(.home)
        pause(4)
        app.activate()
        controls()
        XCTAssertTrue(app.buttons["Play"].waitForExistence(timeout: 10), "it should have paused")
        app.buttons["Play"].tap()
        plays(from: 34)
        // It resumes where it was left, which the page keeps.
        controls()
        button("Back").tap()
        see("Playlist")
        pause(3)
        app.terminate()
        openStream("Torrent")
        plays(from: 30)
        // The clock starts where it was left, before the film does.
        plays(from: clock() + 2)
        shot("42-resumed")
    }
}
