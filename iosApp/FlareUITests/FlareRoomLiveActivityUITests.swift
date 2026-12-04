import XCTest

final class FlareRoomLiveActivityUITests: XCTestCase {
  override func setUpWithError() throws {
    continueAfterFailure = false
  }

  /// End-to-end UI test on a Dynamic Island iPhone Simulator:
  /// 1. Launches Flare and enters BTC Trade screen
  /// 2. Starts a live collaborative room (hitting live.mcxross.xyz)
  /// 3. Backgrounds to Home Screen to verify SpringBoard renders the Dynamic Island Live Activity
  /// 4. Expands the Dynamic Island, captures screenshots, and taps to deep-link back into Flare
  /// 5. Leaves the room and verifies the Dynamic Island Live Activity disappears cleanly
  @MainActor
  func testLiveRoomDynamicIslandEndToEnd() throws {
    let app = XCUIApplication()
    app.launch()

    // Dismiss first-install intro or onboarding welcome if shown on fresh simulator state.
    let skipIntro = app.buttons["Skip intro"]
    if skipIntro.waitForExistence(timeout: 4) {
      skipIntro.tap()
    }
    let explore = app.buttons["Explore markets"]
    if explore.waitForExistence(timeout: 4) {
      explore.tap()
    }

    // Open BTC market from Markets.
    let btcText = app.staticTexts["BTC"].firstMatch
    XCTAssertTrue(
      btcText.waitForExistence(timeout: 20),
      "Expected BTC market row to load in Markets"
    )
    btcText.tap()

    // Open Live Room sheet from Trade header.
    let roomButton = app.buttons["Start or join live room"]
    let manageRoomButton = app.buttons["Manage live room"]
    let hasRoomTrigger =
      roomButton.waitForExistence(timeout: 15) || manageRoomButton.waitForExistence(timeout: 2)
    XCTAssertTrue(hasRoomTrigger, "Expected live room button in Trade header")

    if roomButton.exists {
      roomButton.tap()
      let startButton = app.buttons["Start BTC room"]
      XCTAssertTrue(
        startButton.waitForExistence(timeout: 10),
        "Expected 'Start BTC room' button inside room sheet"
      )
      startButton.tap()
    }

    // Wait until the live room is connected (Trade header switches to "Manage live room").
    XCTAssertTrue(
      manageRoomButton.waitForExistence(timeout: 20),
      "Expected room to connect and show 'Manage live room' in Trade header"
    )

    // Allow a beat for ActivityKit to register the Live Activity with SpringBoard.
    Thread.sleep(forTimeInterval: 1.5)

    // Press Home so iOS renders the Compact Dynamic Island Live Activity on SpringBoard.
    XCUIDevice.shared.press(.home)
    let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
    XCTAssertTrue(springboard.wait(for: .runningForeground, timeout: 10))
    Thread.sleep(forTimeInterval: 1.2)

    // Verify Dynamic Island displays the BTC Live Activity.
    let islandBtc = springboard.descendants(matching: .any)
      .matching(NSPredicate(format: "label CONTAINS[c] 'BTC'"))
      .firstMatch
    let compactAttachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    compactAttachment.name = "DynamicIsland_Compact_BTC_Room"
    compactAttachment.lifetime = .keepAlways
    add(compactAttachment)

    XCTAssertTrue(
      islandBtc.waitForExistence(timeout: 10),
      "Expected SpringBoard Dynamic Island to show active BTC room Live Activity"
    )

    // Long-press the Dynamic Island pill to expand it and verify live controls appear.
    islandBtc.press(forDuration: 1.0)
    Thread.sleep(forTimeInterval: 0.8)

    let expandedAttachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    expandedAttachment.name = "DynamicIsland_Expanded_BTC_Room"
    expandedAttachment.lifetime = .keepAlways
    add(expandedAttachment)

    let micControl = springboard.buttons.matching(
      NSPredicate(format: "label CONTAINS[c] 'microphone'")
    ).firstMatch
    XCTAssertTrue(
      micControl.waitForExistence(timeout: 5),
      "Expected interactive microphone toggle in Expanded Dynamic Island"
    )

    // Collapse Expanded Island, then pull down Notification Center / Cover Sheet from the
    // top-left status bar (clear of the Dynamic Island pill) to verify & capture Lock Screen banner.
    springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.55)).tap()
    Thread.sleep(forTimeInterval: 0.6)
    let topLeftEdge = springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.12, dy: 0.005))
    let bottomArea = springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.12, dy: 0.85))
    topLeftEdge.press(
      forDuration: 0.01,
      thenDragTo: bottomArea,
      withVelocity: .fast,
      thenHoldForDuration: 0.0
    )
    Thread.sleep(forTimeInterval: 1.0)

    let lockScreenBanner = springboard.descendants(matching: .any)
      .matching(NSPredicate(format: "label CONTAINS[c] 'BTC Room'"))
      .firstMatch
    let lockScreenAttachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    lockScreenAttachment.name = "LockScreen_Banner_BTC_Room"
    lockScreenAttachment.lifetime = .keepAlways
    add(lockScreenAttachment)

    XCTAssertTrue(
      lockScreenBanner.waitForExistence(timeout: 6),
      "Expected Lock Screen Cover Sheet to show 'BTC Room' Live Activity banner"
    )

    // Tap the Lock Screen Live Activity banner to verify deep-linking straight back into Flare.
    lockScreenBanner.tap()
    XCTAssertTrue(
      app.wait(for: .runningForeground, timeout: 10),
      "Tapping Live Activity should return directly to Flare"
    )

    // Leave the room cleanly and verify the Live Activity disappears from SpringBoard.
    XCTAssertTrue(manageRoomButton.waitForExistence(timeout: 10))
    manageRoomButton.tap()

    let leaveButton = app.buttons["Leave room"]
    XCTAssertTrue(leaveButton.waitForExistence(timeout: 8))
    leaveButton.tap()

    XCTAssertTrue(
      roomButton.waitForExistence(timeout: 10),
      "Leaving room should return Trade header to idle room icon"
    )
    Thread.sleep(forTimeInterval: 1.0)

    XCUIDevice.shared.press(.home)
    XCTAssertTrue(springboard.wait(for: .runningForeground, timeout: 10))
    Thread.sleep(forTimeInterval: 1.0)

    let dismissedAttachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
    dismissedAttachment.name = "DynamicIsland_Dismissed_After_Leave"
    dismissedAttachment.lifetime = .keepAlways
    add(dismissedAttachment)

    XCTAssertFalse(
      islandBtc.exists,
      "Dynamic Island Live Activity should dismiss immediately after leaving the room"
    )
  }
}
