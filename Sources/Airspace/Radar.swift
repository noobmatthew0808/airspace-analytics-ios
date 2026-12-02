import SwiftUI
import MapKit

struct RadarView: View {
    let base:String
    let analytics:String
    @Environment(\.scenePhase) private var phase
    @State private var camera:MapCameraPosition = .automatic
    @State private var cameraRegion:MKCoordinateRegion?
    @AppStorage("radarCamera") private var cameraData=Data()
    @AppStorage("currentQuickFilter") private var quickData=Data()
    @AppStorage("unknownAircraftTypes") private var unknownData=Data()
    @State private var checkedAircraft=Set<String>()
    @State private var lastPollTime:Double?
    @State private var backfillActive=false
    @State private var showUnknown=false
    @State private var backfillTask:Task<Void,Never>?
    @State private var planes:[Aircraft]=[]
    @State private var receiver:CLLocationCoordinate2D?
    @AppStorage("showReceiverRings") private var showReceiverRings=true
    @State private var selected:String?
    @State private var following=false
    @State private var trace:[TracePoint]=[]
    @State private var last:Date?
    @State private var error:String?
    @State private var filter=MapFilter()
    @AppStorage("dimFiltered") private var dimFiltered=false
    @AppStorage("iconScale") private var iconScale=1.0
    @AppStorage("showGroundObjects") private var showGroundObjects=false
    @State private var showFilters=false
    @AppStorage("mapStyle") private var mapStyle="Standard"
    @AppStorage("trailSeconds") private var trailSeconds=90.0
    @AppStorage("headingMinutes") private var headingMinutes=0
    @AppStorage("mapLabelFields") private var labelFields="callsign,altitude"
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
    private var positioned:[Aircraft] {planes.filter { $0.lat != nil && $0.lon != nil && (number($0.raw["seen_pos"]) ?? 0)<60 && (showGroundObjects || !$0.nonAircraft) }}
    private var visible:[Aircraft] {positioned.filter {dimFiltered || matches($0)}}
    private var matchCount:Int {positioned.filter{matches($0)}.count}
    private var leg:[TracePoint] {TracePoint.currentLeg(trace)}
    private func matches(_ a:Aircraft)->Bool {
        filter.matches(a) && (advancedMatchers.isEmpty || advancedMatchers.contains{$0(RuleContext(aircraft:a,route:routeCache[routeKey(a)]?.route))})
    }
    private func updateAdvanced() {
        advancedMatchers=advanced.filter{$0.enabled}.compactMap{try? $0.compiled()}
        if let data=try? JSONEncoder().encode(advanced){advancedData=data}
    }
    private var unknownTypes:[UnknownAircraftType] {(try? JSONDecoder().decode([UnknownAircraftType].self,from:unknownData)) ?? []}
    private var presets:[NamedQuickFilter] {(try? JSONDecoder().decode([NamedQuickFilter].self,from:presetData)) ?? []}
    private var style:MapStyle {switch mapStyle {case "Satellite":return .imagery;case "Hybrid":return .hybrid;default:return .standard(elevation:.flat,emphasis:.muted,pointsOfInterest:.excludingAll,showsTraffic:false)}}
    private func setPresets(_ list:[NamedQuickFilter]){if let data=try? JSONEncoder().encode(list){presetData=data}}
    private func coordinate(_ p:TracePoint)->CLLocationCoordinate2D {.init(latitude:p.lat,longitude:p.lon)}
    private var headingCoords:[CLLocationCoordinate2D] {guard headingMinutes>0,let a=active,let c=coord(a),let speed=a.speed,speed>=30 else{return []};return (0...headingMinutes).map{m in let p=Geo.destination(lat:c.latitude,lon:c.longitude,bearing:a.heading,km:speed*1.852*Double(m)/60);return .init(latitude:p.0,longitude:p.1)}}
    private var active:Aircraft? {planes.first{$0.id==selected}}
    private func coord(_ a:Aircraft)->CLLocationCoordinate2D? {guard let lat=a.lat,let lon=a.lon else{return nil};return .init(latitude:lat,longitude:lon)}
    var body:some View {
        ZStack(alignment:.top) {
            Map(position:$camera,interactionModes:[.pan,.zoom]) {
                if let receiver {
                    Annotation("Receiver",coordinate:receiver) {Image(systemName:"antenna.radiowaves.left.and.right").padding(7).background(SkyColors.card,in:Circle())}
                    if showReceiverRings {
                        ForEach([20,50,100],id:\.self){ km in
                            MapPolyline(coordinates:RangeRings.outline(center:receiver,km:Double(km))).stroke(SkyColors.dim.opacity(0.65),style:StrokeStyle(lineWidth:1,dash:[5,5]))
                        }
                    }
                }
                ForEach(visible.filter{$0.id != selected}) {a in
                    if trailSeconds>0,let points=liveTrails[a.id],points.count>1 {
                        MapPolyline(coordinates:points.map(coordinate)).stroke(matches(a) ? SkyColors.altitude(a.altitude,a.ground).opacity(0.55):SkyColors.dim.opacity(0.22),lineWidth:1.5)
                    }
                }
                if headingCoords.count>1 {MapPolyline(coordinates:headingCoords).stroke(SkyColors.accent,style:StrokeStyle(lineWidth:2,dash:[5,4]))}
                ForEach(Array(leg.indices.dropFirst()),id:\.self) { i in
                    let a=leg[i-1],b=leg[i]
                    if !b.newLeg && b.time-a.time <= 600 {
                        MapPolyline(coordinates:[.init(latitude:a.lat,longitude:a.lon),.init(latitude:b.lat,longitude:b.lon)])
                            .stroke(SkyColors.altitude(a.altitude,a.ground),style:StrokeStyle(lineWidth:3,dash:b.time-a.time>60 ? [3,5] : []))
                    }
                }
                ForEach(visible) { a in
                    if let c=coord(a) {
                        Annotation("",coordinate:c,anchor:.center) {
                            VStack(spacing:1) {
                                Image("ac_"+a.icon).renderingMode(.template).resizable().scaledToFit()
                                    .frame(width:28*CGFloat(iconScale*(AircraftIcons.scales[a.icon] ?? 1)),height:28*CGFloat(iconScale*(AircraftIcons.scales[a.icon] ?? 1)))
                                    .foregroundStyle(matches(a) ? SkyColors.altitude(a.altitude,a.ground) : SkyColors.dim.opacity(0.45))
                                    .rotationEffect(.degrees(a.heading)).padding(3)
                                    .background(a.id==selected ? SkyColors.selected : .clear,in:Circle())
                                if labels && matches(a) {Text(mapLabel(a)).font(.system(size:9,weight:.semibold,design:.monospaced)).foregroundStyle(.white).padding(2).background(.black.opacity(0.65),in:RoundedRectangle(cornerRadius:3))}
                            }.onTapGesture { select(a,false) }.onLongPressGesture {select(a,true)}
                            .accessibilityLabel(a.title+" "+a.altitudeText)
                        }
                    }
                }
            }.mapStyle(style)
             .onMapCameraChange(frequency:.onEnd){context in
                cameraRegion=context.region
                if camera.positionedByUser && following {following=false}
                let r=context.region
                let saved=SavedCamera(server:base,lat:r.center.latitude,lon:r.center.longitude,latDelta:r.span.latitudeDelta,lonDelta:r.span.longitudeDelta)
                if saved.valid,let data=try? JSONEncoder().encode(saved){cameraData=data}
             }
            VStack(spacing:8) {
                HStack {
                    VStack(alignment:.leading,spacing:3) {
                        Text("\(matchCount) / \(planes.count) aircraft").font(.headline)
                        if let last {Text("Updated \(last.formatted(date:.omitted,time:.standard))").font(.caption2).foregroundStyle(SkyColors.dim)}
                    }
                    Spacer()
                    Button {showFilters=true} label:{Image(systemName:(filter.active || !advancedMatchers.isEmpty) ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle").font(.title2)}
                    Button {showLayers=true} label:{Image(systemName:"square.3.layers.3d").font(.title2)}
                    Button {if let receiver {recenter(receiver)}} label:{Image(systemName:"location").font(.title2)}
                }.skyCard()
                if let error {ErrorCard(message:error)}
                if filter.active || !advancedMatchers.isEmpty {HStack{Text("\(matchCount) matching").font(.caption);Spacer();Button("Clear"){filter=MapFilter();for i in advanced.indices{advanced[i].enabled=false};updateAdvanced()}.font(.caption)}.skyCard()}
                Spacer()
                if let a=active {
                    VStack(alignment:.leading,spacing:8) {
                        HStack {
                            VStack(alignment:.leading){Text(a.title).font(.headline);Text([a.registration ?? string(metadata["registration"]),a.type ?? string(metadata["aircraft_type"]),string(metadata["route"])].compactMap{$0}.joined(separator:" · ")).font(.caption).foregroundStyle(SkyColors.dim)}
                            Spacer()
                            Button { following.toggle();if following,let c=coord(a){recenter(c)} } label:{Image(systemName:following ? "location.fill":"location")}
                            Button {expanded=true} label:{Image(systemName:"chevron.up")}
                            Button {selected=nil;following=false;trace=[]} label:{Image(systemName:"xmark")}
                        }
                        HStack {Text(a.altitudeText).foregroundStyle(SkyColors.altitude(a.altitude,a.ground));Spacer();Text(a.speed.map{"\(Int($0)) kt"} ?? "—");Spacer();Text(a.id.uppercased()).font(.caption.monospaced())}
                    }.skyCard()
                }
            }.padding(12)
        }.sheet(isPresented:$showFilters) {
            NavigationStack {
                Form {
                    Section("Search") {TextField("Callsign, registration, hex, type",text:$filter.text).autocorrectionDisabled().textInputAutocapitalization(.characters)}
                    Section("Aircraft kinds") {
                        ForEach(AircraftKind.allCases,id:\.self) {kind in
                            Toggle(kind.rawValue,isOn:Binding(get:{filter.kinds.contains(kind)},set:{on in if on {filter.kinds.insert(kind)} else {filter.kinds.remove(kind)}}))
                        }
                    }
                    Section("Flags") {
                        ForEach(AircraftFlag.allCases,id:\.self) {flag in
                            Toggle(flag.rawValue,isOn:Binding(get:{filter.flags.contains(flag)},set:{on in if on {filter.flags.insert(flag)} else {filter.flags.remove(flag)}}))
                        }
                    }
                    Section("Altitude") {
                        Text("Minimum: \(Int(filter.minFt)) ft")
                        Slider(value:$filter.minFt,in:0...45000,step:1000).onChange(of:filter.minFt){_,v in if v>filter.maxFt {filter.maxFt=v}}
                        Text(filter.maxFt>=45000 ? "Maximum: any" : "Maximum: \(Int(filter.maxFt)) ft")
                        Slider(value:$filter.maxFt,in:0...45000,step:1000).onChange(of:filter.maxFt){_,v in if v<filter.minFt {filter.minFt=v}}
                    }
                    Section("Map appearance") {
                        Toggle("Dim other aircraft",isOn:$dimFiltered)
                        Toggle("Show non-aircraft",isOn:$showGroundObjects)
                    Toggle("Receiver range rings",isOn:$showReceiverRings)
                        Toggle("Aircraft labels",isOn:$labels)
                        Text("Icon size: \(Int(iconScale*100))%")
                        Slider(value:$iconScale,in:0.5...1.5,step:0.1)
                    }
                    Section("Saved quick filters") {
                        ForEach(presets) {p in
                            Button {filter=p.filter} label:{HStack{Text(p.name);Spacer();Image(systemName:"arrow.turn.down.left")}}
                        }.onDelete {indices in var list=presets;list.remove(atOffsets:indices);setPresets(list)}
                        TextField("Filter name",text:$presetName)
                        Button("Save current filter"){let name=presetName.trimmingCharacters(in:.whitespacesAndNewlines);guard !name.isEmpty else{return};setPresets(presets+[NamedQuickFilter(name:name,filter:filter)]);presetName=""}.disabled(presetName.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty)
                    }
                    Button("Advanced rule filters"){showFilters=false;showAdvanced=true}
                    Button("Unrecognised aircraft types (\(unknownTypes.count))"){showFilters=false;showUnknown=true}
                    Button("Reset quick filters"){filter=MapFilter()}
                }.navigationTitle("Map filters").toolbar {ToolbarItem(placement:.confirmationAction){Button("Done"){showFilters=false}}}
            }.presentationDetents([.medium,.large])
        }.sheet(isPresented:$expanded) {
            NavigationStack {
                ScrollView {
                    if let a=active {
                        VStack(alignment:.leading,spacing:8){
                            VStack(alignment:.leading,spacing:8){
                                Text(a.title).font(.title.bold())
                                if let route=string(metadata["route"]){Label(route,systemImage:"airplane.departure").font(.headline)}
                                HStack{Text(a.altitudeText).foregroundStyle(SkyColors.altitude(a.altitude,a.ground));Spacer();Text(a.speed.map{"\(Int($0)) kt"} ?? "—")}
                                if let source=string(metadata["source"]){Text(source).font(.caption).foregroundStyle(SkyColors.dim)}
                                if let distance=number(metadata["distance_km"]){Text("\(distance.formatted(.number.precision(.fractionLength(1)))) km from receiver")}
                                HStack {
                                    Button("Past flights"){expanded=false;showPast=true}.buttonStyle(.bordered)
                                    Button("Alert me"){alertAircraft=a;expanded=false;showAlertPage=true}.buttonStyle(.bordered)
                                }
                            }.skyCard()
                            if let photo {AircraftPhotoCard(photo:photo,requested:$photoRequested).skyCard()}
                            DisclosureGroup("Receiver metadata"){ForEach(metadata.keys.sorted(),id:\.self){k in HStack{Text(k);Spacer();Text(String(describing:metadata[k] ?? "—"))}.font(.caption)}}.skyCard()
                            DisclosureGroup("All ADS-B fields"){ForEach(a.raw.keys.sorted(),id:\.self){key in HStack(alignment:.top){Text(key).foregroundStyle(SkyColors.dim);Spacer();Text(String(describing:a.raw[key] ?? "—")).multilineTextAlignment(.trailing)}.font(.caption).padding(.vertical,4)}}.skyCard()
                        }.padding()
                    }
                }.navigationTitle(active?.title ?? "Aircraft").toolbar {ToolbarItem(placement:.confirmationAction){Button("Done"){expanded=false}}}
            }.presentationDetents([.medium,.large])
        }.sheet(isPresented:$showAdvanced){AdvancedFilterEditor(saved:$advanced,aircraft:planes,receiver:receiver)}
         .onAppear{
            advanced=(try? JSONDecoder().decode([SavedAdvancedFilter].self,from:advancedData)) ?? [];updateAdvanced()
            filter=(try? JSONDecoder().decode(MapFilter.self,from:quickData)) ?? MapFilter()
            if let saved=try? JSONDecoder().decode(SavedCamera.self,from:cameraData),saved.server==base,saved.valid {
                let r=MKCoordinateRegion(center:.init(latitude:saved.lat,longitude:saved.lon),span:.init(latitudeDelta:saved.latDelta,longitudeDelta:saved.lonDelta));cameraRegion=r;camera = .region(r)
            }
         }
         .onChange(of:filter){_,value in if let data=try? JSONEncoder().encode(value){quickData=data}}
         .onDisappear{backfillTask?.cancel();backfillTask=nil}
         .sheet(isPresented:$showUnknown){NavigationStack{List{ForEach(unknownTypes){t in VStack(alignment:.leading){Text(t.type).font(.headline);Text([t.description,t.category,"\(t.count) seen"].compactMap{$0}.joined(separator:" · ")).font(.caption)}};Button("Clear list",role:.destructive){unknownData=Data();checkedAircraft=[]}}.navigationTitle("Unknown types").toolbar{ToolbarItem(placement:.confirmationAction){Button("Done"){showUnknown=false}}}}
         .onChange(of:showAdvanced){_,open in if !open{updateAdvanced()}}
         .sheet(isPresented:$showLayers) {
            NavigationStack {
                Form {
                    Picker("Map style",selection:$mapStyle){ForEach(["Standard","Satellite","Hybrid"],id:\.self){Text($0)}}
                    Section("Trails") {
                        Text("Recent trails: \(Int(trailSeconds)) seconds")
                        Slider(value:$trailSeconds,in:0...300,step:30)
                        Picker("Heading projection",selection:$headingMinutes){ForEach([0,1,2,5,10,15,20,30],id:\.self){Text($0==0 ? "Off":"\($0) min").tag($0)}}
                    }
                    Section("Aircraft labels") {
                        Toggle("Show labels",isOn:$labels)
                        ForEach(["callsign","registration","type","route","altitude","speed","vertical_rate","squawk"],id:\.self){f in
                            Toggle(f.replacingOccurrences(of:"_",with:" ").capitalized,isOn:Binding(get:{labelFields.split(separator:",").contains(Substring(f))},set:{on in
                                var fields=Set(labelFields.split(separator:",").map(String.init));if on{fields.insert(f)}else{fields.remove(f)};labelFields=fields.sorted().joined(separator:",")
                            }))
                        }
                    }
                }.navigationTitle("Map layers").toolbar{ToolbarItem(placement:.confirmationAction){Button("Done"){showLayers=false}}}
            }.presentationDetents([.medium,.large])
        }.sheet(isPresented:$showAlertPage) {if let a=alertAircraft {AircraftAlertEditor(base:analytics,aircraft:a)}}
         .sheet(isPresented:$showPast) {HistoryView(base:analytics,receiver:base,initialQuery:active?.id ?? "")}
         .task(id:selected ?? "") {metadata=[:];photo=nil;photoRequested=false;if let a=active,a.validHex {await fetchMetadata(a);await fetchPhoto(a)}}
         .task(id:base+"|"+String(describing:phase)+"|"+String(advancedMatchers.count)+"|"+labelFields) {if phase == .active {await pollRoutes()}}
         .task(id:base+"|"+String(describing:phase)) { if phase == .active {await poll()} }
         .task(id:selected) {trace=selected.flatMap{liveTrails[$0]} ?? [];if let id=selected, id.range(of:"^[0-9a-f]{6}$",options:.regularExpression) != nil {await loadTrace(id)}}
    }
    private func mapLabel(_ a:Aircraft)->String {
        let f=Set(labelFields.split(separator:",").map(String.init))
        var parts:[String]=[]
        if f.contains("callsign"){parts.append(a.title)}
        if f.contains("registration"),let r=a.registration,r != a.title{parts.append(r)}
        if f.contains("type"),let t=a.type{parts.append(t)}
        if f.contains("route"),let display=routeCache[routeKey(a)]?.display{parts.append(display)}
        if f.contains("altitude"){parts.append(a.altitudeText)}
        if f.contains("speed"),let speed=a.speed{parts.append("\(Int(speed))kt")}
        if f.contains("vertical_rate"),let rate=number(a.raw["baro_rate"]) ?? number(a.raw["geom_rate"]),abs(rate)>=200{parts.append(rate>0 ? "↑":"↓")}
        if f.contains("squawk"),let squawk=string(a.raw["squawk"]){parts.append(squawk)}
        return parts.joined(separator:" ")
    }
    private func routeKey(_ a:Aircraft)->String {a.id+"|"+(a.callsign ?? "")}
    private func pollRoutes() async {
        while !Task.isCancelled {
            if !analytics.isEmpty && (labelFields.contains("route") || advanced.contains(where:{$0.enabled && ($0.ruleJSON.contains("route") || $0.ruleJSON.contains("origin") || $0.ruleJSON.contains("destination"))})) {
                let now=Date()
                let batch=Array(positioned.filter{$0.validHex && $0.callsign != nil && (routeCache[routeKey($0)].map{now.timeIntervalSince($0.updated)>120} ?? true)}.prefix(60))
                if !batch.isEmpty {
                    let items=batch.map{$0.id.uppercased()+":"+($0.callsign ?? "")}.joined(separator:",")
                    if let data=try? await LocalAPI.shared.json(analytics,"/api/live/details",["items":items]),!Task.isCancelled,let rows=data["aircraft"] as? [String:[String:Any]] {
                        for a in batch {routeCache[routeKey(a)]=LocalRouteEntry(display:string(rows[a.id.uppercased()]?["route"]),updated:now)}
                    }
                }
                routeCache=routeCache.filter{now.timeIntervalSince($0.value.updated)<900}
            }
            do {try await Task.sleep(for:.seconds(30))}catch{return}
        }
    }
    private func fetchPhoto(_ a:Aircraft) async {
        guard let j=try? await LocalAPI.shared.json(analytics,"/api/database/rows",["table":"photo_cache","q":a.id,"limit":"10"]),!Task.isCancelled,selected==a.id else{return}
        photo=(j["rows"] as? [[String:Any]])?.first{string($0["icao"])?.lowercased()==a.id && string($0["thumbnail_url"]) != nil}
    }
    private func fetchMetadata(_ a:Aircraft) async {
        let code=a.id.uppercased()
        let query=code+(a.callsign.map{":"+String($0)} ?? "")
        guard let j=try? await LocalAPI.shared.json(analytics,"/api/live/details",["items":query]),!Task.isCancelled,selected==a.id else{return}
        metadata=(j["aircraft"] as? [String:[String:Any]])?[code] ?? [:]
        routeCache[routeKey(a)]=LocalRouteEntry(display:string(metadata["route"]),updated:Date())
    }
    private func select(_ a:Aircraft,_ follow:Bool) {selected=a.id;following=follow;if follow,let c=coord(a){recenter(c)}}
    private func recenter(_ c:CLLocationCoordinate2D) {camera = .region(MKCoordinateRegion(center:c,latitudinalMeters:120000,longitudinalMeters:120000))}
    private func followPosition(_ c:CLLocationCoordinate2D){if let r=cameraRegion{camera = .region(MKCoordinateRegion(center:c,span:r.span))}else{recenter(c)}}
    private func poll() async {
        guard !base.isEmpty else {error="Configure your local tar1090 address in More.";return}
        var delay=1.0
        if let info=try? await LocalAPI.shared.json(base,"/data/receiver.json"),!Task.isCancelled {
            delay=min(10,max(0.5,(number(info["refresh"]) ?? 1000)/1000))
            if let lat=number(info["lat"]),let lon=number(info["lon"]),(-90...90).contains(lat),(-180...180).contains(lon) {let c=CLLocationCoordinate2D(latitude:lat,longitude:lon);if receiver==nil && cameraRegion==nil{recenter(c)};receiver=c}
        }
        while !Task.isCancelled {
            do {
                let obj=try await LocalAPI.shared.json(base,"/data/aircraft.json")
                guard !Task.isCancelled else{return}
                guard let rows=obj["aircraft"] as? [[String:Any]] else {throw LANError.badPayload}
                var unique:[String:Aircraft]=[:]
                rows.compactMap(Aircraft.init).forEach {unique[$0.id]=$0}
                planes=unique.values.sorted{$0.id<$1.id}
                let now=number(obj["now"]) ?? Date().timeIntervalSince1970
                last=Date(timeIntervalSince1970:now)
                error=Date().timeIntervalSince1970-now>90 ? "Receiver snapshot is stale.":nil
                recordUnknownTypes(planes)
                let previous=lastPollTime;lastPollTime=now
                if trailSeconds>0 && !backfillActive && (previous==nil || now-(previous ?? now)>15) {
                    let from=max(previous ?? now-trailSeconds,now-trailSeconds)
                    backfillTask=Task{await backfill(from:from,to:now)}
                }
                var next:[String:[TracePoint]]=[:]
                for a in planes {
                    guard let lat=a.lat,let lon=a.lon,(number(a.raw["seen_pos"]) ?? 0)<60,trailSeconds>0 else{continue}
                    let t=now-(number(a.raw["seen_pos"]) ?? 0)
                    var points=(liveTrails[a.id] ?? []).filter{$0.time>=now-trailSeconds}
                    if let last=points.last,t-last.time>600 {points=[]}
                    if points.last.map({t>$0.time && (lat != $0.lat || lon != $0.lon)}) ?? true {points.append(TracePoint(time:t,lat:lat,lon:lon,altitude:a.altitude,ground:a.ground,newLeg:false))}
                    next[a.id]=Array(points.suffix(240))
                }
                liveTrails=next
                if let a=active,let lat=a.lat,let lon=a.lon {
                    let t=now-(number(a.raw["seen_pos"]) ?? 0)
                    if trace.last.map({t>$0.time && (lat != $0.lat || lon != $0.lon)}) ?? true{trace.append(TracePoint(time:t,lat:lat,lon:lon,altitude:a.altitude,ground:a.ground,newLeg:false))}
                    if following{followPosition(.init(latitude:lat,longitude:lon))}
                }
            } catch {if Task.isCancelled{return};self.error="Receiver unavailable · \(error.localizedDescription)"}
            do {try await Task.sleep(for:.seconds(error == nil ? delay : max(5,delay)))} catch {return}
        }
    }
    private func recordUnknownTypes(_ list:[Aircraft]){
        var records=unknownTypes,changed=false
        for a in list where checkedAircraft.insert(a.id).inserted {
            guard let type=a.type?.uppercased(),AircraftIcons.exact[type]==nil,!AircraftIcons.prefixes.contains(where:{type.hasPrefix($0.0)}) else{continue}
            if let i=records.firstIndex(where:{$0.type==type}){records[i].count+=1}
            else{records.append(UnknownAircraftType(type:type,description:string(a.raw["desc"]),category:string(a.raw["category"]),count:1))}
            changed=true
        }
        if changed,let data=try? JSONEncoder().encode(Array(records.sorted{$0.type<$1.type}.prefix(1000))){unknownData=data}
    }
    private func backfill(from:Double,to:Double) async {
        guard !backfillActive else{return};backfillActive=true;defer{backfillActive=false}
        guard let index=try? await LocalAPI.shared.json(base,"/chunks/chunks.json"),!Task.isCancelled else{return}
        let names=ChunkHistory.candidates(index,from:from)
        let allowed=Set(planes.map(\.id))
        for name in names.suffix(5) {
            if Task.isCancelled{return}
            guard let data=try? await LocalAPI.shared.json(base,"/chunks/"+name),!Task.isCancelled else{continue}
            for (id,pts) in ChunkHistory.points(data,from:from,to:to,allowed:allowed){
                liveTrails[id]=ChunkHistory.merged(liveTrails[id] ?? [],pts,cutoff:(lastPollTime ?? to)-trailSeconds)
            }
        }
    }
    private func loadTrace(_ id:String) async {
        let prefix="/data/traces/"+String(id.suffix(2))+"/trace_"
        while !Task.isCancelled {
            async let f=try? LocalAPI.shared.json(base,prefix+"full_"+id+".json")
            async let r=try? LocalAPI.shared.json(base,prefix+"recent_"+id+".json")
            let (full,recent)=await(f,r)
            if Task.isCancelled || selected != id{return}
            if full != nil || recent != nil {let server=TracePoint.merge(TracePoint.parse(full ?? [:]),TracePoint.parse(recent ?? [:]));let end=server.last?.time ?? 0;trace=server+trace.filter{$0.time>end}}
            do {try await Task.sleep(for:.seconds(10))} catch {return}
        }
    }
}
