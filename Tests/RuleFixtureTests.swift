import XCTest
@testable import AirspaceAnalytics
final class RuleFixtureTests:XCTestCase {
    func testSharedUpstreamCases()throws {
        let fixture=#"""
{
  "about": "Shared rule-matching cases. sky-alert (Go) and sky-app (Kotlin) both run these, so the two matchers can't drift apart. sky-app copies this file with tools/sync-rule-cases.sh. Aircraft are aircraft.json objects; \"_route\" is the route the route API would give.",
  "aircraft": {
    "hercules": {
      "hex": "4AB123", "flight": "SVF881  ", "r": "84-0001", "t": "C130", "desc": "LOCKHEED C-130 Hercules",
      "squawk": "7700", "emergency": "general", "alt_baro": 800, "gs": 280.5, "dbFlags": 1,
      "category": "A5", "type": "adsb_icao", "lat": 58.4, "lon": 15.6
    },
    "ryanair": {
      "hex": "4d222b", "flight": "RYR9PP", "r": "9H-QEO", "t": "B738", "desc": "BOEING 737-800",
      "squawk": "1000", "emergency": "none", "alt_baro": 37000, "gs": 452, "category": "A3", "type": "adsb_icao",
      "_route": { "plausible": true, "airports": [
        { "icao": "ESGG", "iata": "GOT", "countryiso2": "SE" },
        { "icao": "LEMG", "iata": "AGP", "countryiso2": "ES" }
      ] }
    },
    "taxiing": {
      "hex": "4ac9e1", "flight": "SAS1421", "r": "SE-ROM", "t": "A20N", "alt_baro": "ground", "gs": 12,
      "dbFlags": 6, "type": "mlat"
    },
    "unknown": { "hex": "~2a0b1c", "type": "tisb_other" }
  },
  "cases": [
    { "name": "type is one of (case-insensitive)", "match": { "op": "all", "items": [{ "field": "type", "cmp": "in", "value": ["A400", "c130"] }] },
      "want": { "hercules": true, "ryanair": false, "taxiing": false, "unknown": false } },
    { "name": "eq with a single string", "match": { "op": "all", "items": [{ "field": "reg", "cmp": "eq", "value": "se-rom" }] },
      "want": { "hercules": false, "ryanair": false, "taxiing": true, "unknown": false } },
    { "name": "glob", "match": { "op": "all", "items": [{ "field": "reg", "cmp": "glob", "value": "9h-*" }] },
      "want": { "hercules": false, "ryanair": true, "taxiing": false, "unknown": false } },
    { "name": "glob is anchored and dots are literal", "match": { "op": "all", "items": [{ "field": "reg", "cmp": "glob", "value": "9H.QEO" }] },
      "want": { "hercules": false, "ryanair": false, "taxiing": false, "unknown": false } },
    { "name": "glob question mark", "match": { "op": "all", "items": [{ "field": "callsign", "cmp": "glob", "value": ["SVF88?", "XXX*"] }] },
      "want": { "hercules": true, "ryanair": false, "taxiing": false, "unknown": false } },
    { "name": "contains any value", "match": { "op": "all", "items": [{ "field": "desc", "cmp": "contains", "value": ["hercules", "airbus"] }] },
      "want": { "hercules": true, "ryanair": false, "taxiing": false, "unknown": false } },
    { "name": "callsign regex (case-insensitive, trimmed)", "match": { "op": "all", "items": [{ "field": "callsign", "cmp": "regex", "value": "^svf\\d+$" }] },
      "want": { "hercules": true, "ryanair": false, "taxiing": false, "unknown": false } },
    { "name": "operator from the callsign", "match": { "op": "all", "items": [{ "field": "operator", "cmp": "in", "value": ["RYR", "SAS"] }] },
      "want": { "hercules": false, "ryanair": true, "taxiing": true, "unknown": false } },
    { "name": "hex is lowercased", "match": { "op": "all", "items": [{ "field": "hex", "cmp": "eq", "value": "4ab123" }] },
      "want": { "hercules": true, "ryanair": false, "taxiing": false, "unknown": false } },
    { "name": "hex range with between", "match": { "op": "all", "items": [{ "field": "hex", "cmp": "between", "value": ["4a8000", "4affff"] }] },
      "want": { "hercules": true, "ryanair": false, "taxiing": true, "unknown": false } },
    { "name": "squawk between", "match": { "op": "all", "items": [{ "field": "squawk", "cmp": "between", "value": ["7000", "7777"] }] },
      "want": { "hercules": true, "ryanair": false, "taxiing": false, "unknown": false } },
    { "name": "nested any", "match": { "op": "all", "items": [
        { "field": "military", "cmp": "is" },
        { "op": "any", "items": [
          { "field": "squawk", "cmp": "in", "value": ["7500", "7600", "7700"] },
          { "field": "alt", "cmp": "lt", "value": 1000 } ] } ] },
      "want": { "hercules": true, "ryanair": false, "taxiing": false, "unknown": false } },
    { "name": "missing value never matches", "match": { "op": "all", "items": [{ "field": "alt", "cmp": "lt", "value": 100000 }] },
      "want": { "hercules": true, "ryanair": true, "taxiing": false, "unknown": false } },
    { "name": "not around a missing value matches", "match": { "op": "all", "not": true, "items": [{ "field": "squawk", "cmp": "eq", "value": "7700" }] },
      "want": { "hercules": false, "ryanair": true, "taxiing": true, "unknown": true } },
    { "name": "negated condition", "match": { "op": "all", "items": [{ "field": "type", "cmp": "eq", "value": "B738", "not": true }] },
      "want": { "hercules": true, "ryanair": false, "taxiing": true, "unknown": true } },
    { "name": "alt between with reversed bounds", "match": { "op": "any", "items": [{ "field": "alt", "cmp": "between", "value": [40000, 30000] }] },
      "want": { "hercules": false, "ryanair": true, "taxiing": false, "unknown": false } },
    { "name": "number comparisons", "match": { "op": "all", "items": [
        { "field": "gs", "cmp": "gte", "value": 280.5 }, { "field": "gs", "cmp": "lte", "value": 452 },
        { "field": "gs", "cmp": "gt", "value": 100 } ] },
      "want": { "hercules": true, "ryanair": true, "taxiing": false, "unknown": false } },
    { "name": "number eq", "match": { "op": "all", "items": [{ "field": "gs", "cmp": "eq", "value": 12 }] },
      "want": { "hercules": false, "ryanair": false, "taxiing": true, "unknown": false } },
    { "name": "on ground", "match": { "op": "all", "items": [{ "field": "on_ground", "cmp": "is" }] },
      "want": { "hercules": false, "ryanair": false, "taxiing": true, "unknown": false } },
    { "name": "bool is false", "match": { "op": "all", "items": [{ "field": "military", "cmp": "is", "value": false }] },
      "want": { "hercules": false, "ryanair": true, "taxiing": true, "unknown": true } },
    { "name": "db flags", "match": { "op": "any", "items": [{ "field": "interesting", "cmp": "is" }, { "field": "pia", "cmp": "is" }] },
      "want": { "hercules": false, "ryanair": false, "taxiing": true, "unknown": false } },
    { "name": "ladd", "match": { "op": "all", "items": [{ "field": "ladd", "cmp": "is" }] },
      "want": { "hercules": false, "ryanair": false, "taxiing": false, "unknown": false } },
    { "name": "emergency active", "match": { "op": "all", "items": [{ "field": "emergency_active", "cmp": "is", "value": true }] },
      "want": { "hercules": true, "ryanair": false, "taxiing": false, "unknown": false } },
    { "name": "emergency field", "match": { "op": "all", "items": [{ "field": "emergency", "cmp": "eq", "value": "none" }] },
      "want": { "hercules": false, "ryanair": true, "taxiing": false, "unknown": false } },
    { "name": "exists false", "match": { "op": "all", "items": [{ "field": "reg", "cmp": "exists", "value": false }] },
      "want": { "hercules": false, "ryanair": false, "taxiing": false, "unknown": true } },
    { "name": "number exists", "match": { "op": "all", "items": [{ "field": "alt", "cmp": "exists" }] },
      "want": { "hercules": true, "ryanair": true, "taxiing": false, "unknown": false } },
    { "name": "source and category", "match": { "op": "any", "items": [
        { "field": "source", "cmp": "glob", "value": "tisb_*" }, { "field": "category", "cmp": "eq", "value": "A5" } ] },
      "want": { "hercules": true, "ryanair": false, "taxiing": false, "unknown": true } },
    { "name": "route fields", "match": { "op": "all", "items": [
        { "field": "origin", "cmp": "eq", "value": "ESGG" }, { "field": "destination_country", "cmp": "eq", "value": "es" },
        { "field": "origin_country", "cmp": "eq", "value": "SE" }, { "field": "destination", "cmp": "glob", "value": "LE*" },
        { "field": "route", "cmp": "eq", "value": "ESGG-LEMG" }, { "field": "route_plausible", "cmp": "is" } ] },
      "want": { "hercules": false, "ryanair": true, "taxiing": false, "unknown": false } },
    { "name": "no route: route fields are missing", "match": { "op": "all", "not": true, "items": [{ "field": "route", "cmp": "exists" }] },
      "want": { "hercules": true, "ryanair": false, "taxiing": true, "unknown": true } },
    { "name": "route contains an ICAO code", "match": { "op": "all", "items": [{ "field": "route", "cmp": "contains", "value": "ESGG" }] },
      "want": { "hercules": false, "ryanair": true, "taxiing": false, "unknown": false } },
    { "name": "route contains an IATA code", "match": { "op": "all", "items": [{ "field": "route", "cmp": "contains", "value": "agp" }] },
      "want": { "hercules": false, "ryanair": true, "taxiing": false, "unknown": false } },
    { "name": "route glob on IATA codes", "match": { "op": "all", "items": [{ "field": "route", "cmp": "glob", "value": "GOT-*" }] },
      "want": { "hercules": false, "ryanair": true, "taxiing": false, "unknown": false } },
    { "name": "route codes are not mixed", "match": { "op": "all", "items": [{ "field": "route", "cmp": "eq", "value": "ESGG-AGP" }] },
      "want": { "hercules": false, "ryanair": false, "taxiing": false, "unknown": false } },
    { "name": "origin by IATA code", "match": { "op": "all", "items": [{ "field": "origin", "cmp": "eq", "value": "GOT" }] },
      "want": { "hercules": false, "ryanair": true, "taxiing": false, "unknown": false } },
    { "name": "destination by ICAO or IATA code", "match": { "op": "all", "items": [{ "field": "destination", "cmp": "in", "value": ["LEMG", "ARN"] }] },
      "want": { "hercules": false, "ryanair": true, "taxiing": false, "unknown": false } },
    { "name": "not origin by IATA code", "match": { "op": "all", "items": [{ "field": "origin", "cmp": "eq", "not": true, "value": "GOT" }] },
      "want": { "hercules": true, "ryanair": false, "taxiing": true, "unknown": true } }
  ],
  "invalid": [
    { "name": "unknown field", "match": { "op": "all", "items": [{ "field": "colour", "cmp": "eq", "value": "red" }] } },
    { "name": "unknown op", "match": { "op": "xor", "items": [{ "field": "military", "cmp": "is" }] } },
    { "name": "empty group", "match": { "op": "all", "items": [] } },
    { "name": "group and condition at once", "match": { "op": "all", "field": "type", "items": [{ "field": "military", "cmp": "is" }] } },
    { "name": "bad regex", "match": { "op": "all", "items": [{ "field": "callsign", "cmp": "regex", "value": "(" }] } },
    { "name": "number needs a number", "match": { "op": "all", "items": [{ "field": "alt", "cmp": "lt", "value": "low" }] } },
    { "name": "between needs two", "match": { "op": "all", "items": [{ "field": "squawk", "cmp": "between", "value": ["7000"] }] } },
    { "name": "text compare on a bool", "match": { "op": "all", "items": [{ "field": "military", "cmp": "eq", "value": "yes" }] } },
    { "name": "empty value", "match": { "op": "all", "items": [{ "field": "type", "cmp": "in", "value": ["", " "] }] } },
    { "name": "too deep", "match": { "op": "all", "items": [{ "op": "all", "items": [{ "op": "all", "items": [{ "op": "all", "items": [{ "op": "all", "items": [{ "field": "military", "cmp": "is" }] }] }] }] }] } }
  ]
}
"""#
        let data=try XCTUnwrap(try JSONSerialization.jsonObject(with:Data(fixture.utf8)) as? [String:Any])
        let planes=try XCTUnwrap(data["aircraft"] as? [String:[String:Any]])
        for item in try XCTUnwrap(data["cases"] as? [[String:Any]]) {
            let matcher=try AdvancedRules.compile(try XCTUnwrap(item["match"] as? [String:Any]))
            let want=try XCTUnwrap(item["want"] as? [String:Bool])
            for (key,value) in want {
                let raw=try XCTUnwrap(planes[key]);let a=try XCTUnwrap(Aircraft(raw))
                XCTAssertEqual(matcher(RuleContext(aircraft:a,route:raw["_route"] as? [String:Any])),value,"\(item["name"] ?? "") / \(key)")
            }
        }
        for item in try XCTUnwrap(data["invalid"] as? [[String:Any]]) {
            XCTAssertThrowsError(try AdvancedRules.compile(try XCTUnwrap(item["match"] as? [String:Any])),"\(item["name"] ?? "")")
        }
    }
    func testRegions()throws {
        let c=RuleRegion(type:"circle",center:[51,0],radius_km:20)
        try c.check();XCTAssertTrue(c.contains(lat:51,lon:0));XCTAssertFalse(c.contains(lat:52,lon:0))
        let p=RuleRegion(type:"polygon",points:[[50,0],[52,0],[52,2],[50,2]])
        try p.check();XCTAssertTrue(p.contains(lat:51,lon:1));XCTAssertFalse(p.contains(lat:53,lon:1))
    }
}
