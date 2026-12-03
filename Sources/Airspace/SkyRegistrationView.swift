import SwiftUI
import Foundation

// This is an aircraft identity/history view, not a scheduled flight tracker.
// No global history, inferred route, or invented airframe age is displayed.
struct SkyRegistrationView:View {
    let a:Aircraft
    let analytics:String
    let metadata:[String:Any]
    let photo:[String:Any]?
    let route:String?
    @Environment(\.dismiss) private var dismiss
    @State private var detail:[String:Any]=[:]
    @State private var loading=true
    @State private var error:String?
    private var identity:[String:Any]{metadata.merging(detail["aircraft"] as? [String:Any] ?? [:]){old,new in string(old)==nil ? new:old}}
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
                    if let thumb=url("thumbnail_url"){
                        SkyPhotoView(url:url("large_url") ?? thumb,fallback:thumb)
                            .frame(height:225).clipped().clipShape(RoundedRectangle(cornerRadius:14))
                            .overlay(alignment:.bottomTrailing){
                                if let credit=string(photo?["photographer"]){
                                    if let link=url("photo_link"){Link("© "+credit+" · planespotters.net",destination:link).font(.caption2).padding(6).background(.black.opacity(0.65))}
                                    else{Text("© "+credit).font(.caption2).padding(6).background(.black.opacity(0.65))}
                                }
                            }
                    }
                    SkyTileGrid(values:[
                        ("Aircraft",field(["desc","aircraft_type_desc","description","aircraft_type"]) ?? a.type),
                        ("Type code",a.type ?? field(["aircraft_type"])),
                        ("Serial number",field(["serial_number","serial","msn","serialnumber"]) ?? "—"),
                        ("Age",age ?? "—"),("Mode S",a.id.uppercased()),
                        ("Airline",field(["airline","operator"]) ?? "—"),("Operator",field(["operator"]) ?? "—"),
                        ("Country of registration",country.map{(SkyCountry.flag(a.id).map{$0+" "} ?? "")+$0})
                    ])
                    Text("CURRENT FLIGHT").font(.caption.weight(.medium)).foregroundStyle(SkyColors.dim)
                    VStack(alignment:.leading,spacing:5){
                        Text(a.title).font(.headline)
                        if let route{Text(route).foregroundStyle(SkyColors.accent)}
                        Text("Live receiver observation").font(.caption).foregroundStyle(SkyColors.dim)
                    }.skyCard()
                    Text("LOCAL FLIGHT HISTORY").font(.caption.weight(.medium)).foregroundStyle(SkyColors.dim)
                    if loading{ProgressView().frame(maxWidth:.infinity)}
                    if let error{HStack{Text(error).font(.caption).foregroundStyle(SkyColors.dim);Spacer();Button("Retry"){Task{await load()}}.font(.caption)}}
                    if !loading && history.isEmpty && error==nil{Text("No recorded sessions available.").font(.caption).foregroundStyle(SkyColors.dim)}
                    ForEach(history.indices,id:\.self){i in
                        let row=history[i]
                        HStack{
                            VStack(alignment:.leading,spacing:4){
                                Text(dateText(row["day_bucket"])).font(.headline)
                                if let duration=number(row["best_session_duration"]){Text("\(Int(duration/60)) min recorded session").font(.caption).foregroundStyle(SkyColors.dim)}
                            }
                            Spacer()
                            Image(systemName:"antenna.radiowaves.left.and.right").foregroundStyle(SkyColors.dim)
                        }.skyCard()
                    }
                    Text("History shows days recorded by your own receiver, not worldwide flight history.").font(.caption2).foregroundStyle(SkyColors.dim)
                }.padding(12)
            }.background(SkyColors.bg).navigationTitle(registration).navigationBarTitleDisplayMode(.inline)
                .toolbar{ToolbarItem(placement:.confirmationAction){Button("Done"){dismiss()}}}
        }.task{await load()}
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
