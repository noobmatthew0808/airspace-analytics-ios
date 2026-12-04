import XCTest
final class MapJourneyTests:XCTestCase{
    override func setUpWithError()throws{continueAfterFailure=false}
    func capture(_ name:String,_ app:XCUIApplication){
        let screenshot=XCTAttachment(screenshot:app.screenshot())
        screenshot.name=name;screenshot.lifetime = .keepAlways;add(screenshot)
    }
    func testMapSelectionAndPanelJourney()throws{
        let app=XCUIApplication()
        app.launchArguments=["-sky-map-fixture"]
        app.launch()
        let marker=app.descendants(matching:.any).matching(identifier:"plane-4400f3").firstMatch
        XCTAssertTrue(marker.waitForExistence(timeout:30),"Fixture aircraft not visible")
        capture("01-map",app)
        marker.tap()
        let header=app.descendants(matching:.any).matching(identifier:"aircraft-header").firstMatch
        guard header.waitForExistence(timeout:10) else{
            capture("failure-aircraft-selection",app)
            XCTFail("Aircraft panel did not open after selection: "+app.debugDescription)
            return
        }
        XCTAssertTrue(app.staticTexts["BARO ALT"].exists)
        XCTAssertTrue(app.staticTexts["REG"].exists)
        XCTAssertTrue(app.staticTexts["SPEED"].exists)
        XCTAssertEqual(app.staticTexts["compact-aircraft-route"].label,"ARN – LGW")
        capture("02-aircraft-collapsed",app)
        let registration=app.buttons["aircraft-registration-tile"]
        XCTAssertTrue(registration.exists)
        registration.tap()
        XCTAssertTrue(app.buttons["Done"].waitForExistence(timeout:5))
        capture("02b-registration",app)
        app.buttons["Done"].tap()
        header.coordinate(withNormalizedOffset:CGVector(dx:0.5,dy:0.06)).press(forDuration:0.1,thenDragTo:app.coordinate(withNormalizedOffset:CGVector(dx:0.5,dy:0.22)))
        let body=app.scrollViews["aircraft-expanded-body"].firstMatch
        XCTAssertTrue(body.waitForExistence(timeout:10),"Header tap must expand the same panel")
        XCTAssertTrue(app.staticTexts["REGISTRATION"].exists)
        XCTAssertTrue(app.staticTexts["CALLSIGN"].exists)
        XCTAssertTrue(app.staticTexts["ROUTE"].exists)
        XCTAssertTrue(app.staticTexts["MODEL"].exists)
        XCTAssertTrue(app.staticTexts["SQUAWK"].exists)
        XCTAssertFalse(app.staticTexts["GEOMETRIC ALT."].exists)
        XCTAssertEqual(app.staticTexts.matching(identifier:"compact-aircraft-route").count,1)
        capture("03-aircraft-expanded",app)
        let grabber=app.descendants(matching:.any).matching(identifier:"aircraft-grabber").firstMatch
        XCTAssertTrue(grabber.exists)
        let expandedTop=grabber.frame.minY
        let down=grabber.coordinate(withNormalizedOffset:CGVector(dx:0.45,dy:0.5))
        down.press(forDuration:0.1,thenDragTo:app.coordinate(withNormalizedOffset:CGVector(dx:0.45,dy:0.55)))
        // The detail view remains mounted for animation; check that the panel actually moves down.
        let collapsedBody=app.scrollViews["aircraft-collapsed-body"].firstMatch
        let collapsed=NSPredicate { _,_ in collapsedBody.exists && grabber.exists && grabber.frame.minY > expandedTop+100 }
        expectation(for:collapsed,evaluatedWith:collapsedBody)
        waitForExpectations(timeout:10)
        capture("03b-header-drag-collapsed",app)
        let up=grabber.coordinate(withNormalizedOffset:CGVector(dx:0.45,dy:0.5))
        up.press(forDuration:0.1,thenDragTo:app.coordinate(withNormalizedOffset:CGVector(dx:0.45,dy:0.28)))
        XCTAssertTrue(body.waitForExistence(timeout:10),"Drag must expand the panel")
        XCTAssertTrue(body.isHittable)
        XCTAssertEqual(grabber.frame.minY,expandedTop,accuracy:30)
        capture("04-aircraft-drag-expanded",app)
        // Scroll to the bottom repeatedly, including the overscroll edge.
        // Ordinary scrolling must not switch detents.
        body.swipeUp()
        body.swipeUp()
        XCTAssertTrue(body.exists)
        XCTAssertEqual(grabber.frame.minY,expandedTop,accuracy:30)
        capture("04b-bottom-rebound",app)
        // Return to the top using short, slow pulls. Unlike a single
        // arbitrary drag, this verifies the header actually reached the top.
        let callsign=app.staticTexts["CALLSIGN"]
        for _ in 0..<18 {
            if callsign.isHittable && callsign.frame.minY>expandedTop+30{break}
            let start=body.coordinate(withNormalizedOffset:CGVector(dx:0.5,dy:0.35))
            let end=start.withOffset(CGVector(dx:0,dy:40))
            start.press(forDuration:0.05,thenDragTo:end,withVelocity:.slow,thenHoldForDuration:0)
            XCTAssertTrue(body.exists,"Ordinary short return must not collapse")
        }
        XCTAssertTrue(callsign.isHittable,"Header should be visible before intentional collapse")
        XCTAssertTrue(body.exists)
        // A long deliberate pull inside the content must still collapse.
        body.coordinate(withNormalizedOffset:CGVector(dx:0.5,dy:0.25)).press(forDuration:0.1,thenDragTo:app.coordinate(withNormalizedOffset:CGVector(dx:0.5,dy:0.86)))
        expectation(for:collapsed,evaluatedWith:collapsedBody)
        waitForExpectations(timeout:10)
        XCTAssertTrue(header.exists)
        capture("05-scroll-pull-collapsed",app)
        let second=app.descendants(matching:.any).matching(identifier:"plane-400001").firstMatch
        XCTAssertTrue(second.waitForExistence(timeout:10))
        second.tap()
        let secondRoute=app.staticTexts["compact-aircraft-route"]
        let correct=NSPredicate(format:"label == %@", "ARN – LHR")
        expectation(for:correct,evaluatedWith:secondRoute)
        waitForExpectations(timeout:5)
        XCTAssertTrue(app.staticTexts["BAW783C"].exists)
        capture("06-second-aircraft",app)
        header.coordinate(withNormalizedOffset:CGVector(dx:0.25,dy:0.18)).tap()
        XCTAssertTrue(body.waitForExistence(timeout:10),"Header tap must expand after switching aircraft")
    }
}
