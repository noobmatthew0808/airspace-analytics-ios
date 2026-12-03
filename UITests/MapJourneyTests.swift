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
        XCTAssertTrue(header.waitForExistence(timeout:10))
        XCTAssertTrue(app.staticTexts["BARO ALT"].exists)
        capture("02-aircraft-collapsed",app)
        header.coordinate(withNormalizedOffset:CGVector(dx:0.3,dy:0.45)).tap()
        let body=app.scrollViews["aircraft-expanded-body"].firstMatch
        XCTAssertTrue(body.waitForExistence(timeout:10),"Header tap must expand the same panel")
        XCTAssertTrue(app.staticTexts["REGISTRATION"].exists)
        capture("03-aircraft-expanded",app)
        let down=header.coordinate(withNormalizedOffset:CGVector(dx:0.45,dy:0.07))
        down.press(forDuration:0.1,thenDragTo:app.coordinate(withNormalizedOffset:CGVector(dx:0.45,dy:0.55)))
        let collapsed=NSPredicate(format:"exists == false")
        expectation(for:collapsed,evaluatedWith:body)
        waitForExpectations(timeout:10)
        let up=header.coordinate(withNormalizedOffset:CGVector(dx:0.45,dy:0.06))
        up.press(forDuration:0.1,thenDragTo:app.coordinate(withNormalizedOffset:CGVector(dx:0.45,dy:0.28)))
        XCTAssertTrue(body.waitForExistence(timeout:10),"Drag must expand the panel")
        capture("04-aircraft-drag-expanded",app)
        // A pull starting inside the scroll content at its top must collapse the panel.
        body.coordinate(withNormalizedOffset:CGVector(dx:0.5,dy:0.25)).press(forDuration:0.1,thenDragTo:app.coordinate(withNormalizedOffset:CGVector(dx:0.5,dy:0.86)))
        expectation(for:collapsed,evaluatedWith:body)
        waitForExpectations(timeout:10)
        XCTAssertTrue(header.exists)
        capture("05-scroll-pull-collapsed",app)
    }
}
