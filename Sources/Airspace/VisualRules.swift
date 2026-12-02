import SwiftUI
import MapKit

// Editable draft mirrors Sky App RuleDraft.kt. Raw JSON remains available for imported complex rules.
struct VisualRule:Identifiable {
    var id=UUID()
    var group=false
    var mode="all"
    var negated=false
    var items:[VisualRule]=[]
    var field="type"
    var cmp="eq"
    var a=""
    var b=""
    var flag=true
    static func from(_ j:[String:Any])->VisualRule? {
        if let op=string(j["op"]){
            guard ["all","any"].contains(op),let values=j["items"] as? [[String:Any]] else{return nil}
            let items=values.compactMap(from)
            guard items.count==values.count else{return nil}
            return VisualRule(group:true,mode:op,negated:j["not"] as? Bool ?? false,items:items)
        }
        guard let f=string(j["field"]),let c=string(j["cmp"]),j["list"]==nil else{return nil}
        let v=j["value"],values=v as? [Any]
        func text(_ v:Any?)->String{if let s=string(v){return s};if let n=number(v){return n.formatted(.number.grouping(.never))};return ""}
        return VisualRule(negated:j["not"] as? Bool ?? false,field:f,cmp:c=="in" ? "eq":c,a:c=="between" ? text(values?.first):(values?.map{text($0)}.joined(separator:", ") ?? text(v)),b:c=="between" ? text(values?.last):"",flag:v as? Bool ?? true)
    }
    var comparisons:[String] {
        if AdvancedRules.numberFields.contains(field){return ["lt","lte","gt","gte","eq","between","exists"]}
        if AdvancedRules.flagFields.contains(field){return ["is"]}
        return ["eq","glob","contains","regex","between","exists"]
    }
    func json()->[String:Any] {
        if group{return ["op":mode,"not":negated,"items":items.map{$0.json()}]}
        func scalar(_ text:String)->Any {
            let trimmed=text.trimmingCharacters(in:.whitespacesAndNewlines)
            if AdvancedRules.numberFields.contains(field),let d=Double(trimmed.replacingOccurrences(of:",",with:".").replacingOccurrences(of:" ",with:"")),d.isFinite{return d}
            return trimmed
        }
        let value:Any
        if ["is","exists"].contains(cmp){value=flag}
        else if cmp=="between"{value=[scalar(a),scalar(b)]}
        else if !AdvancedRules.numberFields.contains(field) && ["eq","glob","contains"].contains(cmp){value=a.components(separatedBy:",").map{$0.trimmingCharacters(in:.whitespacesAndNewlines)}.filter{!$0.isEmpty}}
        else{value=scalar(a)}
        return ["field":field,"cmp":cmp,"not":negated,"value":value]
    }
    func encoded()throws->String {
        let obj=json();_=try AdvancedRules.compile(obj)
        let d=try JSONSerialization.data(withJSONObject:obj,options:[.prettyPrinted,.sortedKeys])
        guard let s=String(data:d,encoding:.utf8) else{throw RuleError.invalid("Invalid rule")};return s
    }
}
struct VisualRuleCard:View {
    @Binding var node:VisualRule
    let depth:Int
    var body:some View {AnyView(content)}
    private var content:some View {
        VStack(alignment:.leading,spacing:10){
            if node.group {
                HStack{
                    Picker("Match",selection:$node.mode){Text("All").tag("all");Text("Any").tag("any")}.pickerStyle(.segmented)
                    Toggle("Not",isOn:$node.negated).labelsHidden()
                    Text("Not").font(.caption)
                }
                ForEach($node.items){$child in
                    VStack(alignment:.leading,spacing:6){
                        HStack{Text(child.group ? "Group":"Condition").font(.caption).foregroundStyle(SkyColors.dim);Spacer();Button(role:.destructive){node.items.removeAll{$0.id==child.id}}label:{Image(systemName:"minus.circle")}.buttonStyle(.plain)}
                        VisualRuleCard(node:$child,depth:depth+1)
                    }.padding(10).background(SkyColors.bg,in:RoundedRectangle(cornerRadius:12))
                }
                HStack {
                    Button("Add condition"){node.items.append(VisualRule())}.buttonStyle(.bordered)
                    if depth<4{Button("Add group"){node.items.append(VisualRule(group:true,items:[VisualRule()]))}.buttonStyle(.bordered)}
                }
            }else{
                Picker("Field",selection:$node.field){
                    ForEach(AdvancedRules.textFields+AdvancedRules.numberFields+AdvancedRules.flagFields,id:\.self){Text(title($0)).tag($0)}
                }.onChange(of:node.field){_,_ in if !node.comparisons.contains(node.cmp){node.cmp=node.comparisons[0]}}
                Picker("Comparison",selection:$node.cmp){ForEach(node.comparisons,id:\.self){Text(comparison($0)).tag($0)}}
                if ["is","exists"].contains(node.cmp){
                    Toggle(node.cmp=="exists" ? "Known":"Yes",isOn:$node.flag)
                }else{
                    TextField(node.cmp=="between" ? "Low":"Value",text:$node.a).textInputAutocapitalization(.never).autocorrectionDisabled()
                    if node.cmp=="between"{TextField("High",text:$node.b).textInputAutocapitalization(.never).autocorrectionDisabled()}
                }
                Toggle("Negate condition",isOn:$node.negated)
            }
        }
    }
    private func title(_ f:String)->String {switch f{case "reg":return "Registration";case "alt":return "Altitude (ft)";case "gs":return "Ground speed (kt)";case "hex":return "ICAO hex";default:return f.replacingOccurrences(of:"_",with:" ").capitalized}}
    private func comparison(_ c:String)->String {switch c{case "eq":return "Equals / one of";case "lt":return "Below";case "lte":return "At most";case "gt":return "Above";case "gte":return "At least";case "glob":return "Wildcard";case "regex":return "Regular expression";case "exists":return "Known / unknown";default:return c.capitalized}}
}
struct VisualRuleEditor:View {
    @Environment(\.dismiss) private var dismiss
    @Binding var json:String
    let aircraft:[Aircraft]
    @State private var root=VisualRule(group:true,items:[VisualRule()])
    @State private var error:String?
    @State private var parsed=true
    private var matchCount:Int? {
        guard let m=try? AdvancedRules.compile(root.json()) else{return nil}
        return aircraft.filter{m(RuleContext(aircraft:$0))}.count
    }
    var body:some View {
        NavigationStack {
            ScrollView{
                VStack(alignment:.leading,spacing:12){
                    if let count=matchCount{Text("\(count) live matches (without area or route enrichment)").font(.caption).foregroundStyle(SkyColors.dim)}
                    if parsed{VisualRuleCard(node:$root,depth:1).skyCard()}else{ErrorCard(message:"Existing rule needs the JSON editor. It has not been changed.")}
                    if let error{ErrorCard(message:error)}
                    Button("Apply conditions"){do{json=try root.encoded();dismiss()}catch{self.error=error.localizedDescription}}.buttonStyle(.borderedProminent).disabled(!parsed)
                }.padding()
            }.navigationTitle("Conditions").toolbar{ToolbarItem(placement:.cancellationAction){Button("Cancel"){dismiss()}}}
        }.onAppear{
            if let obj=(try? JSONSerialization.jsonObject(with:Data(json.utf8))) as? [String:Any],let value=VisualRule.from(obj),value.group{root=value}else{parsed=false}
        }
    }
}
struct VisualAreaEditor:View {
    @Environment(\.dismiss) private var dismiss
    @Binding var json:String
    let receiver:CLLocationCoordinate2D?
    @State private var mode="circle"
    @State private var center:CLLocationCoordinate2D?
    @State private var radius=25.0
    @State private var points:[CLLocationCoordinate2D]=[]
    @State private var position:MapCameraPosition = .automatic
    @State private var error:String?
    private var region:RuleRegion {
        mode=="circle" ? RuleRegion(type:"circle",center:center.map{[$0.latitude,$0.longitude]},radius_km:radius) : RuleRegion(type:"polygon",points:points.map{[$0.latitude,$0.longitude]})
    }
    var body:some View {
        NavigationStack {
            VStack(spacing:12){
                Picker("Area type",selection:$mode){Text("Circle").tag("circle");Text("Polygon").tag("polygon")}.pickerStyle(.segmented).padding(.horizontal)
                MapReader{proxy in
                    Map(position:$position,interactionModes:[.pan,.zoom]){
                        if mode=="circle",let c=center{MapCircle(center:c,radius:radius*1000).foregroundStyle(SkyColors.accent.opacity(0.12)).stroke(SkyColors.accent,lineWidth:2);Annotation("Centre",coordinate:c){Image(systemName:"plus.circle.fill").foregroundStyle(SkyColors.accent)}}
                        if mode=="polygon"{
                            if points.count>=3{MapPolygon(coordinates:points).foregroundStyle(SkyColors.accent.opacity(0.12)).stroke(SkyColors.accent,lineWidth:2)}
                            if points.count==2{MapPolyline(coordinates:points).stroke(SkyColors.accent,lineWidth:2)}
                            ForEach(points.indices,id:\.self){i in Annotation("",coordinate:points[i]){Text("\(i+1)").font(.caption2.bold()).padding(5).background(SkyColors.selected,in:Circle())}}
                        }
                    }.mapStyle(.standard(elevation:.flat,emphasis:.muted,pointsOfInterest:.excludingAll,showsTraffic:false))
                    .simultaneousGesture(SpatialTapGesture().onEnded{value in if let c=proxy.convert(value.location,from:.local){if mode=="circle"{center=c}else if points.count<500{points.append(c)}}})
                }
                if mode=="circle"{VStack{Text("Radius \(radius.formatted(.number.precision(.fractionLength(1)))) km");Slider(value:$radius,in:0.5...500,step:0.5);Text("Tap the map to move the centre.").font(.caption)}.padding(.horizontal)}
                else{HStack{Button("Undo"){if !points.isEmpty{points.removeLast()}}.disabled(points.isEmpty);Spacer();Text("\(points.count) corners");Spacer();Button("Clear"){points=[]}}.padding(.horizontal)}
                if let error{Text(error).font(.caption).foregroundStyle(.red)}
                HStack {
                    Button("Remove area",role:.destructive){json="";dismiss()}
                    Spacer()
                    Button("Apply area"){do{try region.check();json=String(decoding:try JSONEncoder().encode(region),as:UTF8.self);dismiss()}catch{self.error=error.localizedDescription}}.buttonStyle(.borderedProminent)
                }.padding()
            }.navigationTitle("Map area").toolbar{ToolbarItem(placement:.cancellationAction){Button("Cancel"){dismiss()}}}
        }.onAppear{
            center=receiver
            if let r=try? JSONDecoder().decode(RuleRegion.self,from:Data(json.utf8)),(try? r.check()) != nil {
                mode=r.type;radius=r.radius_km ?? 25
                if let c=r.center,c.count==2{center = .init(latitude:c[0],longitude:c[1])}
                points=(r.points ?? []).filter{$0.count==2}.map{.init(latitude:$0[0],longitude:$0[1])}
            }
            if let c=center ?? points.first{position = .region(MKCoordinateRegion(center:c,latitudinalMeters:150000,longitudinalMeters:150000))}
        }
    }
}
