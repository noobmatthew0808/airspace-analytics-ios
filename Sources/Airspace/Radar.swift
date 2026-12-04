import SwiftUI
import MapKit

struct RadarView: View {
    let base:String
    let analytics:String
    var navigationBar:AnyView=AnyView(EmptyView())
    @Binding var filterRequest:Int
    @Binding var filterIndicator:Bool
    var isActive:Bool=true
    var onHistory:(String)->Void={_ in}
    @State private var cameraRegion:MKCoordinateRegion?
    @State private var cameraHeading=0.0
    @State private var lastSnapshot:Double?
    @State private var backfillTask:Task<Void,Never>?
    @State private var enriched:[String:[String:Any]]=[:]
    @State private var photoHex:String?
    @State private var markerTapSerial=0
    @State private var lastMarkerTap=Date.distantPast
    @State private var priorityRouteKey:String?
    @State private var preparedPhotos=SkyPreparedPhotos()
    @AppStorage("prefetchVisibleAircraftPhotos") private var prefetchPhotos=true
    @AppStorage("allowExternalAircraftPhotos") private var allowExternalPhotos=true
    private var fixture:Bool {
        #if DEBUG
        ProcessInfo.processInfo.arguments.contains("-sky-map-fixture")
        #else
        false
        #endif
    }
    @Environment(\.scenePhase) private var phase
    @State private var camera:MapCameraPosition = .automatic
    @State private var planes:[Aircraft]=[]
    @State private var receiver:CLLocationCoordinate2D?
    @AppStorage("skyRangeRings") private var showReceiverRings=false
    @State private var selected:String?
    @State private var following=false
    @State private var trace:[TracePoint]=[]
    @State private var last:Date?
    @State private var shownSince=Date()
    @State private var warningNow=Date()
    @State private var error:String?
    @State private var filter=MapFilter()
    @AppStorage("skyQuickFilter") private var quickFilterData=Data()
    @AppStorage("dimFiltered") private var dimFiltered=false
    @AppStorage("iconScale") private var iconScale=1.0
    @AppStorage("showGroundObjects") private var showGroundObjects=false
    @Binding var showFilters:Bool
    @AppStorage("mapStyle") private var mapStyle="Standard"
    @AppStorage("trailSeconds") private var trailSeconds=90.0
    @AppStorage("trailFullContact") private var trailFullContact=true
    private var trailsEnabled:Bool{trailFullContact || trailSeconds>0}
    private func trailCutoff(_ now:Double)->Double{trailFullContact ? 0:now-trailSeconds}
    @AppStorage("headingMinutes") private var headingMinutes=0
    @AppStorage("skyMapLabelFields") private var labelFields="callsign,type,route,altitude,speed"
    @State private var liveTrails:[String:[TracePoint]]=[:]
    @State private var metadata:[String:Any]=[:]
    @State private var showAlertPage=false
    @State private var alertAircraft:Aircraft?
    @State private var photo:[String:Any]?
    @State private var photoRequested=false
    @State private var routeCache:[String:LocalRouteEntry]=[:]
    @State private var showPast=false
    @State private var showLayers=false
    @AppStorage("quickFilterPresets") private var presetData=Data()
    @State private var presetName=""
    @AppStorage("advancedFilterData") private var advancedData=Data()
    @State private var advanced:[SavedAdvancedFilter]=[]
    @State private var advancedMatchers:[AdvancedRules.Matcher]=[]
    @State private var showAdvanced=false
    @AppStorage("mapLabels") private var labels=true
    @State private var expanded=false
    @State private var mapObscured=false
    private func isPositioned(_ a:Aircraft)->Bool {a.lat != nil && a.lon != nil && (number(a.raw["seen_pos"]) ?? 0)<60 && (showGroundObjects || !a.nonAircraft)}
    private var positioned:[Aircraft] {planes.filter{isPositioned($0)}}
    private var visible:[Aircraft] {
        var dim:[Aircraft]=[],normal:[Aircraft]=[]
        for a in positioned {if a.id==selected || matches(a){normal.append(a)}else if dimFiltered{dim.append(a)}}
        return dim+normal
    }
    private var matchCount:Int {positioned.filter{matches($0)}.count}
    private var leg:[TracePoint] {trailsEnabled ? TracePoint.currentLeg(trace).filter{$0.time>=trailCutoff(lastSnapshot ?? Date().timeIntervalSince1970)}:[]}
    private func matches(_ a:Aircraft)->Bool {
        filter.matches(a) && (advancedMatchers.isEmpty || advancedMatchers.contains{$0(RuleContext(aircraft:a,route:routeCache[routeKey(a)]?.route))})
    }
    private func updateAdvanced() {
        advancedMatchers=advanced.filter{$0.enabled}.compactMap{try? $0.compiled()}
        if let data=try? JSONEncoder().encode(advanced){advancedData=data}
    }
    private var presets:[NamedQuickFilter] {(try? JSONDecoder().decode([NamedQuickFilter].self,from:presetData)) ?? []}
    private var style:MapStyle {switch mapStyle {case "Satellite":return .imagery;case "Hybrid":return .hybrid;default:return .standard(elevation:.flat,emphasis:.muted,pointsOfInterest:.excludingAll,showsTraffic:false)}}
    private func setPresets(_ list:[NamedQuickFilter]){if let data=try? JSONEncoder().encode(list){presetData=data}}
    private func coordinate(_ p:TracePoint)->CLLocationCoordinate2D {.init(latitude:p.lat,longitude:p.lon)}
    private var headingCoords:[CLLocationCoordinate2D] {guard headingMinutes>0,let a=active,let c=coord(a),let speed=a.speed,speed>=30 else{return []};return (0...headingMinutes).map{m in let p=Geo.destination(lat:c.latitude,lon:c.longitude,bearing:a.heading,km:speed*1.852*Double(m)/60);return .init(latitude:p.0,longitude:p.1)}}
    private var connectionWarning:String? {
        if fixture{return nil}
        if base.isEmpty{return "Configure local servers in Settings"}
        if error=="Receiver snapshot is stale."{return error}
        if last==nil && error != nil{return "Can’t reach server · retrying"}
        if let last {let age=Int(warningNow.timeIntervalSince(max(last,shownSince)));if age>=5{return "No update for \(age)s · retrying"}}
        return nil
    }
    private var active:Aircraft? {guard let selected else{return nil};return planes.first{$0.id==selected && isPositioned($0)}}
    private func coord(_ a:Aircraft)->CLLocationCoordinate2D? {guard let lat=a.lat,let lon=a.lon else{return nil};return .init(latitude:lat,longitude:lon)}
    @MapContentBuilder private var receiverContent:some MapContent {
                if let receiver {
                    Annotation("",coordinate:receiver,anchor:.center){Circle().fill(.white).frame(width:10,height:10).overlay(Circle().stroke(.black.opacity(0.7),lineWidth:1.5)).accessibilityLabel("Receiver")}
                    if showReceiverRings {
                        ForEach([20,50,100],id:\.self){ km in
                            MapPolyline(coordinates:RangeRings.outline(center:receiver,km:Double(km)))
                                .stroke(SkyColors.dim.opacity(0.65),style:StrokeStyle(lineWidth:1,dash:[5,5]))
                        }
                    }
                }
    }
    @MapContentBuilder private func trailContent(_ drawn:[Aircraft],matched:Set<String>)->some MapContent {
                ForEach(drawn.filter{$0.id != selected && matched.contains($0.id)}) {a in
                    if trailsEnabled,let points=liveTrails[a.id]{
                        ForEach(SkyTrailRun.runs(points.filter{$0.time>=trailCutoff(lastSnapshot ?? Date().timeIntervalSince1970)})){run in
                            MapPolyline(coordinates:run.points.map(coordinate)).stroke(SkyColors.altitude(run.altitude,run.ground).opacity(0.8),style:StrokeStyle(lineWidth:1.6,lineCap:.round,lineJoin:.round,dash:run.gap ? [3,5]:[]))
                        }
                    }
                }
    }
    @MapContentBuilder private var selectedContent:some MapContent {
                if headingCoords.count>1,let a=active,!a.ground {MapPolyline(coordinates:headingCoords).stroke(SkyColors.altitude(a.altitude,a.ground).opacity(0.85),style:StrokeStyle(lineWidth:2.5,lineCap:.round))}
                ForEach(SkyTrailRun.runs(leg)){run in
                    MapPolyline(coordinates:run.points.map(coordinate)).stroke(SkyColors.altitude(run.altitude,run.ground),style:StrokeStyle(lineWidth:3,lineCap:.round,lineJoin:.round,dash:run.gap ? [3,5]:[]))
                }
    }
    @MapContentBuilder private func markerContent(_ drawn:[Aircraft],matched:Set<String>,labelText:[String:String])->some MapContent {
                ForEach(drawn) { a in
                    if let c=coord(a) {
                        Annotation("",coordinate:c,anchor:.center) {
                            SkyAircraftMarker(aircraft:a,scale:iconScale,mapHeading:cameraHeading,matched:matched.contains(a.id)||a.id==selected,selected:a.id==selected,label:labelText[a.id] ?? "",tap:{markerTapped(a,false)},hold:{markerTapped(a,true)})
                        }
                    }
                }
    }
    private var mapSurface:some View {
        GeometryReader { geometry in
        let covered=expanded && mapObscured
        let drawn=covered ? []:visible
        let matched=Set(drawn.filter{matches($0)}.map(\.id))
        let labelText=covered ? [:]:mapLabels(drawn,matched:matched,size:geometry.size)
        MapReader { proxy in
            Map(position:$camera,interactionModes:[.pan,.zoom,.rotate]) {
                if !covered{
                    receiverContent
                    trailContent(drawn,matched:matched)
                    selectedContent
                    markerContent(drawn,matched:matched,labelText:labelText)
                }
            }.mapStyle(style)
             .onMapCameraChange(frequency:.onEnd){context in cameraEnded(context,proxy:proxy)}
             .simultaneousGesture(SpatialTapGesture().onEnded{value in mapTapped(value.location,proxy:proxy)})
            }
        }.ignoresSafeArea(edges:[.top,.bottom])
    }
    private func cameraEnded(_ context:MapCameraUpdateContext,proxy:MapProxy){
        cameraRegion=context.region
        if abs(cameraHeading-context.camera.heading)>0.1{cameraHeading=context.camera.heading}
        guard camera.positionedByUser,following,let a=active,let c=coord(a),let p=proxy.convert(c,to:.local),let m=proxy.convert(context.region.center,to:.local) else{return}
        if hypot(p.x-m.x,p.y-m.y)>48{following=false}
    }
    private func markerTapped(_ a:Aircraft,_ follow:Bool){
        markerTapSerial+=1
        lastMarkerTap=Date()
        select(planes.first{$0.id==a.id} ?? a,follow)
    }
    private func mapTapped(_ point:CGPoint,proxy:MapProxy){
        guard Date().timeIntervalSince(lastMarkerTap)>0.25 else{return}
        var closest:Aircraft?;var distance:CGFloat=22
        for a in visible {guard let c=coord(a),let p=proxy.convert(c,to:.local)else{continue};let d=hypot(p.x-point.x,p.y-point.y);if d<distance{distance=d;closest=a}}
        if let hit=closest{if selected != hit.id{select(hit,false)}}else if selected != nil{
            let serial=markerTapSerial
            let previous=selected
            Task { @MainActor in
                try? await Task.sleep(for:.milliseconds(120))
                guard markerTapSerial==serial,selected==previous,Date().timeIntervalSince(lastMarkerTap)>0.25 else{return}
                dismissAircraft()
            }
        }
    }
    private var mapChrome:some View {
            VStack(spacing:8) {
                ZStack(alignment:.topTrailing){
                    VStack(spacing:8) {
                        if let warning=connectionWarning {Text(warning).font(.system(size:12,weight:.medium)).padding(.horizontal,10).padding(.vertical,6).background(Color(hex:0x4A1D1D),in:RoundedRectangle(cornerRadius:8))}
                        if filter.active || !advancedMatchers.isEmpty {
                            HStack(spacing:8){
                                Button{showFilters=true}label:{HStack(spacing:8){Image(systemName:"line.3.horizontal.decrease").foregroundStyle(SkyColors.accent);Text("Filter on · \(max(0,positioned.count-matchCount)) "+(dimFiltered ? "dimmed":"hidden")).font(.system(size:14,weight:.medium))}}.buttonStyle(.plain)
                                Button{filter=MapFilter();for i in advanced.indices{advanced[i].enabled=false};updateAdvanced()}label:{Image(systemName:"xmark").font(.system(size:14)).frame(width:32,height:36)}.buttonStyle(.plain)
                            }.padding(.leading,12).background(SkyColors.card.opacity(0.92),in:Capsule()).overlay(Capsule().stroke(SkyColors.border.opacity(0.5),lineWidth:1))
                        }
                    }.frame(maxWidth:.infinity)
                    // Screenshot layout: layers accessible through Filters, no permanent top-right control.
                }.padding(12)
                Spacer()
                navigationBar.accessibilityHidden(active != nil)
            }
    }
    @ViewBuilder private var aircraftOverlay:some View {
            if let a=active {
                VStack(spacing:0){
                    SkyAircraftPanel(a:a,analytics:analytics,receiverURL:base,metadata:metadata,photo:photoHex==a.id ? photo:nil,route:routeFor(a),receiver:receiver,expanded:$expanded,requested:$photoRequested,following:following,onFollow:{following.toggle();if following,let c=coord(a){followPosition(c)}},onDismiss:{dismissAircraft()},onHistory:{let hex=a.id;dismissAircraft();onHistory(hex)},onAlert:{alertAircraft=a;expanded=false;showAlertPage=true}).id(a.id)
                }.transition(.identity).zIndex(3).ignoresSafeArea(.container,edges:.bottom)
            }
    }
    private var mapScene:some View {
        ZStack(alignment:.top){
            mapSurface.transaction{$0.animation=nil}.allowsHitTesting(!expanded)
            mapChrome
            aircraftOverlay
        }
    }
    private var filterSheet:some View {
            ScrollView {
                VStack(alignment:.leading,spacing:12){
                    HStack{Text("Filters").font(.system(size:22,weight:.medium));Spacer();Button("Clear all"){filter=MapFilter();for i in advanced.indices{advanced[i].enabled=false};updateAdvanced()}.font(.system(size:14,weight:.medium))}
                    HStack(spacing:12){
                        Image(systemName:"magnifyingglass").foregroundStyle(SkyColors.dim)
                        TextField("Callsign, registration, type or hex",text:$filter.text).autocorrectionDisabled().textInputAutocapitalization(.characters)
                        if !filter.text.isEmpty{Button{filter.text=""}label:{Image(systemName:"xmark").foregroundStyle(SkyColors.dim)}}
                    }.padding(12).overlay(RoundedRectangle(cornerRadius:6).stroke(SkyColors.dim,lineWidth:1))
                    if !filter.text.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty{
                        let hits=positioned.filter{$0.matches(filter.text)}
                        if hits.isEmpty{Text("No aircraft on the map match").foregroundStyle(SkyColors.dim).font(.subheadline)}
                        ForEach(Array(hits.prefix(12))){a in
                            Button{showFilters=false;select(a,false);if let c=coord(a){recenter(c)}}label:{
                                HStack(spacing:12){
                                    Image(systemName:"airplane").foregroundStyle(SkyColors.accent)
                                    VStack(alignment:.leading){Text(a.title).font(.system(size:16,weight:.semibold));Text([a.registration,a.type,a.id.uppercased()].compactMap{$0}.joined(separator:" · ")).font(.caption).foregroundStyle(SkyColors.dim)}
                                    Spacer();Text(a.altitudeText).font(.subheadline)
                                }.padding(.vertical,6)
                            }.buttonStyle(.plain)
                        }
                    }
                    HStack{Text("Saved filters").font(.system(size:14,weight:.medium));Spacer();Button("New"){showFilters=false;showAdvanced=true}}
                    if advanced.isEmpty{Text("Build your own filters using aircraft fields and geographic areas.").font(.caption).foregroundStyle(SkyColors.dim)}
                    ForEach($advanced){$item in
                        HStack{Button{showFilters=false;showAdvanced=true}label:{Text(item.name).foregroundStyle(SkyColors.text)};Spacer();Toggle("",isOn:$item.enabled).labelsHidden().onChange(of:item.enabled){_,_ in updateAdvanced()}}
                    }
                    Text("Aircraft").font(.system(size:14,weight:.medium)).padding(.top,4)
                    LazyVGrid(columns:[GridItem(.adaptive(minimum:100),spacing:8)],alignment:.leading,spacing:8){
                        ForEach(AircraftKind.allCases,id:\.self){k in
                            SkyFilterChip(title:k.rawValue,selected:filter.kinds.contains(k)){if filter.kinds.contains(k){filter.kinds.remove(k)}else{filter.kinds.insert(k)}}
                        }
                    }
                    Text("Flags").font(.system(size:14,weight:.medium)).padding(.top,4)
                    HStack(spacing:8){ForEach(AircraftFlag.allCases,id:\.self){f in SkyFilterChip(title:f.rawValue,selected:filter.flags.contains(f)){if filter.flags.contains(f){filter.flags.remove(f)}else{filter.flags.insert(f)}}}}
                    Text("Altitude").font(.system(size:14,weight:.medium))
                    HStack{Text("\(Int(filter.minFt)) ft");Spacer();Text(filter.maxFt>=45000 ? "Any altitude":"\(Int(filter.maxFt)) ft")}.font(.subheadline).foregroundStyle(SkyColors.dim)
                    SkyAltitudeBand(low:$filter.minFt,high:$filter.maxFt)
                    Text("Several chips in one group show any of them; the groups, altitude, search and saved filters must all match.").font(.caption).foregroundStyle(SkyColors.dim)
                    Button("Map layers"){showFilters=false;showLayers=true}.font(.subheadline)
                    DisclosureGroup("Map appearance"){
                        Toggle("Dim other aircraft",isOn:$dimFiltered)
                        Toggle("Show non-aircraft",isOn:$showGroundObjects)
                        Toggle("Receiver range rings",isOn:$showReceiverRings)
                        Toggle("Aircraft labels",isOn:$labels)
                        Toggle("Online aircraft photo fallback",isOn:$allowExternalPhotos)
                        Toggle("Preload visible aircraft photos",isOn:$prefetchPhotos)
                        Text("Icon size: \(Int(iconScale*100))%")
                        Slider(value:$iconScale,in:0.5...1.5,step:0.1)
                    }
                    DisclosureGroup("Quick presets"){
                        ForEach(presets){p in HStack{Button(p.name){filter=p.filter};Spacer();Button(role:.destructive){setPresets(presets.filter{$0.id != p.id})}label:{Image(systemName:"trash")}}}
                        TextField("Filter name",text:$presetName)
                        Button("Save current filter"){let name=presetName.trimmingCharacters(in:.whitespacesAndNewlines);if !name.isEmpty{setPresets(presets+[NamedQuickFilter(name:name,filter:filter)]);presetName=""}}
                    }
                }.padding(.horizontal,20).padding(.top,18).padding(.bottom,24)
            }.presentationDetents([.large]).presentationDragIndicator(.visible).presentationBackground(SkyColors.bg)
    }
    private var layersSheet:some View {
            ScrollView {
                VStack(alignment:.leading,spacing:12){
                    Text("Map layers").font(.system(size:22,weight:.medium))
                    Text("Map style").font(.system(size:16,weight:.medium))
                    ScrollView(.horizontal,showsIndicators:false){
                        HStack(spacing:8){ForEach(["Standard","Satellite","Hybrid"],id:\.self){s in SkyFilterChip(title:s,selected:mapStyle==s){mapStyle=s}}}
                    }
                    HStack{
                        VStack(alignment:.leading,spacing:4){
                            Text("Aviation map (openAIP)").font(.system(size:16,weight:.medium))
                            Text("Aviation overlays are not yet available in the Apple Maps port.").font(.caption).foregroundStyle(SkyColors.dim)
                        }
                        Spacer()
                        Image(systemName:"lock").font(.caption).foregroundStyle(SkyColors.dim)
                    }
                    DisclosureGroup("Map appearance"){
                        Toggle("Receiver range rings",isOn:$showReceiverRings)
                        Button("Centre on receiver"){if let receiver{recenter(receiver)};showLayers=false}.disabled(receiver==nil)
                        Toggle("Full radar contact trail",isOn:$trailFullContact)
                        if !trailFullContact{Text("Recent trails: \(Int(trailSeconds)) seconds");Slider(value:$trailSeconds,in:0...3600,step:30)}
                        Picker("Heading projection",selection:$headingMinutes){ForEach([0,1,2,5,10,15,20,30],id:\.self){Text($0==0 ? "Off":"\($0) min").tag($0)}}
                    }
                    DisclosureGroup("Aircraft labels"){
                        Toggle("Show labels",isOn:$labels)
                        ForEach(["callsign","registration","type","route","altitude","speed","vertical_rate","squawk"],id:\.self){f in
                            Toggle(f.replacingOccurrences(of:"_",with:" ").capitalized,isOn:Binding(get:{labelFields.split(separator:",").contains(Substring(f))},set:{on in
                                var fields=Set(labelFields.split(separator:",").map(String.init));if on{fields.insert(f)}else{fields.remove(f)};labelFields=fields.sorted().joined(separator:",")
                            }))
                        }
                    }
                }.padding(.horizontal,20).padding(.top,16).padding(.bottom,24)
            }.presentationDetents([.medium,.large]).presentationDragIndicator(.visible).presentationBackground(SkyColors.bg)
    }
    private func restoreFilters(){
        filter=(try? JSONDecoder().decode(MapFilter.self,from:quickFilterData)) ?? MapFilter()
        advanced=(try? JSONDecoder().decode([SavedAdvancedFilter].self,from:advancedData)) ?? []
        updateAdvanced()
        filterIndicator=filter.active || !advancedMatchers.isEmpty
    }
    private func saveFilter(_ value:MapFilter){
        filterIndicator=value.active || !advancedMatchers.isEmpty
        if let bytes=try? JSONEncoder().encode(value){quickFilterData=bytes}
    }
    private var filterLifecycle:some View {
        mapScene
            .onChange(of:filterRequest){_,_ in showFilters=true}
            .onChange(of:filter){_,value in saveFilter(value)}
            .onChange(of:advancedMatchers.count){_,_ in filterIndicator=filter.active || !advancedMatchers.isEmpty}
            .onAppear(perform:restoreFilters)
            .onChange(of:showAdvanced){_,open in if !open{updateAdvanced()}}
    }
    private var filterPresentations:some View {
        filterLifecycle
            .sheet(isPresented:$showFilters){filterSheet}
            .sheet(isPresented:$showAdvanced){AdvancedFilterEditor(saved:$advanced)}
            .sheet(isPresented:$showLayers){layersSheet}
    }
    private var detailPresentations:some View {
        filterPresentations
            .sheet(isPresented:$showAlertPage){if let a=alertAircraft{AircraftAlertEditor(base:analytics,aircraft:a)}}
            .sheet(isPresented:$showPast){HistoryView(base:analytics,receiver:base,initialQuery:active?.id ?? "")}
    }
    private var pollID:String{[base,String(describing:phase),String(isActive)].joined(separator:"|")}
    private var routeID:String{[pollID,analytics].joined(separator:"|")}
    private var traceID:String{[selected ?? "",String(isActive)].joined(separator:"|")}
    private func refreshSelection() async {
        guard let a=active,a.validHex,!fixture else{return}
        photoRequested=true
        async let metadataTask:Void=fetchMetadata(a)
        async let photoTask:Void=fetchPhoto(a)
        async let identityTask:Void=fetchAirframeIdentity(a)
        _=await(metadataTask,photoTask,identityTask)
        if photoHex != a.id,!Task.isCancelled,selected==a.id,let reg=string(metadata["registration"]),reg != a.registration {
            if let info=await SkyVisiblePhotoStore.shared.prepare(base:analytics,hex:a.id,registration:reg,external:allowExternalPhotos),!Task.isCancelled,selected==a.id{photoHex=a.id;photo=info.fields;preparedPhotos.put(base:analytics,hex:a.id,external:allowExternalPhotos,info:info)}
        }
    }
    private func runPoll() async {
        if fixture{loadFixture();return}
        guard phase == .active && isActive else{return}
        shownSince=Date()
        await poll()
    }
    private func runRoutes() async {
        if phase == .active && isActive && !fixture{await pollRoutes()}
    }
    private func runTrace() async {
        guard !fixture,isActive,let id=selected,id.range(of:"^[0-9a-f]{6}$",options:.regularExpression) != nil else{return}
        await loadTrace(id)
    }
    private func warningClock() async {
        while !Task.isCancelled{
            let now=Date()
            if let last,now.timeIntervalSince(max(last,shownSince))>=5 {warningNow=now}
            do{try await Task.sleep(for:.seconds(1))}catch{return}
        }
    }
    private var pollingView:some View {
        detailPresentations
            .task(id:pollID){await runPoll()}
            .task(id:routeID){await runRoutes()}
            .task(id:routeID+"|"+String(trailFullContact)+"|"+String(trailSeconds)){await hydrateContactTrails()}
            .task{await warningClock()}
            .task(id:pollID+"|"+String(prefetchPhotos)+"|"+String(allowExternalPhotos)){await warmVisiblePhotos()}
    }
    var body:some View {
        pollingView
            .task(id:expanded){
                if expanded{
                    // Retain the live map during the sheet transition, but
                    // stop laying out hundreds of annotations behind it.
                    do{try await Task.sleep(for:.milliseconds(350))}catch{return}
                    guard !Task.isCancelled,expanded else{return}
                    mapObscured=true
                }else{mapObscured=false}
            }
            .task(id:selected ?? ""){await refreshSelection()}
            .task(id:traceID){await runTrace()}
            .onChange(of:isActive){_,active in if !active{backfillTask?.cancel();backfillTask=nil}}
    }
    private func enrich(_ raw:[String:Any])->[String:Any]{
        guard let id=string(raw["hex"])?.lowercased(),let meta=enriched[id] else{return raw}
        var result=raw
        for (k,m) in [("r","registration"),("t","aircraft_type"),("desc","aircraft_type_desc")] where string(result[k])==nil {if let v=string(meta[m]){result[k]=v}}
        return result
    }
    private func hydrateContactTrails() async {
        guard isActive,phase == .active,!fixture,trailsEnabled,!analytics.isEmpty else{return}
        var hydrated=Set<String>()
        var lastTry:[String:Date]=[:]
        while !Task.isCancelled {
            let activeIDs=Set(planes.filter{isPositioned($0) && $0.validHex}.map(\.id))
            hydrated.formIntersection(activeIDs)
            lastTry=lastTry.filter{activeIDs.contains($0.key)}
            let now=Date()
            let candidates=activeIDs.subtracting(hydrated).filter{now.timeIntervalSince(lastTry[$0] ?? .distantPast)>=30}.sorted()
            let batch=Array(candidates.prefix(20))
            if !batch.isEmpty {
                for id in batch{lastTry[id]=now}
                if let data=try? await LocalAPI.shared.json(analytics,"/api/live/tracks",["items":batch.joined(separator:",")]),!Task.isCancelled,let rows=data["aircraft"] as? [String:[String:Any]] {
                    let current=Set(planes.map(\.id))
                    var updated=liveTrails
                    for id in batch where current.contains(id) {
                        let points=TracePoint.parse(rows[id.uppercased()] ?? [:])
                        guard !points.isEmpty else{continue}
                        let cutoff=trailCutoff(lastSnapshot ?? now.timeIntervalSince1970)
                        let merged=TracePoint.currentLeg(SkyChunkHistory.merge(updated[id] ?? [],points,cutoff:cutoff))
                        updated[id]=merged
                        hydrated.insert(id)
                        if selected==id{trace=TracePoint.currentLeg(SkyChunkHistory.merge(trace,points,cutoff:cutoff))}
                    }
                    liveTrails=updated
                }
            }
            do{try await Task.sleep(for:.seconds(2))}catch{return}
        }
    }
    private func backfill(from:Double,to:Double) async {
        guard let index=try? await LocalAPI.shared.json(base,"/chunks/chunks.json"),!Task.isCancelled else{return}
        for name in SkyChunkHistory.candidates(index,from:from){
            if Task.isCancelled{return}
            guard let chunk=try? await LocalAPI.shared.json(base,"/chunks/"+name),!Task.isCancelled else{continue}
            let points=SkyChunkHistory.points(chunk,from:from,to:to,allowed:Set(planes.map(\.id)))
            for (id,new) in points{liveTrails[id]=TracePoint.currentLeg(SkyChunkHistory.merge(liveTrails[id] ?? [],new,cutoff:trailCutoff(lastSnapshot ?? to)))}
        }
    }
    private func loadFixture(){
        guard planes.isEmpty else{return}
        receiver = .init(latitude:58.41,longitude:15.62)
        camera = .region(MKCoordinateRegion(center:.init(latitude:58.45,longitude:15.4),latitudinalMeters:260000,longitudinalMeters:260000))
        let data:[[String:Any]]=[
            ["hex":"4400f3","flight":"EJU98JR","t":"A320","r":"OE-IDO","desc":"AIRBUS A-320","lat":58.431,"lon":14.643,"alt_baro":38975,"alt_geom":38975,"gs":445,"baro_rate":0,"track":186,"squawk":"7675","category":"A3","r_dst":29.3],
            ["hex":"400001","flight":"BAW783C","t":"A20N","lat":58.78,"lon":14.4,"alt_baro":34700,"gs":441,"track":48],
            ["hex":"400002","flight":"FIN4LP","t":"A320","lat":58.25,"lon":16.15,"alt_baro":37000,"gs":432,"track":40],
            ["hex":"400003","flight":"LOT484","t":"B38M","lat":57.85,"lon":15.05,"alt_baro":39000,"gs":471,"track":150]
        ]
        planes=data.compactMap(Aircraft.init);last=Date()
        for a in planes {
            guard let lat=a.lat,let lon=a.lon else{continue}
            liveTrails[a.id]=(0...4).map{i in let p=Geo.destination(lat:lat,lon:lon,bearing:a.heading+180,km:Double(4-i)*3);return TracePoint(time:Double(i)*15,lat:p.0,lon:p.1,altitude:a.altitude,ground:false,newLeg:false)}
        }
        routeCache["4400f3|EJU98JR"]=LocalRouteEntry(display:"ARN – LGW",updated:Date())
        routeCache["400001|BAW783C"]=LocalRouteEntry(display:"ARN – LHR",updated:Date())
        routeCache["400002|FIN4LP"]=LocalRouteEntry(display:"BRU – HEL",updated:Date())
        routeCache["400003|LOT484"]=LocalRouteEntry(display:"OSL – WAW",updated:Date())
    }
    private func mapLabels(_ drawn:[Aircraft],matched:Set<String>,size:CGSize)->[String:String] {
        guard labels else{return [:]}
        let fields=Set(labelFields.split(separator:",").map(String.init))
        let candidates=drawn.compactMap{a -> SkyLabelCandidate? in
            guard let c=coord(a) else{return nil}
            return SkyLabelCandidate(id:a.id,coordinate:c,iconSize:CGFloat(28*iconScale*(AircraftIcons.scales[a.icon] ?? 1)),text:matched.contains(a.id) || a.id==selected ? mapLabel(a,fields:fields):"",selected:a.id==selected)
        }
        // Before the first camera callback, show icons only, never unplaced labels.
        guard let region=cameraRegion else{return [:]}
        return SkyLabelLayout.place(candidates,region:region,heading:cameraHeading,size:size)
    }
    private func routeFor(_ a:Aircraft)->String? {routeCache[routeKey(a)]?.display}
    private func mapLabel(_ a:Aircraft,fields f:Set<String>)->String {
        var parts:[String]=[]
        if f.contains("callsign"){parts.append(a.title)}
        if f.contains("registration"),let r=a.registration,r != a.title{parts.append(r)}
        if f.contains("type"),let t=a.type{parts.append(t)}
        let identity=parts.joined(separator:" ")
        let route=f.contains("route") ? routeFor(a)?.replacingOccurrences(of:" – ",with:"-") ?? "":""
        parts=[]
        if f.contains("altitude"),let alt=SkyFormat.labelAltitude(a){parts.append(alt)}
        if f.contains("speed"),let speed=a.speed{parts.append("\(Int(speed))kt")}
        if f.contains("vertical_rate"),let rate=number(a.raw["baro_rate"]) ?? number(a.raw["geom_rate"]),abs(rate)>=200{parts.append(rate>0 ? "↑":"↓")}
        if f.contains("squawk"),let squawk=string(a.raw["squawk"]){parts.append(squawk)}
        return [identity,route,parts.joined(separator:" ")].filter{!$0.isEmpty}.joined(separator:"\n")
    }
    private func routeKey(_ a:Aircraft)->String {a.id+"|"+(a.callsign?.uppercased() ?? "")}
    private func selectionMetadata(_ a:Aircraft)->[String:Any] {
        var result=enriched[a.id] ?? [:]
        // Route identity includes the current callsign, not just the airframe.
        result.removeValue(forKey:"route")
        if let route=routeCache[routeKey(a)]?.display{result["route"]=route}
        return result
    }
    private func acceptDetails(_ row:[String:Any],for a:Aircraft,at now:Date) {
        let key=routeKey(a)
        let display=string(row["route"])
        if display != nil || routeCache[key]?.display==nil {
            routeCache[key]=LocalRouteEntry(display:display,updated:now)
        }
        var merged=enriched[a.id] ?? [:]
        for (field,value) in row where field != "route" && !(value is NSNull) {
            if let s=value as? String,s.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty{continue}
            merged[field]=value
        }
        if !NSDictionary(dictionary:merged).isEqual(NSDictionary(dictionary:enriched[a.id] ?? [:])){enriched[a.id]=merged}
        if let current=active,routeKey(current)==key {
            var next=metadata
            for (field,value) in selectionMetadata(current){next[field]=value}
            if !NSDictionary(dictionary:next).isEqual(NSDictionary(dictionary:metadata)){metadata=next}
        }
    }
    private func hydrateServerRoutes(_ aircraft:[Aircraft]) async {
        guard !analytics.isEmpty,!Task.isCancelled else{return}
        let missing=aircraft.filter{$0.validHex && $0.callsign != nil && routeFor($0)==nil}
        for start in stride(from:0,to:missing.count,by:80){
            let batch=Array(missing[start..<min(start+80,missing.count)])
            let items=batch.map{$0.id.uppercased()+":"+($0.callsign ?? "")}.joined(separator:",")
            guard let json=try? await LocalAPI.shared.json(analytics,"/api/live/routes/cached",["items":items]),!Task.isCancelled,
                  let rows=json["aircraft"] as? [String:[String:Any]] else{return}
            for a in batch {
                if let row=rows[a.id.uppercased()],string(row["callsign"])==a.callsign?.uppercased(),let route=string(row["route"]),routeFor(a)==nil{
                    routeCache[routeKey(a)]=LocalRouteEntry(display:route,updated:Date())
                }
            }
        }
    }
    private func pollRoutes() async {
        var attempted:[String:Date]=[:]
        var lastHydration=Date.distantPast
        while !Task.isCancelled {
            if !analytics.isEmpty {
                let now=Date()
                if now.timeIntervalSince(lastHydration)>=5 && !planes.isEmpty{lastHydration=now;await hydrateServerRoutes(planes)}
                let candidates=planes.filter{a in
                    guard a.validHex,a.callsign != nil else{return false}
                    let k=routeKey(a),cached=routeCache[k]
                    guard k != priorityRouteKey else{return false}
                    return SkyRouteWarmup.due(updated:cached?.updated,hasRoute:cached?.display != nil,attempted:attempted[k],now:now)
                }.sorted{a,b in
                    // Selected first, then positioned aircraft, then new arrivals before refreshes.
                    if (a.id==selected) != (b.id==selected){return a.id==selected}
                    let aNew=routeCache[routeKey(a)]==nil,bNew=routeCache[routeKey(b)]==nil
                    if aNew != bNew{return aNew}
                    let ap=a.lat != nil && a.lon != nil,bp=b.lat != nil && b.lon != nil
                    if ap != bp{return ap}
                    return a.id<b.id
                }
                let batch=Array(candidates.prefix(24))
                if !batch.isEmpty {
                    for a in batch{attempted[routeKey(a)]=now}
                    let items=batch.map{$0.id.uppercased()+":"+($0.callsign ?? "")}.joined(separator:",")
                    if let data=try? await LocalAPI.shared.json(analytics,"/api/live/details",["items":items]),!Task.isCancelled,let rows=data["aircraft"] as? [String:[String:Any]] {
                        for a in batch {if let row=rows[a.id.uppercased()]{acceptDetails(row,for:a,at:Date())}}
                    }
                }
                if attempted.count>1024{attempted=attempted.filter{now.timeIntervalSince($0.value)<900}}
                let stale=routeCache.filter{now.timeIntervalSince($0.value.updated)>=900}.map(\.key)
                if !stale.isEmpty{for k in stale{routeCache.removeValue(forKey:k)}}
                if enriched.count>1024{let current=Set(planes.map(\.id));enriched=enriched.filter{current.contains($0.key)}}
            }
            // One bounded batch in flight. New callsigns become eligible immediately.
            do {try await Task.sleep(for:.seconds(2))}catch{return}
        }
    }
    private func fetchPhoto(_ a:Aircraft) async {
        let info=await SkyVisiblePhotoStore.shared.prepare(base:analytics,hex:a.id,registration:a.registration,external:allowExternalPhotos)
        guard !Task.isCancelled,selected==a.id else{return}
        if let info {preparedPhotos.put(base:analytics,hex:a.id,external:allowExternalPhotos,info:info);photoHex=a.id;photo=info.fields}
    }
    private func warmVisiblePhotos() async {
        guard isActive,phase == .active,!fixture,prefetchPhotos else{return}
        while !Task.isCancelled {
            if expanded{
                do{try await Task.sleep(for:.seconds(1))}catch{return}
                continue
            }
            if let region=cameraRegion {
                let candidates=visible.filter{a in
                    guard a.validHex,let lat=a.lat,let lon=a.lon else{return false}
                    let delta=abs(lon-region.center.longitude)
                    return abs(lat-region.center.latitude)<=region.span.latitudeDelta*0.55 && min(delta,360-delta)<=region.span.longitudeDelta*0.55
                }.sorted{a,b in
                    if a.id==selected{return b.id != selected}
                    if b.id==selected{return false}
                    let da=abs((a.lat ?? 0)-region.center.latitude)+abs((a.lon ?? 0)-region.center.longitude)
                    let db=abs((b.lat ?? 0)-region.center.latitude)+abs((b.lon ?? 0)-region.center.longitude)
                    return da<db
                }
                // Re-evaluate the viewport before every request; never launch a burst on a zoom.
                for a in candidates {
                    if Task.isCancelled{return}
                    if await SkyVisiblePhotoStore.shared.needsWarmup(base:analytics,hex:a.id,registration:a.registration,external:allowExternalPhotos) {
                        if let info=await SkyVisiblePhotoStore.shared.prepare(base:analytics,hex:a.id,registration:a.registration,external:allowExternalPhotos),
                           !Task.isCancelled,let url=URL(string:info.thumbnail){
                            _=await SkyPhotoImages.shared.image(url)
                            if !Task.isCancelled{preparedPhotos.put(base:analytics,hex:a.id,external:allowExternalPhotos,info:info)}
                        }
                        break
                    }
                }
            }
            do{try await Task.sleep(for:.seconds(2))}catch{return}
        }
    }
    private func fetchAirframeIdentity(_ a:Aircraft) async {
        guard !analytics.isEmpty else{return}
        let query=["hex":a.id,"registration":a.registration ?? string(metadata["registration"]) ?? ""]
        guard let result=try? await LocalAPI.shared.json(analytics,"/api/aircraft/identity",query),
              !Task.isCancelled,selected==a.id,let identity=result["aircraft"] as? [String:Any] else{return}
        var next=enriched[a.id] ?? [:]
        for (key,value) in identity where key != "route" && !(value is NSNull) {
            if string(next[key])==nil{next[key]=value}
        }
        enriched[a.id]=next
        var current=metadata
        for (key,value) in next where key != "route" && string(current[key])==nil{current[key]=value}
        if !NSDictionary(dictionary:current).isEqual(NSDictionary(dictionary:metadata)){metadata=current}
    }
    private func fetchMetadata(_ a:Aircraft) async {
        guard !analytics.isEmpty else{return}
        let key=routeKey(a)
        let code=a.id.uppercased()
        // Restore the immediate on-selection request that worked in 0.3.3.
        // The warmup worker skips this key until the selected request is complete.
        priorityRouteKey=key
        defer{if priorityRouteKey==key{priorityRouteKey=nil}}
        let query=code+(a.callsign.map{":"+String($0)} ?? "")
        if routeCache[key]?.display==nil || enriched[a.id]==nil {
            if let j=try? await LocalAPI.shared.json(analytics,"/api/live/details",["items":query]),
               !Task.isCancelled,let row=(j["aircraft"] as? [String:[String:Any]])?[code] {
                acceptDetails(row,for:a,at:Date())
            }
        }
        guard !Task.isCancelled,let current=active,routeKey(current)==key else{return}
        if a.registration==nil || a.type==nil || string(a.raw["desc"])==nil {
            if let details=try? await LocalAPI.shared.json(analytics,"/api/aircraft/"+a.id),!Task.isCancelled,
               let current=active,routeKey(current)==key,let historic=details["aircraft"] as? [String:Any]{
                var merged=metadata
                for (k,v) in historic where k != "route" && string(merged[k])==nil{merged[k]=v}
                if !NSDictionary(dictionary:merged).isEqual(NSDictionary(dictionary:metadata)){metadata=merged}
                var identity=enriched[a.id] ?? [:]
                for (k,v) in historic where k != "route" && string(identity[k])==nil{identity[k]=v}
                enriched[a.id]=identity
            }
        }
        // A busy server resolver may return an empty route. Retry once, without
        // blocking the sheet or generating requests on every receiver tick.
        if a.callsign != nil,routeCache[key]?.display==nil {
            do{try await Task.sleep(for:.seconds(3))}catch{return}
            guard !Task.isCancelled,let current=active,routeKey(current)==key,routeCache[key]?.display==nil else{return}
            if let j=try? await LocalAPI.shared.json(analytics,"/api/live/details",["items":query]),
               !Task.isCancelled,let row=(j["aircraft"] as? [String:[String:Any]])?[code]{acceptDetails(row,for:a,at:Date())}
        }
    }
    private func dismissAircraft(){selected=nil;expanded=false;following=false;trace=[];photo=nil;photoHex=nil;metadata=[:]}
    private func select(_ a:Aircraft,_ follow:Bool) {
        if selected != a.id {
            expanded=false;trace=liveTrails[a.id] ?? [];metadata=selectionMetadata(a)
            if let ready=preparedPhotos.get(base:analytics,hex:a.id,external:allowExternalPhotos){photo=ready.fields;photoHex=a.id}
            else{photo=nil;photoHex=nil}
            photoRequested=true
            selected=a.id
        }
        following=follow
        if follow,let c=coord(a){followPosition(c)}
    }
    private func followPosition(_ c:CLLocationCoordinate2D){if let r=cameraRegion{withAnimation(.linear(duration:0.9)){camera = .region(MKCoordinateRegion(center:c,span:r.span))}}else{recenter(c)}}
    private func recenter(_ c:CLLocationCoordinate2D) {camera = .region(MKCoordinateRegion(center:c,latitudinalMeters:120000,longitudinalMeters:120000))}
    private func poll() async {
        guard !base.isEmpty else {error="Configure your local tar1090 address in More.";return}
        var delay=1.0
        if let info=try? await LocalAPI.shared.json(base,"/data/receiver.json"),!Task.isCancelled {
            delay=min(10,max(1,(number(info["refresh"]) ?? 1000)/1000))
            if let lat=number(info["lat"]),let lon=number(info["lon"]),(-90...90).contains(lat),(-180...180).contains(lon) {let c=CLLocationCoordinate2D(latitude:lat,longitude:lon);if receiver==nil{recenter(c)};receiver=c}
        }
        while !Task.isCancelled {
            do {
                let obj=try await LocalAPI.shared.json(base,"/data/aircraft.json")
                guard !Task.isCancelled else{return}
                guard let rows=obj["aircraft"] as? [[String:Any]] else {throw LANError.badPayload}
                var unique:[String:Aircraft]=[:]
                rows.compactMap{row in Aircraft(enrich(row))}.forEach {unique[$0.id]=$0}
                planes=unique.values.sorted{$0.id<$1.id};last=Date();error=nil
                let now=number(obj["now"]) ?? Date().timeIntervalSince1970
                if Date().timeIntervalSince1970-now>90 {error="Receiver snapshot is stale."}
                let previous=lastSnapshot;lastSnapshot=now
                if trailsEnabled && (previous==nil || now-(previous ?? now)>15){backfillTask?.cancel();backfillTask=Task{await backfill(from:max(previous ?? trailCutoff(now),trailCutoff(now)),to:now)}}
                var next:[String:[TracePoint]]=[:]
                for a in planes {
                    guard let lat=a.lat,let lon=a.lon,(number(a.raw["seen_pos"]) ?? 0)<60,trailsEnabled else{continue}
                    let t=now-(number(a.raw["seen_pos"]) ?? 0)
                    // Full-contact trails already contain the retained points;
                    // avoid filtering/copying every historical point each tick.
                    var points=liveTrails[a.id] ?? []
                    if !trailFullContact{points=points.filter{$0.time>=trailCutoff(now)}}
                    if let last=points.last,t-last.time>600 {points=[]}
                    if points.last.map({t>$0.time && (lat != $0.lat || lon != $0.lon)}) ?? true {points.append(TracePoint(time:t,lat:lat,lon:lon,altitude:a.altitude,ground:a.ground,newLeg:false))}
                    next[a.id]=points
                }
                liveTrails=next
                if let a=active,let lat=a.lat,let lon=a.lon {
                    let t=now-(number(a.raw["seen_pos"]) ?? 0)
                    if trace.last.map({t>$0.time && (lat != $0.lat || lon != $0.lon)}) ?? true{trace.append(TracePoint(time:t,lat:lat,lon:lon,altitude:a.altitude,ground:a.ground,newLeg:false))}
                    if following && !expanded{followPosition(.init(latitude:lat,longitude:lon))}
                }else if selected != nil{dismissAircraft()}
            } catch {if Task.isCancelled{return};self.error="Receiver unavailable · \(error.localizedDescription)"}
            do {try await Task.sleep(for:.seconds(error == nil ? delay : max(5,delay)))} catch {return}
        }
    }
    private func loadTrace(_ id:String) async {
        let prefix="/data/traces/"+String(id.suffix(2))+"/trace_"
        while !Task.isCancelled {
            async let f=try? LocalAPI.shared.json(base,prefix+"full_"+id+".json")
            async let r=try? LocalAPI.shared.json(base,prefix+"recent_"+id+".json")
            let (full,recent)=await(f,r)
            if Task.isCancelled || selected != id{return}
            if full != nil || recent != nil {let server=TracePoint.merge(TracePoint.parse(full ?? [:]),TracePoint.parse(recent ?? [:]));trace=TracePoint.currentLeg(SkyChunkHistory.merge(trace,server,cutoff:0))}
            do {try await Task.sleep(for:.seconds(10))} catch {return}
        }
    }
}


