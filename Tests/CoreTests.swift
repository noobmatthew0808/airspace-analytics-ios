import XCTest
import MapKit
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
    func testOriginalMapFilterSemantics() throws {
        let a=try XCTUnwrap(Aircraft(["hex":"4ab123","flight":"SAS123","r":"SE-ROA","t":"A20N","alt_baro":36000]))
        let h=try XCTUnwrap(Aircraft(["hex":"4ac001","flight":"SWEPOL1","t":"EC35","alt_baro":1500]))
        let m=try XCTUnwrap(Aircraft(["hex":"4a8001","t":"JAS39","alt_baro":12000,"dbFlags":1]))
        let g=try XCTUnwrap(Aircraft(["hex":"4ab999","t":"B738","alt_baro":"ground"]))
        let e=try XCTUnwrap(Aircraft(["hex":"400001","t":"C172","alt_baro":2000,"squawk":"7700"]))
        XCTAssertFalse(MapFilter().active)
        for plane in [a,h,m,g,e] {XCTAssertTrue(MapFilter().matches(plane))}
        var f=MapFilter(kinds:[.airliner,.helicopter])
        XCTAssertTrue(f.matches(a));XCTAssertTrue(f.matches(h));XCTAssertFalse(f.matches(e))
        f.flags=[.military];XCTAssertFalse(f.matches(h));XCTAssertFalse(f.matches(m))
        XCTAssertTrue(MapFilter(flags:[.military]).matches(m))
        XCTAssertTrue(MapFilter(flags:[.emergency]).matches(e))
        XCTAssertTrue(MapFilter(maxFt:5000).matches(g));XCTAssertTrue(MapFilter(maxFt:5000).matches(h));XCTAssertFalse(MapFilter(maxFt:5000).matches(a))
        XCTAssertTrue(MapFilter(minFt:10000).matches(a));XCTAssertFalse(MapFilter(minFt:10000).matches(g))
        XCTAssertTrue(MapFilter(text:"sas a20n").matches(a));XCTAssertFalse(MapFilter(text:"sas b738").matches(a))
    }
    func testCurrentLegSplitting() {
        func point(_ t:Double,_ newLeg:Bool=false)->TracePoint {TracePoint(time:t,lat:51,lon:0,altitude:30000,ground:false,newLeg:newLeg)}
        XCTAssertEqual(TracePoint.currentLeg([point(0),point(10),point(20)]).count,3)
        XCTAssertEqual(TracePoint.currentLeg([point(0),point(10),point(3000),point(3010)]).map(\.time),[3000,3010])
        XCTAssertEqual(TracePoint.currentLeg([point(0),point(10),point(20,true),point(30)]).map(\.time),[20,30])
    }
    func testRangeRingOutline() {
        let center=CLLocationCoordinate2D(latitude:51,longitude:0)
        let ring=RangeRings.outline(center:center,km:100)
        XCTAssertEqual(ring.count,121)
        XCTAssertEqual(ring.first?.latitude,ring.last?.latitude)
        XCTAssertEqual(ring.first?.longitude,ring.last?.longitude)
        for point in ring {
            let distance=CLLocation(latitude:center.latitude,longitude:center.longitude).distance(from:CLLocation(latitude:point.latitude,longitude:point.longitude))
            XCTAssertEqual(distance,100000,accuracy:700)
        }
    }
    func testSkyDetailFormatting(){
        XCTAssertEqual(SkyFormat.feet(36000),"36 000 ft")
        XCTAssertEqual(SkyFormat.rate(-1200),"−1 200 ft/min")
        XCTAssertEqual(SkyFormat.labelAltitude(Aircraft(["hex":"abc123","alt_baro":34700])!),"FL347")
        XCTAssertEqual(SkyCountry.of("400001"),"United Kingdom")
    }
    func testAircraftPanelDetents(){
        XCTAssertEqual(SkyPanelMotion.offset(full:800,peek:170,expanded:false,drag:0),630)
        XCTAssertEqual(SkyPanelMotion.offset(full:800,peek:170,expanded:false,drag:-200),430)
        XCTAssertEqual(SkyPanelMotion.offset(full:800,peek:170,expanded:true,drag:200),200)
        XCTAssertEqual(SkyPanelMotion.offset(full:800,peek:170,expanded:true,drag:-200),0)
        XCTAssertEqual(SkyPanelMotion.destination(expanded:false,translation:-120,predicted:-120),.expanded)
        XCTAssertEqual(SkyPanelMotion.destination(expanded:true,translation:120,predicted:120),.collapsed)
        XCTAssertEqual(SkyPanelMotion.destination(expanded:false,translation:120,predicted:120),.dismissed)
        XCTAssertEqual(SkyPanelMotion.destination(expanded:false,translation:8,predicted:8),.collapsed)
    }
    func testRollingChunkAndColourRuns(){
        XCTAssertEqual(SkyChunkHistory.candidates(["chunks":["chunk_100000.gz","chunk_200000.gz","current_small.gz","../bad"]],from:150),["chunk_200000.gz","current_small.gz"])
        let data:[String:Any]=["files":[["now":200,"aircraft":[["abc123",10000,200,90,51,0,3,"adsb"],["bad",0,0,0,51,0,0]]]]]
        let result=SkyChunkHistory.points(data,from:190,to:200,allowed:["abc123"])
        XCTAssertEqual(result["abc123"]?.first?.time,197)
        XCTAssertEqual(SkyChunkHistory.merge(result["abc123"] ?? [],result["abc123"] ?? [],cutoff:190).count,1)
        func p(_ t:Double,_ alt:Double)->TracePoint{TracePoint(time:t,lat:51+t/10000,lon:0,altitude:alt,ground:false,newLeg:false)}
        let runs=SkyTrailRun.runs([p(0,30000),p(10,30050),p(20,31000),p(100,31000),p(110,31050)])
        XCTAssertEqual(runs.count,3);XCTAssertEqual(runs.map(\.gap),[false,true,false])
        XCTAssertEqual(runs.first?.altitude,30000)
    }
    func testPhotoParsingAndAttribution() {
        let item:[String:Any]=["thumbnail":["src":"https://t.plnspttrs.net/photo.jpg"],"thumbnail_large":["src":"https://t.plnspttrs.net/large.jpg"],"link":"https://www.planespotters.net/photo/1","photographer":"Test photographer"]
        let info=SkyPhotoInfo.parse(["photos":[item]])
        XCTAssertEqual(info?.photographer,"Test photographer")
        XCTAssertEqual(info?.large,"https://t.plnspttrs.net/large.jpg")
        XCTAssertNotNil(info.flatMap{SkyPhotoInfo.local($0.fields)})
        XCTAssertNil(SkyPhotoInfo.parse(["photos":[]]))
        XCTAssertNil(SkyPhotoInfo.local(["thumbnail_url":"http://example.com/a.jpg"]))
    }
    func testLabelCollisionAndSelectedPriority() {
        let a=SkyScreenLabel(id:"a",icon:CGRect(x:0,y:0,width:20,height:20),label:CGRect(x:25,y:0,width:70,height:20),text:"A",selected:false)
        let b=SkyScreenLabel(id:"b",icon:CGRect(x:60,y:0,width:20,height:20),label:CGRect(x:85,y:0,width:50,height:20),text:"B",selected:true)
        let result=SkyLabelLayout.nonOverlapping([a,b])
        XCTAssertNil(result["a"])
        XCTAssertEqual(result["b"],"B")
        XCTAssertEqual(SkyPanelMotion.destination(expanded:true,translation:40,predicted:40),.collapsed)
    }
    func testCompactMessageAge(){
        XCTAssertEqual(SkyFormat.messageAge(0.4),"0.4s")
        XCTAssertEqual(SkyFormat.messageAge(65),"65s")
        XCTAssertEqual(SkyFormat.messageAge(nil),"—")
        XCTAssertEqual(SkyPanelMotion.destination(expanded:true,translation:80,predicted:100),.collapsed)
    }
    func testRouteWarmupCadence(){
        let now=Date(timeIntervalSince1970:1000)
        XCTAssertTrue(SkyRouteWarmup.due(updated:nil,hasRoute:false,attempted:nil,now:now))
        XCTAssertFalse(SkyRouteWarmup.due(updated:nil,hasRoute:false,attempted:now.addingTimeInterval(-2),now:now))
        XCTAssertTrue(SkyRouteWarmup.due(updated:now.addingTimeInterval(-31),hasRoute:false,attempted:nil,now:now))
        XCTAssertFalse(SkyRouteWarmup.due(updated:now.addingTimeInterval(-31),hasRoute:true,attempted:nil,now:now))
        XCTAssertTrue(SkyRouteWarmup.due(updated:now.addingTimeInterval(-181),hasRoute:true,attempted:nil,now:now))
    }
    func testPreparedPhotoCache(){
        let now=Date(timeIntervalSince1970:1000)
        let info=SkyPhotoInfo(thumbnail:"https://example.com/thumb.jpg",large:"https://example.com/large.jpg",link:"https://example.com/photo",photographer:"Test")
        let cache=SkyPreparedPhotos()
        cache.put(base:"local",hex:"abc123",external:true,info:info,now:now)
        XCTAssertEqual(cache.get(base:"local",hex:"abc123",external:true,now:now)?.thumbnail,info.thumbnail)
        XCTAssertNil(cache.get(base:"local",hex:"abc123",external:false,now:now))
        XCTAssertNil(cache.get(base:"local",hex:"abc123",external:true,now:now.addingTimeInterval(1801)))
    }
    func testPhotoGrowsWithPanelProgress(){
        let small=SkyPanelSizing.photoWidth(screen:393,progress:0)
        let large=SkyPanelSizing.photoWidth(screen:393,progress:1)
        XCTAssertGreaterThan(small,120)
        XCTAssertGreaterThan(large,small)
        XCTAssertEqual(SkyPanelSizing.photoWidth(screen:393,progress:0.5),(small+large)/2,accuracy:0.01)
        XCTAssertEqual(SkyPanelSizing.progress(full:800,peek:250,offset:550),0)
        XCTAssertEqual(SkyPanelSizing.progress(full:800,peek:250,offset:0),1)
    }
    func testPanelFeedHoldsPendingWhileScrolling(){
        let a=Aircraft(["hex":"abc123","gs":100])!
        let b=Aircraft(["hex":"abc123","gs":200])!
        let feed=SkyPanelFeed()
        feed.reset(.init(aircraft:a,metadata:[:],photo:nil))
        feed.setBusy(true)
        feed.submit(.init(aircraft:b,metadata:["route":"LHR – BOM"],photo:nil))
        XCTAssertEqual(feed.snapshot?.aircraft.speed,100)
        feed.setBusy(false)
        XCTAssertEqual(feed.snapshot?.aircraft.speed,200)
        XCTAssertEqual(feed.snapshot?.metadata["route"] as? String,"LHR – BOM")
    }
    func testRegistrationFlags(){
        XCTAssertEqual(SkyCountry.flag("896622"),"🇦🇪")
        XCTAssertEqual(SkyCountry.flag("400001"),"🇬🇧")
        XCTAssertNil(SkyCountry.flag("nothex"))
    }
    func testAirframeAgeAndScrollSizing(){
        let f=ISO8601DateFormatter()
        let now=f.date(from:"2026-12-03T00:00:00Z")!
        XCTAssertEqual(SkyAirframeAge.display(["first_flight_date":"2006-11-01"],now:now),"20 years")
        XCTAssertEqual(SkyAirframeAge.display(["first_flight_date":"2026-09-01"],now:now),"3 months")
        XCTAssertEqual(SkyAirframeAge.display(["built":"2006"],now:now),"~20 years")
        XCTAssertNil(SkyAirframeAge.display(["first_seen_at":100],now:now))
        XCTAssertEqual(SkyPanelSizing.scrollStep(144),12)
        XCTAssertGreaterThan(SkyPanelSizing.scrolledPhotoWidth(screen:393,step:0),SkyPanelSizing.scrolledPhotoWidth(screen:393,step:6))
        XCTAssertGreaterThan(SkyPanelSizing.scrolledPhotoWidth(screen:393,step:6),SkyPanelSizing.scrolledPhotoWidth(screen:393,step:12))
    }
    func testUncappedContactTrailAndTarYear(){
        let points=(0..<900).map{i in TracePoint(time:Double(i)*5,lat:50+Double(i)/10000,lon:0,altitude:10000,ground:false,newLeg:false)}
        XCTAssertEqual(SkyChunkHistory.merge([],points,cutoff:0).count,900)
        XCTAssertEqual(SkyChunkHistory.merge([],points,cutoff:points.last!.time-60).count,13)
        let now=ISO8601DateFormatter().date(from:"2026-12-03T00:00:00Z")!
        XCTAssertEqual(SkyAirframeAge.display(["year":"2024"],now:now),"~2 years")
    }
    func testGalleryKeepsAllValidPhotos(){
        let items=(1...3).map{i -> [String:Any] in ["thumbnail":["src":"https://example.com/\(i).jpg"],"link":"https://example.com/photo/\(i)","photographer":"Test"]}
        XCTAssertEqual(SkyPhotoInfo.parseGallery(["photos":items]).count,3)
    }
    func testSkyLinkPhotoGallery(){
        let data:[String:Any]=["skylink_photos":[["image":"https://image.airport-data.com/1.jpg","link":"https://airport-data.com/photo/1","photographer":"Example"],["image":"https://image.airport-data.com/2.jpg","link":"https://airport-data.com/photo/2","photographer":"Example 2"]]]
        let items=SkyPhotoInfo.skylinkGallery(data)
        XCTAssertEqual(items.count,2)
        XCTAssertEqual(items.first?.source,"airport-data.com")
    }
    func testNativeScrollHandoffAndPhotoPaging(){
        XCTAssertFalse(SkyScrollHandoff.shouldCollapse(pull:35,horizontal:2,vertical:35,velocity:300,beganAtTop:true))
        XCTAssertTrue(SkyScrollHandoff.shouldCollapse(pull:75,horizontal:5,vertical:75,velocity:100,beganAtTop:true))
        XCTAssertTrue(SkyScrollHandoff.shouldCollapse(pull:45,horizontal:5,vertical:45,velocity:800,beganAtTop:true))
        XCTAssertFalse(SkyScrollHandoff.shouldCollapse(pull:70,horizontal:5,vertical:450,velocity:400,beganAtTop:false))
        XCTAssertFalse(SkyScrollHandoff.shouldCollapse(pull:100,horizontal:150,vertical:100,velocity:400,beganAtTop:true))
        XCTAssertFalse(SkyScrollHandoff.shouldCollapse(pull:100,horizontal:0,vertical:-100,velocity:400,beganAtTop:true))
        XCTAssertTrue(SkyScrollHandoff.shouldCollapse(pull:130,horizontal:3,vertical:450,velocity:100,beganAtTop:false))
        XCTAssertEqual(SkyPanelMotion.interactiveTravel(-40,expanded:false),-66,accuracy:0.01)
        XCTAssertEqual(SkyPanelMotion.interactiveTravel(40,expanded:true),58,accuracy:0.01)
        XCTAssertEqual(SkyPanelMotion.interactiveTravel(40,expanded:false),40,accuracy:0.01)
        XCTAssertEqual(SkyPanelMotion.destination(expanded:false,translation:-23,predicted:-23),.expanded)
        XCTAssertEqual(SkyPanelMotion.destination(expanded:true,translation:12,predicted:SkyPanelMotion.scrollPrediction(translation:12,velocity:800)),.expanded)
        XCTAssertEqual(SkyPanelMotion.destination(expanded:true,translation:18,predicted:SkyPanelMotion.scrollPrediction(translation:18,velocity:500)),.collapsed)
        XCTAssertFalse(SkyPanelPhotoPaging.isHorizontal(20,70))
        XCTAssertTrue(SkyPanelPhotoPaging.isHorizontal(-70,10))
        XCTAssertEqual(SkyPanelPhotoPaging.destination(index:0,count:3,width:350,translation:-120,predicted:-130),1)
        XCTAssertEqual(SkyPanelPhotoPaging.destination(index:2,count:3,width:350,translation:-120,predicted:-130),2)
        XCTAssertEqual(SkyPanelPhotoPaging.destination(index:1,count:3,width:350,translation:10,predicted:15),1)
        let photos=(1...4).map{i in SkyPhotoInfo(thumbnail:"https://example.com/\(i)",large:"https://example.com/\(i)",link:"https://example.com/photo/\(i)",photographer:"Test")}
        XCTAssertEqual(SkyPanelPhotoPaging.merge([photos[0]],photos).map(\.link),Array(photos.prefix(3)).map(\.link))
    }
    func testNativeScrollPullTracksTouchAcrossRebound(){
        var pull=SkyScrollPullTracking()
        pull.begin(point:CGPoint(x:100,y:100),offset:160)
        pull.update(point:CGPoint(x:101,y:240),offset:20)
        XCTAssertFalse(pull.shouldCollapse(velocity:500))
        pull.update(point:CGPoint(x:101,y:420),offset:-48)
        XCTAssertTrue(pull.shouldCollapse(velocity:0))
        // Native contentOffset can snap back before the end callback.
        pull.update(point:CGPoint(x:101,y:420),offset:8)
        XCTAssertTrue(pull.shouldCollapse(velocity:0))
        pull.update(point:CGPoint(x:101,y:270),offset:0)
        XCTAssertFalse(pull.shouldCollapse(velocity:0))
        pull.begin(point:CGPoint(x:100,y:100),offset:0)
        pull.update(point:CGPoint(x:260,y:180),offset:-15)
        XCTAssertFalse(pull.shouldCollapse(velocity:0))
        pull.begin(point:CGPoint(x:100,y:100),offset:0)
        pull.update(point:CGPoint(x:101,y:140),offset:-18)
        XCTAssertFalse(pull.shouldCollapse(velocity:0))
    }
    func testHeaderMorphFrames(){
        let c=SkyHeaderFrames.make(width:360,progress:0)
        let m=SkyHeaderFrames.make(width:360,progress:0.5)
        let e=SkyHeaderFrames.make(width:360,progress:1)
        XCTAssertGreaterThan(c.photo.minX,m.photo.minX)
        XCTAssertGreaterThan(m.photo.minX,e.photo.minX)
        XCTAssertEqual(e.photo.width,360)
        XCTAssertEqual(e.callsign.width,e.route.width)
        XCTAssertEqual(e.callsign.minY,e.route.minY)
        XCTAssertGreaterThan(e.callsign.minY,e.photo.maxY)
        XCTAssertGreaterThan(e.model.minY,e.callsign.maxY)
        XCTAssertEqual(e.model.width,e.registration.width)
        XCTAssertEqual(e.model.minY,e.registration.minY)
        XCTAssertEqual(e.model.maxX+8,e.registration.minX)
        XCTAssertEqual(e.registration.maxX,360)
        XCTAssertEqual(e.altitude.width,e.speed.width)
        XCTAssertEqual(e.speed.width,e.squawk.width)
        XCTAssertEqual(e.altitude.minY,e.squawk.minY)
        XCTAssertEqual(e.squawk.maxX,360,accuracy:0.01)
        XCTAssertGreaterThan(e.altitude.minY,e.model.maxY)
        XCTAssertEqual(c.squawk.width,0)
    }
    func testDisclosureInsetOnlyWhenNeeded(){
        XCTAssertEqual(SkyDisclosureAnchor.requiredInset(offset:300,contentHeight:1000,viewport:600,top:0,bottom:0),0)
        XCTAssertEqual(SkyDisclosureAnchor.requiredInset(offset:300,contentHeight:700,viewport:600,top:0,bottom:0),200)
        XCTAssertEqual(SkyDisclosureAnchor.requiredInset(offset:100,contentHeight:700,viewport:600,top:0,bottom:0),0)
    }
    func testGroundColor() {
        let rgb=AltitudePalette.rgb(10000,ground:true);XCTAssertEqual(rgb.0,140/255.0,accuracy:0.001)
    }
}
