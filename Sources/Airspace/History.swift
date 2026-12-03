import SwiftUI
import MapKit

struct HistoryView: View {
    @Environment(\.skyFloatingBottomPadding) private var floatingBottom
    let base:String
    let receiver:String
    var initialQuery:String=""
    @AppStorage("historySearches") private var recentData=Data()
    @State private var query=""
    @State private var mode="Aircraft"
    @State private var rows:[[String:Any]]=[]
    @State private var selected:String?
    @State private var detail:[String:Any]?
    @State private var error:String?
    @State private var loading=false
    @State private var page=1
    @State private var more=false
    @State private var limitDates=false
    @State private var start=Date().addingTimeInterval(-7*86400)
    @State private var end=Date()
    @State private var trackDay:Date?
    @State private var shownDay:Date?
    private var recent:[String] {(try? JSONDecoder().decode([String].self,from:recentData)) ?? []}
    private var displayRows:[[String:Any]] {
        if mode=="Aircraft" || !limitDates{return rows}
        let cal=Calendar.current
        return rows.filter{row in guard let d=dayDate(row["day_bucket"]) else{return false};return d>=cal.startOfDay(for:start) && d<(cal.date(byAdding:.day,value:1,to:cal.startOfDay(for:end)) ?? end)}
    }
    var body:some View {
        VStack(spacing:0) {
            ScreenHeader(title:"History")
            ScrollView {
                VStack(alignment:.leading,spacing:10) {
                    Picker("Search mode",selection:$mode){Text("Aircraft").tag("Aircraft");Text("Recorded days").tag("Days")}.pickerStyle(.segmented)
                    TextField(mode=="Aircraft" ? "Registration, callsign, hex, type":"Callsign, hex, type, registration",text:$query).textInputAutocapitalization(.characters).autocorrectionDisabled().skyCard()
                        .onSubmit{remember(query)}
                    if query.isEmpty && !recent.isEmpty {
                        ScrollView(.horizontal,showsIndicators:false){HStack{ForEach(recent,id:\.self){q in Button(q){query=q}.buttonStyle(.bordered)};Button("Clear"){recentData=Data()}.font(.caption)}}
                    }
                    if mode=="Days" {
                        Toggle("Date range",isOn:$limitDates).skyCard()
                        if limitDates {VStack{DatePicker("From",selection:$start,displayedComponents:.date);DatePicker("To",selection:$end,displayedComponents:.date);Text("Dates filter the loaded local pages; load more to search earlier records.").font(.caption).foregroundStyle(SkyColors.dim)}.skyCard()}
                    }
                    if loading{ProgressView().frame(maxWidth:.infinity)}
                    if let error {ErrorCard(message:error)}
                    ForEach(displayRows.indices,id:\.self){i in
                        let a=displayRows[i]
                        Button {remember(query);selected=string(a["icao"]);detail=nil;shownDay=dayDate(a["day_bucket"])} label:{
                            HStack {VStack(alignment:.leading,spacing:4){
                                Text(string(a["registration"]) ?? string(a["callsign"]) ?? string(a["icao"]) ?? "—").font(.headline)
                                Text([string(a["aircraft_type"]),string(a["last_callsign"]),string(a["operator"])].compactMap{$0}.joined(separator:" · ")).font(.caption).foregroundStyle(SkyColors.dim)
                                if let d=dayDate(a["day_bucket"]){Text(d.formatted(date:.abbreviated,time:.omitted)).font(.caption).foregroundStyle(SkyColors.dim)}
                            };Spacer();Image(systemName:"chevron.right")}.skyCard()
                        }.buttonStyle(.plain)
                    }
                    if more {Button("Load more recorded days"){Task{await load(append:true)}}.buttonStyle(.bordered).disabled(loading)}
                    if !loading && error==nil && displayRows.isEmpty {Text("No matching local records in the loaded results.").foregroundStyle(SkyColors.dim).font(.caption)}
                    Text("History from your receiver only. Worldwide Sky History is not queried.").font(.caption2).foregroundStyle(SkyColors.dim)
                }.padding(16).padding(.bottom,floatingBottom)
            }.refreshable{await load(append:false)}
        }.onAppear{if query.isEmpty{query=initialQuery}}
         .task(id:base+"|"+query+"|"+mode){
            do {try await Task.sleep(for:.milliseconds(350));await load(append:false)}catch{}
         }
         .sheet(isPresented:Binding(get:{selected != nil},set:{if !$0 {selected=nil;detail=nil;shownDay=nil}})) {
            NavigationStack {
                ScrollView {
                    if let d=detail {
                        VStack(alignment:.leading,spacing:10) {
                            if let a=d["aircraft"] as? [String:Any] {
                                VStack(alignment:.leading,spacing:8){
                                    Text(string(a["registration"]) ?? selected?.uppercased() ?? "Aircraft").font(.title2.bold())
                                    Text([string(a["aircraft_type"]),string(a["operator"]),string(a["last_callsign"])].compactMap{$0}.joined(separator:" · ")).font(.subheadline)
                                    DisclosureGroup("Aircraft details"){ForEach(a.keys.sorted(),id:\.self){k in HStack{Text(k).foregroundStyle(SkyColors.dim);Spacer();Text(String(describing:a[k] ?? "—"))}.font(.caption)}}
                                }.skyCard()
                            }
                            if let day=shownDay{Button("Replay selected day"){trackDay=day}.buttonStyle(.borderedProminent)}
                            let days=d["days"] as? [[String:Any]] ?? []
                            Text("Recorded sessions · \(days.count)").font(.headline)
                            ForEach(days.indices,id:\.self){i in
                                let item=days[i]
                                if let day=dayDate(item["day_bucket"]) {
                                    Button {trackDay=day}label:{HStack{VStack(alignment:.leading){Text(day.formatted(date:.abbreviated,time:.omitted));if let duration=number(item["best_session_duration"]){Text("\(Int(duration/60)) min longest session").font(.caption).foregroundStyle(SkyColors.dim)}};Spacer();Image(systemName:"map")}.skyCard()}.buttonStyle(.plain)
                                }
                            }
                            DisclosureGroup("Recent observations"){
                                let sightings=d["sightings"] as? [[String:Any]] ?? []
                                ForEach(sightings.indices,id:\.self){i in let item=sightings[i];HStack {Text(number(item["seen_at"]).map{Date(timeIntervalSince1970:$0).formatted(date:.abbreviated,time:.shortened)} ?? "—");Spacer();Text(number(item["altitude"]).map{"\(Int($0)) ft"} ?? "—")}.font(.caption)}
                            }.skyCard()
                        }.padding()
                    } else {ProgressView().padding()}
                }.navigationTitle(selected?.uppercased() ?? "History").toolbar{ToolbarItem(placement:.confirmationAction){Button("Done"){selected=nil}}}
            }.task(id:selected) {
                if let id=selected,id.range(of:"^[0-9a-fA-F]{6}$",options:.regularExpression) != nil {
                    do{detail=try await LocalAPI.shared.json(base,"/api/aircraft/"+id)}catch{detail=["aircraft":["Error":error.localizedDescription]]}
                }
            }.sheet(isPresented:Binding(get:{trackDay != nil},set:{if !$0{trackDay=nil}})){
                if let day=trackDay,let id=selected {HistoryTrackView(receiver:receiver,hex:id,day:day)}
            }
         }
    }
    private func remember(_ q:String){let value=q.trimmingCharacters(in:.whitespacesAndNewlines);if !value.isEmpty{let list=Array(([value]+recent.filter{$0 != value}).prefix(10));if let data=try? JSONEncoder().encode(list){recentData=data}}}
    private func dayDate(_ value:Any?)->Date? {
        if let n=number(value){return Date(timeIntervalSince1970:n)}
        if let s=string(value){let f=DateFormatter();f.dateFormat="yyyy-MM-dd";f.timeZone=TimeZone(secondsFromGMT:0);return f.date(from:s)}
        return nil
    }
    private func load(append:Bool) async {
        guard !base.isEmpty else{error="Configure your local server in More.";return}
        loading=true;defer{loading=false}
        if !append {page=1;rows=[];more=false}
        do {
            if mode=="Aircraft" {
                let j=try await LocalAPI.shared.json(base,"/api/aircraft",["q":query,"limit":"100"])
                guard !Task.isCancelled else{return};rows=j["items"] as? [[String:Any]] ?? []
            }else{
                var q=query
                if !query.isEmpty,let j=try? await LocalAPI.shared.json(base,"/api/aircraft",["q":query,"limit":"30"]),let item=(j["items"] as? [[String:Any]])?.first(where:{string($0["registration"])?.uppercased()==query.uppercased()}),let id=string(item["icao"]){q=id}
                let n=append ? page+1:1
                let j=try await LocalAPI.shared.json(base,"/api/database/rows",["table":"aircraft_track_daily","q":q,"page":String(n),"limit":"50"])
                guard !Task.isCancelled else{return}
                let result=j["rows"] as? [[String:Any]] ?? []
                rows=append ? rows+result:result;page=n;more=j["has_more"] as? Bool==true
            }
            error=nil
        }catch{if !Task.isCancelled{self.error=error.localizedDescription}}
    }
}
struct SkyReplayInterval:Identifiable {
    let start:Date
    let end:Date
    let live:Bool
    var id:Date{start}
}
struct HistoryTrackView:View {
    @Environment(\.dismiss) private var dismiss
    let receiver:String
    let hex:String
    let day:Date
    var analytics:String=""
    var interval:SkyReplayInterval?=nil
    var aircraft:Aircraft?=nil
    var route:String?=nil
    @AppStorage("iconScale") private var iconScale=1.0
    @AppStorage("mapStyle") private var mapStyle="Standard"
    @AppStorage("skyMapLabelFields") private var labelFields="callsign,type,route,altitude,speed"
    @State private var mapHeading=0.0
    @State private var points:[TracePoint]=[]
    @State private var error:String?
    @State private var camera:MapCameraPosition = .automatic
    @State private var progress=0.0
    @State private var playing=false
    var body:some View {
        NavigationStack{
            VStack(spacing:8){
                if let error{ErrorCard(message:error).padding()}
                Map(position:$camera,interactionModes:[.pan,.zoom,.rotate]){
                    ForEach(SkyTrailRun.runs(points)){run in
                        MapPolyline(coordinates:run.points.map(coord)).stroke(SkyColors.altitude(run.altitude,run.ground),style:StrokeStyle(lineWidth:3,lineCap:.round,lineJoin:.round,dash:run.gap ? [3,5]:[]))
                    }
                    if !points.isEmpty,let marker=replayAircraft{
                        let p=points[min(points.count-1,Int(progress))]
                        Annotation("",coordinate:coord(p),anchor:.center){
                            SkyAircraftMarker(aircraft:marker,scale:iconScale,mapHeading:mapHeading,matched:true,selected:true,label:replayLabel(marker),tap:{},hold:{})
                        }
                    }
                }.mapStyle(replayStyle)
                 .onMapCameraChange(frequency:.onEnd){context in mapHeading=context.camera.heading}
                if !points.isEmpty{
                    let p=points[min(points.count-1,Int(progress))]
                    HStack{Button{playing.toggle()}label:{Image(systemName:playing ? "pause.fill":"play.fill")};Slider(value:$progress,in:0...Double(max(1,points.count-1)),step:1);Text(Date(timeIntervalSince1970:p.time).formatted(date:.omitted,time:.standard)).font(.caption.monospacedDigit())}.padding()
                }
            }.navigationTitle(hex.uppercased()).toolbar{ToolbarItem(placement:.confirmationAction){Button("Done"){dismiss()}}}
        }.task{
            let f=DateFormatter();f.dateFormat="yyyy/MM/dd";f.timeZone=TimeZone(secondsFromGMT:0)
            let id=hex.lowercased()
            guard id.range(of:"^[0-9a-f]{6}$",options:.regularExpression) != nil else{return}
            if let interval {
                var recorded:[TracePoint]=[]
                if !analytics.isEmpty,let j=try? await LocalAPI.shared.json(analytics,"/api/aircraft/track",["hex":id,"start":String(interval.start.timeIntervalSince1970),"end":String(interval.end.timeIntervalSince1970)]){
                    recorded=TracePoint.parse(j)
                }
                if interval.live{
                    if !analytics.isEmpty,let j=try? await LocalAPI.shared.json(analytics,"/api/live/tracks",["items":id]),let rows=j["aircraft"] as? [String:[String:Any]] {
                        recorded=SkyChunkHistory.merge(recorded,TracePoint.parse(rows[id.uppercased()] ?? [:]),cutoff:interval.start.timeIntervalSince1970)
                    }
                    let prefix="/data/traces/"+String(id.suffix(2))+"/trace_"
                    async let full=try? LocalAPI.shared.json(receiver,prefix+"full_"+id+".json")
                    async let recent=try? LocalAPI.shared.json(receiver,prefix+"recent_"+id+".json")
                    let (f,r)=await(full,recent)
                    recorded=SkyChunkHistory.merge(recorded,TracePoint.merge(TracePoint.parse(f ?? [:]),TracePoint.parse(r ?? [:])),cutoff:interval.start.timeIntervalSince1970)
                    recorded=TracePoint.currentLeg(recorded)
                }else if recorded.isEmpty,let j=try? await LocalAPI.shared.json(receiver,"/globe_history/"+f.string(from:day)+"/traces/"+String(id.suffix(2))+"/trace_full_"+id+".json"){
                    recorded=TracePoint.parse(j).filter{$0.time>=interval.start.timeIntervalSince1970 && $0.time<=interval.end.timeIntervalSince1970}
                }
                points=recorded
            }else if let j=try? await LocalAPI.shared.json(receiver,"/globe_history/"+f.string(from:day)+"/traces/"+String(id.suffix(2))+"/trace_full_"+id+".json"){
                points=TracePoint.parse(j)
            }
            if let p=points.first{camera = .region(MKCoordinateRegion(center:coord(p),latitudinalMeters:150000,longitudinalMeters:150000))}
            if points.isEmpty{error="No recorded positions available for this session."}
        }.task(id:playing){
            while playing && !Task.isCancelled && !points.isEmpty {
                if progress>=Double(points.count-1){playing=false;return}
                do{try await Task.sleep(for:.milliseconds(200))}catch{return};progress=min(Double(points.count-1),progress+1)
            }
        }
    }
    private var replayStyle:MapStyle {switch mapStyle {case "Satellite":return .imagery;case "Hybrid":return .hybrid;default:return .standard(elevation:.flat,emphasis:.muted,pointsOfInterest:.excludingAll,showsTraffic:false)}}
    private var replayAircraft:Aircraft? {
        guard !points.isEmpty else{return nil}
        let i=min(points.count-1,max(0,Int(progress))),p=points[i]
        var raw:[String:Any]=["hex":hex,"lat":p.lat,"lon":p.lon]
        if let aircraft{raw["r"]=aircraft.registration;raw["t"]=aircraft.type;raw["category"]=aircraft.raw["category"];if interval?.live==true{raw["flight"]=aircraft.callsign}}
        if p.ground{raw["alt_baro"]="ground"}else if let altitude=p.altitude{raw["alt_baro"]=altitude}
        if points.count>1{
            let j=i>0 ? i-1:i,k=i>0 ? i:i+1
            let a=points[j],b=points[k]
            if b.time>a.time,b.time-a.time<=60,!b.newLeg{
                let r=Double.pi/180,lat1=a.lat*r,lat2=b.lat*r,dl=(b.lon-a.lon)*r
                let y=sin(dl)*cos(lat2),x=cos(lat1)*sin(lat2)-sin(lat1)*cos(lat2)*cos(dl)
                raw["track"]=(atan2(y,x)/r+360).truncatingRemainder(dividingBy:360)
                raw["gs"]=CLLocation(latitude:a.lat,longitude:a.lon).distance(from:CLLocation(latitude:b.lat,longitude:b.lon))/1852*3600/(b.time-a.time)
            }
        }
        return Aircraft(raw)
    }
    private func replayLabel(_ a:Aircraft)->String {
        let f=Set(labelFields.split(separator:",").map(String.init));var identity:[String]=[],metrics:[String]=[]
        if f.contains("callsign"){identity.append(a.title)}
        if f.contains("registration"),let reg=a.registration,reg != a.title{identity.append(reg)}
        if f.contains("type"),let type=a.type{identity.append(type)}
        if f.contains("altitude"),let alt=SkyFormat.labelAltitude(a){metrics.append(alt)}
        if f.contains("speed"),let speed=a.speed{metrics.append("\(Int(speed))kt")}
        return [identity.joined(separator:" "),f.contains("route") && interval?.live==true ? route?.replacingOccurrences(of:" – ",with:"-") ?? "":"",metrics.joined(separator:" ")].filter{!$0.isEmpty}.joined(separator:"\n")
    }
    private func coord(_ p:TracePoint)->CLLocationCoordinate2D{.init(latitude:p.lat,longitude:p.lon)}
}
