import SwiftUI
struct LocalRouteEntry {
    let display:String?
    let updated:Date
    var route:[String:Any]? {
        guard let display else{return nil}
        let codes=display.components(separatedBy:" – ").map{$0.trimmingCharacters(in:.whitespaces)}
        guard codes.count==2,codes.allSatisfy({(3...4).contains($0.count)}) else{return nil}
        // Local endpoint supplies display codes only; don't invent countries or plausibility.
        let airports=codes.map{[$0.count==3 ? "iata":"icao":$0]}
        return ["airports":airports]
    }
}
struct AircraftPhotoCard:View {
    let photo:[String:Any]
    @Binding var requested:Bool
    private func safeURL(_ key:String)->URL? {
        guard let s=string(photo[key]),let u=URL(string:s),u.scheme=="https",u.user==nil,u.password==nil else{return nil}
        return u
    }
    var body:some View {
        VStack(alignment:.leading,spacing:8) {
            if let u=safeURL("thumbnail_url") {
                if requested {
                    AsyncImage(url:u){phase in
                        switch phase {case .success(let image):image.resizable().scaledToFit();case .failure:Text("Photograph unavailable").foregroundStyle(SkyColors.dim);default:ProgressView()}
                    }.frame(maxHeight:220).clipShape(RoundedRectangle(cornerRadius:10))
                }else{Button("Load cached aircraft photograph"){requested=true}.buttonStyle(.bordered)}
                if let credit=string(photo["photographer"]) {if let link=safeURL("photo_link"){Link("© "+credit,destination:link).font(.caption)}else{Text("© "+credit).font(.caption)}}
                Text("Photo metadata from your local cache. Loading the image uses its original HTTPS host.").font(.caption2).foregroundStyle(SkyColors.dim)
            }
        }
    }
}
struct AircraftAlertEditor:View {
    @Environment(\.dismiss) private var dismiss
    let base:String
    let aircraft:Aircraft
    @State private var field="registration"
    @State private var label=""
    @State private var pattern=""
    @State private var distance="20"
    @State private var minAltitude=""
    @State private var maxAltitude=""
    @State private var backup=false
    @State private var busy=false
    @State private var error:String?
    var body:some View {
        NavigationStack {
            Form {
                TextField("Name",text:$label)
                Picker("Match by",selection:$field){ForEach(["registration","type","callsign","hex","operator","military"],id:\.self){Text($0.capitalized)}}
                if field != "military"{TextField("Pattern",text:$pattern).textInputAutocapitalization(.characters).autocorrectionDisabled()}
                Section("Limits · blank means any") {
                    TextField("Distance (km)",text:$distance).keyboardType(.decimalPad)
                    TextField("Minimum altitude (ft)",text:$minAltitude).keyboardType(.numbersAndPunctuation)
                    TextField("Maximum altitude (ft)",text:$maxAltitude).keyboardType(.numbersAndPunctuation)
                }
                Toggle("Backup APIs",isOn:$backup)
                if let error{Text(error).foregroundStyle(.red)}
                Button("Save to existing server"){
                    busy=true;error=nil
                    Task{
                        defer{busy=false}
                        do {
                            let result=try await LocalAPI.shared.post(base,"/api/alerts/rule",["field":field,"label":label,"pattern":pattern,"max_km":distance,"min_ft":minAltitude,"max_ft":maxAltitude,"backup_apis":backup,"enabled":true])
                            guard result["ok"] as? Bool==true else{throw LANError.badPayload}
                            dismiss()
                        }catch{self.error=error.localizedDescription}
                    }
                }.disabled(busy || (field != "military" && pattern.isEmpty))
            }.navigationTitle("New aircraft alert").toolbar{ToolbarItem(placement:.cancellationAction){Button("Cancel"){dismiss()}.disabled(busy)}}
             .onAppear{label=aircraft.title;field=aircraft.registration == nil ? "hex":"registration";setPattern()}
             .onChange(of:field){_,_ in setPattern()}
        }
    }
    private func setPattern(){switch field{case "registration":pattern=aircraft.registration ?? "";case "type":pattern=aircraft.type ?? "";case "callsign":pattern=aircraft.callsign ?? "";case "hex":pattern=aircraft.id.uppercased();case "military":pattern="YES";default:pattern=""}}
}
