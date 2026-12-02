import SwiftUI
import MapKit

struct RadarView: View {
    let base:String
    @Environment(\.scenePhase) private var phase
    @State private var camera:MapCameraPosition = .automatic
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
    @State private var showGroundObjects=false
    @State private var showFilters=false
    @State private var satellite=false
    @State private var labels=true
    @State private var expanded=false
    private var positioned:[Aircraft] {planes.filter { $0.lat != nil && $0.lon != nil && (number($0.raw["seen_pos"]) ?? 0)<60 && (showGroundObjects || !$0.nonAircraft) }}
    private var visible:[Aircraft] {positioned.filter {dimFiltered || filter.matches($0)}}
    private var matchCount:Int {positioned.filter{filter.matches($0)}.count}
    private var leg:[TracePoint] {TracePoint.currentLeg(trace)}
    private var active:Aircraft? {planes.first{$0.id==selected}}
    private func coord(_ a:Aircraft)->CLLocationCoordinate2D? {guard let lat=a.lat,let lon=a.lon else{return nil};return .init(latitude:lat,longitude:lon)}
    var body:some View {
        ZStack(alignment:.top) {
            Map(position:$camera,interactionModes:[.pan,.zoom]) {
                if let receiver {
                    Annotation("Receiver",coordinate:receiver) {Image(systemName:"antenna.radiowaves.left.and.right").padding(7).background(SkyColors.card,in:Circle())}
                    if showReceiverRings {
                        ForEach([20,50,100],id:\.self){ km in
                            MapPolyline(coordinates:RangeRings.outline(center:receiver,km:Double(km)))
                                .stroke(SkyColors.dim.opacity(0.65),style:StrokeStyle(lineWidth:1,dash:[5,5]))
                        }
                    }
                }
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
                                    .foregroundStyle(filter.matches(a) ? SkyColors.altitude(a.altitude,a.ground) : SkyColors.dim.opacity(0.45))
                                    .rotationEffect(.degrees(a.heading)).padding(3)
                                    .background(a.id==selected ? SkyColors.selected : .clear,in:Circle())
                                if labels && filter.matches(a) {Text(a.title).font(.system(size:9,weight:.semibold,design:.monospaced)).foregroundStyle(.white).padding(2).background(.black.opacity(0.65),in:RoundedRectangle(cornerRadius:3))}
                            }.onTapGesture { select(a,false) }.onLongPressGesture {select(a,true)}
                            .accessibilityLabel(a.title+" "+a.altitudeText)
                        }
                    }
                }
            }.mapStyle(satellite ? .hybrid : .standard(elevation:.flat,emphasis:.muted,pointsOfInterest:.excludingAll,showsTraffic:false))
            VStack(spacing:8) {
                HStack {
                    VStack(alignment:.leading,spacing:3) {
                        Text("\(matchCount) / \(planes.count) aircraft").font(.headline)
                        if let last {Text("Updated \(last.formatted(.dateTime.hour(.twoDigits(amPM:.omitted)).minute(.twoDigits).second(.twoDigits).locale(Locale(identifier:"en_GB"))))").font(.caption2).foregroundStyle(SkyColors.dim)}
                    }
                    Spacer()
                    Button {showFilters=true} label:{Image(systemName:filter.active ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle").font(.title2)}
                    Button {satellite.toggle()} label:{Image(systemName:"square.3.layers.3d").font(.title2)}
                    Button {if let receiver {recenter(receiver)}} label:{Image(systemName:"location").font(.title2)}
                }.skyCard()
                if let error {ErrorCard(message:error)}
                Spacer()
                if let a=active {
                    VStack(alignment:.leading,spacing:8) {
                        HStack {
                            VStack(alignment:.leading){Text(a.title).font(.headline);Text([a.registration,a.type].compactMap{$0}.joined(separator:" · ")).font(.caption).foregroundStyle(SkyColors.dim)}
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
                    Button("Reset filters"){filter=MapFilter()}
                }.navigationTitle("Map filters").toolbar {ToolbarItem(placement:.confirmationAction){Button("Done"){showFilters=false}}}
            }.presentationDetents([.medium,.large])
        }.sheet(isPresented:$expanded) {
            NavigationStack {
                ScrollView {
                    if let a=active {VStack(alignment:.leading,spacing:8){ForEach(a.raw.keys.sorted(),id:\.self){key in HStack(alignment:.top){Text(key).foregroundStyle(SkyColors.dim);Spacer();Text(String(describing:a.raw[key] ?? "—")).multilineTextAlignment(.trailing)}.font(.caption).skyCard()}}.padding()}
                }.navigationTitle(active?.title ?? "Aircraft").toolbar {ToolbarItem(placement:.confirmationAction){Button("Done"){expanded=false}}}
            }.presentationDetents([.medium,.large])
        }.task(id:base+"|"+String(describing:phase)) { if phase == .active {await poll()} }
         .task(id:selected) {trace=[];if let id=selected, id.range(of:"^[0-9a-f]{6}$",options:.regularExpression) != nil {await loadTrace(id)}}
    }
    private func select(_ a:Aircraft,_ follow:Bool) {selected=a.id;following=follow;if follow,let c=coord(a){recenter(c)}}
    private func recenter(_ c:CLLocationCoordinate2D) {camera = .region(MKCoordinateRegion(center:c,latitudinalMeters:120000,longitudinalMeters:120000))}
    private func poll() async {
        guard !base.isEmpty else {error="Configure your local tar1090 address in More.";return}
        var delay=1.0
        if let info=try? await LocalAPI.shared.json(base,"/data/receiver.json"),!Task.isCancelled {
            delay=min(10,max(0.5,(number(info["refresh"]) ?? 1000)/1000))
            if let lat=number(info["lat"]),let lon=number(info["lon"]),(-90...90).contains(lat),(-180...180).contains(lon) {let c=CLLocationCoordinate2D(latitude:lat,longitude:lon);if receiver==nil{recenter(c)};receiver=c}
        }
        while !Task.isCancelled {
            do {
                let obj=try await LocalAPI.shared.json(base,"/data/aircraft.json")
                guard !Task.isCancelled else{return}
                guard let rows=obj["aircraft"] as? [[String:Any]] else {throw LANError.badPayload}
                var unique:[String:Aircraft]=[:]
                rows.compactMap(Aircraft.init).forEach {unique[$0.id]=$0}
                planes=unique.values.sorted{$0.id<$1.id};last=Date();error=nil
                if following,let a=active,let c=coord(a){recenter(c)}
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
            if full != nil || recent != nil {trace=TracePoint.merge(TracePoint.parse(full ?? [:]),TracePoint.parse(recent ?? [:]))}
            do {try await Task.sleep(for:.seconds(10))} catch {return}
        }
    }
}
