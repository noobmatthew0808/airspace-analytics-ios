import XCTest
@testable import AirspaceAnalytics
final class CoreTests:XCTestCase {
    func testLAN() throws {
        XCTAssertEqual(try LANAddress.url("http://192.168.1.2:1099/map",path:"/data/aircraft.json").absoluteString,"http://192.168.1.2:1099/map/data/aircraft.json")
        for bad in ["https://example.com","http://8.8.8.8","http://192.168.1.1.evil.test","http://192.168.01.1","http://user@192.168.1.2","http://100.64.1.1"] {XCTAssertThrowsError(try LANAddress.url(bad,path:"/"))}
    }
    func testAircraft() throws {
        let a=try XCTUnwrap(Aircraft(["hex":"AB1234","flight":"@@ TEST123  ","r":"G-TEST","t":"A388","alt_baro":"ground","dbFlags":1]))
        XCTAssertEqual(a.id,"ab1234");XCTAssertEqual(a.callsign,"TEST123");XCTAssertEqual(a.icon,"jet_quad");XCTAssertTrue(a.military);XCTAssertTrue(a.ground);XCTAssertNil(a.altitude)
        XCTAssertTrue(a.matches("test a388"));XCTAssertFalse(a.matches("test b738"))
    }
    func testTrace() {
        let p=TracePoint.parse(["timestamp":100,"trace":[[0,51,0,10000,0,0,0],[10,51.1,0.1,"ground",0,0,2]]])
        XCTAssertEqual(p.count,2);XCTAssertTrue(p[1].newLeg);XCTAssertTrue(p[1].ground)
        XCTAssertEqual(TracePoint.merge(p,p).count,2)
    }
    func testIconCategories() {
        XCTAssertEqual(AircraftIcons.classify("B789",nil),"jet_wide")
        XCTAssertEqual(AircraftIcons.classify("UNKNOWN","A7"),"helicopter")
        XCTAssertEqual(AircraftIcons.classify(nil,nil),"generic")
    }
    // Cases ported from upstream CallsignTest, AircraftIconsTest and AltitudeColorsTest.
    func testUpstreamIconCases() {
        let cases=["A20N":"jet_narrow","B38M":"jet_narrow","A359":"jet_wide","A388":"jet_quad","CRJ9":"jet_regional","AT76":"turboprop","C172":"light","EC35":"helicopter","EUFI":"fighter","C130":"turboprop","C17":"jet_quad","PAY3":"turboprop","A32X":"jet_narrow","B77F":"jet_wide"]
        for (type,expected) in cases {XCTAssertEqual(AircraftIcons.classify(type,nil),expected,type)}
    }
    func testUpstreamCallsignCases() {
        let examples:[(String?,String?)]=[("SAS123  ","SAS123"),("@@@@@@@@",nil),("        ",nil),(nil,nil),("SEABC@@@","SEABC")]
        for (input,expected) in examples {
            var raw:[String:Any]=["hex":"ab1234"]
            if let input {raw["flight"]=input}
            XCTAssertEqual(Aircraft(raw)?.callsign,expected)
        }
    }
    func testUpstreamAltitudeColor() {
        let (r,g,b)=AltitudePalette.rgb(10000,ground:false)
        XCTAssertEqual(Int((r*255).rounded()),43)
        XCTAssertEqual(Int((g*255).rounded()),238)
        XCTAssertEqual(Int((b*255).rounded()),43)
    }
    func testGroundColor() {
        let rgb=AltitudePalette.rgb(10000,ground:true);XCTAssertEqual(rgb.0,140/255.0,accuracy:0.001)
    }
}
