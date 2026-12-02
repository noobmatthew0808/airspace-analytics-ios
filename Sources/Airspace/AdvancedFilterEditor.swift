import SwiftUI
struct AdvancedFilterEditor:View {
    @Environment(\.dismiss) private var dismiss
    @Binding var saved:[SavedAdvancedFilter]
    @State private var draft=SavedAdvancedFilter(name:"",ruleJSON:"{\"op\":\"all\",\"items\":[{\"field\":\"military\",\"cmp\":\"is\"}]}")
    @State private var error:String?
    var body:some View {
        NavigationStack {
            Form {
                Section("Saved rule filters") {
                    ForEach($saved){$f in
                        HStack {Toggle(f.name,isOn:$f.enabled);Button{draft=f;error=nil}label:{Image(systemName:"pencil")}.buttonStyle(.borderless)}
                    }.onDelete{saved.remove(atOffsets:$0)}
                }
                Section("Rule editor") {
                    TextField("Filter name",text:$draft.name)
                    TextEditor(text:$draft.ruleJSON).font(.system(.caption,design:.monospaced)).frame(minHeight:140).autocorrectionDisabled().textInputAutocapitalization(.never)
                    Text("Use all/any groups, field, cmp, value and optional not. Supports the original Sky App rule format.").font(.caption).foregroundStyle(SkyColors.dim)
                    Menu("Insert example") {
                        Button("Military"){draft.ruleJSON="{\"op\":\"all\",\"items\":[{\"field\":\"military\",\"cmp\":\"is\"}]}"}
                        Button("Aircraft type and altitude"){draft.ruleJSON="{\"op\":\"all\",\"items\":[{\"field\":\"type\",\"cmp\":\"in\",\"value\":[\"A388\",\"B744\"]},{\"field\":\"alt\",\"cmp\":\"lt\",\"value\":15000}]}"}
                    }
                }
                Section("Area (optional)") {
                    TextEditor(text:$draft.regionJSON).font(.system(.caption,design:.monospaced)).frame(minHeight:95).autocorrectionDisabled().textInputAutocapitalization(.never)
                    Text("Circle: {\"type\":\"circle\",\"center\":[lat,lon],\"radius_km\":25}. Polygon: {\"type\":\"polygon\",\"points\":[[lat,lon],…]}.").font(.caption).foregroundStyle(SkyColors.dim)
                    Button("Clear area"){draft.regionJSON=""}
                }
                if let error{Text(error).foregroundStyle(.red)}
                Button("Save rule"){
                    do {
                        guard !draft.name.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty else{throw RuleError.invalid("Enter a name")}
                        _=try draft.compiled()
                        if let i=saved.firstIndex(where:{$0.id==draft.id}){saved[i]=draft}else{saved.append(draft)}
                        draft=SavedAdvancedFilter(name:"",ruleJSON:draft.ruleJSON);error=nil
                    }catch{self.error=error.localizedDescription}
                }
                Button("New rule"){draft=SavedAdvancedFilter(name:"",ruleJSON:"{\"op\":\"all\",\"items\":[{\"field\":\"military\",\"cmp\":\"is\"}]}");error=nil}
            }.navigationTitle("Advanced filters").toolbar{ToolbarItem(placement:.confirmationAction){Button("Done"){dismiss()}}}
        }
    }
}
