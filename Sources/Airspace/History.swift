import SwiftUI
struct HistoryView: View {
    let base:String
    @State private var query=""
    @State private var rows:[[String:Any]]=[]
    @State private var selected:String?
    @State private var details:[String:Any]?
    @State private var error:String?
    var body:some View {
        VStack(spacing:0) {
            ScreenHeader(title:"History")
            TextField("Registration, callsign, hex, type",text:$query).textInputAutocapitalization(.characters).autocorrectionDisabled().skyCard().padding(.horizontal)
            ScrollView {
                VStack(spacing:8) {
                    if let error {ErrorCard(message:error)}
                    ForEach(rows.indices,id:\.self){i in
                        let a=rows[i]
                        Button {selected=string(a["icao"]);details=nil} label:{
                            HStack {VStack(alignment:.leading){Text(string(a["registration"]) ?? string(a["icao"]) ?? "—").font(.headline);Text([string(a["aircraft_type"]),string(a["last_callsign"]),string(a["operator"])].compactMap{$0}.joined(separator:" · ")).font(.caption).foregroundStyle(SkyColors.dim)};Spacer();Image(systemName:"chevron.right")}
                            .skyCard()
                        }.buttonStyle(.plain)
                    }
                }.padding(16)
            }
        }.task(id:base+"|"+query) {
            guard !base.isEmpty else {error="Configure your local server in More.";return}
            do {try await Task.sleep(for:.milliseconds(350));let j=try await LocalAPI.shared.json(base,"/api/aircraft",["q":query,"limit":"60"]);guard !Task.isCancelled else{return};rows=j["items"] as? [[String:Any]] ?? [];error=nil}catch{if !Task.isCancelled{self.error=error.localizedDescription}}
        }.sheet(isPresented:Binding(get:{selected != nil},set:{if !$0 {selected=nil;details=nil}})) {
            NavigationStack {
                ScrollView {
                    if let d=details {
                        VStack(alignment:.leading,spacing:8) {
                            if let a=d["aircraft"] as? [String:Any] {
                                ForEach(a.keys.sorted(),id:\.self){k in HStack{Text(k).foregroundStyle(SkyColors.dim);Spacer();Text(String(describing:a[k] ?? "—"))}.font(.caption).skyCard()}
                            }
                            Text("Recent sightings: \((d["sightings"] as? [[String:Any]])?.count ?? 0)").skyCard()
                            Text("Recorded days: \((d["days"] as? [[String:Any]])?.count ?? 0)").skyCard()
                        }.padding()
                    } else {Text("Loading historical details…")}
                }.navigationTitle(selected?.uppercased() ?? "History").toolbar{ToolbarItem(placement:.confirmationAction){Button("Done"){selected=nil}}}
            }.task(id:selected) {if let id=selected,id.range(of:"^[0-9a-fA-F]{6}$",options:.regularExpression) != nil {do{details=try await LocalAPI.shared.json(base,"/api/aircraft/"+id)}catch{details=["aircraft":["Error":error.localizedDescription]]}}}
        }
    }
}
struct AlertsOverview: View {
    let base:String
    @State private var count:Int?
    @State private var error:String?
    var body:some View {
        VStack(spacing:12) {
            ScreenHeader(title:"Alerts")
            if let count {Text("\(count) configured rules").skyCard().padding(.horizontal)}
            if let error {ErrorCard(message:error).padding(.horizontal)}
            if let url=try? LANAddress.url(base,path:"/analytics") {
                Link(destination:URL(string:url.absoluteString+"#alerts") ?? url){Label("Manage existing alerts on local website",systemImage:"safari")}.skyCard().padding(.horizontal)
            }
            Text("Native alert editing is not yet implemented. Existing server notifications are unchanged.").font(.caption).foregroundStyle(SkyColors.dim).padding(.horizontal)
            Spacer()
        }.task(id:base) {
            guard !base.isEmpty else{error="Configure your local server in More.";return}
            do {let j=try await LocalAPI.shared.json(base,"/api/alerts");count=(j["rules"] as? [[String:Any]])?.count;error=nil}
            catch {self.error=error.localizedDescription}
        }
    }
}
