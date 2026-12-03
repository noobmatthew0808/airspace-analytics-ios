import SwiftUI
import Foundation

// This is an aircraft identity/history view, not a scheduled flight tracker.
// No global history, inferred route, or invented airframe age is displayed.
struct SkyRegistrationView:View {
    let a:Aircraft
    let analytics:String
    let receiver:String
    let metadata:[String:Any]
    let photo:[String:Any]?
    let route:String?
    @Environment(\.dismiss) private var dismiss
    @State private var detail:[String:Any]=[:]
    @AppStorage("allowExternalAircraftPhotos") private var allowExternalPhotos=true
    @State private var gallery:[SkyPhotoInfo]=[]
    @State private var photoIndex=0
    @State private var galleryLoading=true
    @State private var replay:SkyReplayInterval?
    @State private var loading=true
    @State private var error:String?
    private var identity:[String:Any]{metadata.merging(detail["aircraft"] as? [String:Any] ?? [:]){old,new in string(new)==nil ? old:new}}
    private var registration:String{a.registration ?? string(identity["registration"]) ?? a.id.uppercased()}
    private var country:String?{string(identity["country"]) ?? SkyCountry.of(a.id)}
    private func field(_ keys:[String])->String?{for k in keys{if let s=string(identity[k]){return s};if let s=string(a.raw[k]){return s}};return nil}
    private var age:String?{SkyAirframeAge.display(identity.merging(a.raw){old,_ in old})}
    private var history:[[String:Any]]{detail["days"] as? [[String:Any]] ?? []}
    private func url(_ key:String)->URL?{guard let value=string(photo?[key]),let u=URL(string:value),u.scheme=="https",u.host != nil else{return nil};return u}
    var body:some View{
        NavigationStack{
            ScrollView {
                VStack(alignment:.leading,spacing:12){
                    if !gallery.isEmpty {
                        TabView(selection:$photoIndex){
                            ForEach(gallery.indices,id:\.self){i in
                                let item=gallery[i]
                                if let url=URL(string:item.large),let thumb=URL(string:item.thumbnail),let link=URL(string:item.link){
                                    SkyPhotoView(url:url,fallback:thumb)
                                        .overlay(alignment:.bottomTrailing){
                                            Link("© "+item.photographer+" · "+item.source,destination:link).font(.caption2).foregroundStyle(.white).padding(6).background(.black.opacity(0.65)).padding(.bottom,gallery.count>1 ? 22:0)
                                        }.tag(i)
                                }
                            }
                        }.tabViewStyle(.page(indexDisplayMode:gallery.count>1 ? .always:.never)).frame(height:225).clipShape(RoundedRectangle(cornerRadius:14))
                    }
                    if gallery.count>1 {
                        HStack{Button{photoIndex=max(0,photoIndex-1)}label:{Image(systemName:"chevron.left")}.disabled(photoIndex==0);Spacer();Text("\(photoIndex+1) / \(gallery.count) · Swipe photos").font(.caption);Spacer();Button{photoIndex=min(gallery.count-1,photoIndex+1)}label:{Image(systemName:"chevron.right")}.disabled(photoIndex>=gallery.count-1)}.foregroundStyle(SkyColors.dim).padding(.horizontal,8)
                    }else if galleryLoading{Text("Looking for more aircraft photos…").font(.caption).foregroundStyle(SkyColors.dim)}else if gallery.count==1{Text("Only one photo available").font(.caption).foregroundStyle(SkyColors.dim)}
                    SkyTileGrid(values:[
                        ("Aircraft",field(["desc","aircraft_type_desc","description","aircraft_type"]) ?? a.type),
                        ("Type code",a.type ?? field(["aircraft_type"])),
                        ("Serial number",field(["serial_number","serial","msn","serialnumber"]) ?? "—"),
                        ("Age",age ?? "—"),("Mode S",a.id.uppercased()),
                        ("Airline",field(["airline","operator"]) ?? "—"),("Operator",field(["operator","airline","operator_icao"]) ?? "—"),("Registered owner",field(["registered_owner","ownOp"])),
                        ("Country of registration",country.map{(SkyCountry.flag(a.id).map{$0+" "} ?? "")+$0})
                    ])
                    Text("CURRENT FLIGHT").font(.caption.weight(.medium)).foregroundStyle(SkyColors.dim)
                    Button{let now=Date();replay=SkyReplayInterval(start:now.addingTimeInterval(-86400),end:now,live:true)}label:{
                    VStack(alignment:.leading,spacing:5){
                        Text(a.title).font(.headline)
                        if let route{Text(route).foregroundStyle(SkyColors.accent)}
                        HStack{Text("Live receiver observation").font(.caption);Spacer();Image(systemName:"play.circle")}.foregroundStyle(SkyColors.dim)
                    }.skyCard()}.buttonStyle(.plain)
                    Text("LOCAL FLIGHT HISTORY").font(.caption.weight(.medium)).foregroundStyle(SkyColors.dim)
                    if loading{ProgressView().frame(maxWidth:.infinity)}
                    if let error{HStack{Text(error).font(.caption).foregroundStyle(SkyColors.dim);Spacer();Button("Retry"){Task{await load()}}.font(.caption)}}
                    if !loading && history.isEmpty && error==nil{Text("No recorded sessions available.").font(.caption).foregroundStyle(SkyColors.dim)}
                    ForEach(history.indices,id:\.self){i in
                        let row=history[i]
                        Button{if let interval=interval(row){replay=interval}}label:{HStack{
                            VStack(alignment:.leading,spacing:4){
                                Text(dateText(row["day_bucket"])).font(.headline)
                                if let duration=number(row["best_session_duration"]){Text("\(Int(duration/60)) min recorded session").font(.caption).foregroundStyle(SkyColors.dim)}
                            }
                            Spacer()
                            Image(systemName:"play.circle").foregroundStyle(SkyColors.dim)
                        }.skyCard()}.buttonStyle(.plain).disabled(interval(row)==nil)
                    }
                    Text("History shows days recorded by your own receiver, not worldwide flight history.").font(.caption2).foregroundStyle(SkyColors.dim)
                }.padding(12)
            }.background(SkyColors.bg).navigationTitle(registration).navigationBarTitleDisplayMode(.inline)
                .toolbar{ToolbarItem(placement:.confirmationAction){Button("Done"){dismiss()}}}
        }.task{await load()}
         .task{await loadGallery()}
         .sheet(item:$replay){interval in HistoryTrackView(receiver:receiver,hex:a.id,day:interval.start,analytics:analytics,interval:interval,aircraft:a,route:route)}
    }
    private func loadGallery() async {
        defer{galleryLoading=false}
        if let photo,let initial=SkyPhotoInfo.local(photo){gallery=[initial]}
        guard allowExternalPhotos else{return}
        let items=await SkyPhotoLookup.shared.gallery(a.id,registration:registration)
        guard !Task.isCancelled else{return}
        var seen=Set(gallery.map(\.link))
        gallery=Array((gallery+items.filter{seen.insert($0.link).inserted}).prefix(3))
    }
    private func interval(_ row:[String:Any])->SkyReplayInterval?{
        if let start=number(row["best_session_start"]),let end=number(row["best_session_end"]),end>start,end-start<=86401{return .init(start:Date(timeIntervalSince1970:start),end:Date(timeIntervalSince1970:end),live:false)}
        let f=DateFormatter();f.dateFormat="yyyy-MM-dd";f.timeZone=TimeZone(secondsFromGMT:0)
        guard let day=number(row["day_bucket"]).map({Date(timeIntervalSince1970:$0)}) ?? string(row["day_bucket"]).flatMap({f.date(from:$0)}) else{return nil}
        return .init(start:day,end:day.addingTimeInterval(86400),live:false)
    }
    private func load() async {
        loading=true;error=nil
        defer{loading=false}
        guard a.validHex,!analytics.isEmpty else{return}
        let query=["hex":a.id,"registration":a.registration ?? string(metadata["registration"]) ?? ""]
        do{
            detail=try await LocalAPI.shared.json(analytics,"/api/aircraft/profile",query)
            if string(detail["history_status"])=="unavailable"{error="Recorded history could not be read."}
        }catch{
            // Compatible with an older Linux installation.
            do{detail=try await LocalAPI.shared.json(analytics,"/api/aircraft/"+a.id)}
            catch{
                if !Task.isCancelled{
                    if let result=try? await LocalAPI.shared.json(analytics,"/api/aircraft",["q":a.id,"limit":"10"]),
                       let rows=result["items"] as? [[String:Any]],let match=rows.first(where:{string($0["icao"])?.lowercased()==a.id}){
                        detail=["aircraft":match]
                    }
                    self.error="Local history unavailable. Aircraft details shown where known."
                }
            }
        }
    }
    private func dateText(_ value:Any?)->String {
        if let n=number(value){return Date(timeIntervalSince1970:n).formatted(date:.abbreviated,time:.omitted)}
        return string(value) ?? "Recorded day"
    }
}
