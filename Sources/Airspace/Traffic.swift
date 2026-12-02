import SwiftUI
import Charts

struct TrafficView: View {
    let base:String
    @State private var metric="aircraft"
    @State private var period="today"
    @State private var bucket="auto"
    @State private var line=false
    @State private var result:Analytics?
    @State private var error:String?
    @State private var busy=false
    @State private var filters=false
    @State private var category="all"
    @State private var type="all"
    @State private var airline="all"
    @State private var icao="all"
    @State private var start=Date().addingTimeInterval(-86400)
    @State private var end=Date()
    private var key:String {[base,metric,period,bucket,filters ? category : "",filters ? type : "",filters ? airline : "",filters ? icao : "",String(start.timeIntervalSince1970),String(end.timeIntervalSince1970)].joined(separator:"|")}
    var body:some View {
        VStack(spacing:0) {
            ScreenHeader(title:"Traffic")
            ScrollView {
                VStack(alignment:.leading,spacing:12) {
                    Picker("Measurement",selection:$metric){Text("Aircraft").tag("aircraft");Text("Visits").tag("flights");Text("Samples").tag("observations")}.pickerStyle(.segmented)
                    HStack {
                        Picker("Period",selection:$period){ForEach(["today","yesterday","this_week","this_month","this_year","all","custom"],id:\.self){Text($0.replacingOccurrences(of:"_",with:" ").capitalized).tag($0)}}
                        Spacer()
                        Picker("Group",selection:$bucket){ForEach(["auto","hour","day","week","month","year","weekday","hour_of_day","month_of_year"],id:\.self){Text($0.replacingOccurrences(of:"_",with:" ").capitalized).tag($0)}}
                    }.skyCard()
                    if period=="custom" {VStack {DatePicker("Start",selection:$start);DatePicker("End",selection:$end)}.skyCard()}
                    DisclosureGroup("Traffic filters",isExpanded:$filters) {VStack {
                        TextField("Category (or all)",text:$category)
                        TextField("Type (or all)",text:$type)
                        TextField("Airline (or all)",text:$airline)
                        TextField("ICAO (or all)",text:$icao)
                        Button("Reset"){category="all";type="all";airline="all";icao="all"}
                    }.textInputAutocapitalization(.never).autocorrectionDisabled()}.skyCard()
                    if busy {ProgressView()}
                    if let error {ErrorCard(message:error)}
                    if let result {
                        HStack {stat("Aircraft",result.unique_aircraft);stat("Visits",result.estimated_flights);stat("Samples",result.observations)}
                        VStack(alignment:.leading,spacing:12) {
                            HStack {Text("Traffic").font(.headline);Spacer();Button {line.toggle()} label:{Image(systemName:line ? "chart.bar":"chart.xyaxis.line")}}
                            Chart(result.series) {p in
                                if let v=p.value, p.has_data != false {
                                    if line {LineMark(x:.value("Period",p.label),y:.value("Count",v)).foregroundStyle(SkyColors.accent)}
                                    else {BarMark(x:.value("Period",p.label),y:.value("Count",v)).foregroundStyle(SkyColors.accent)}
                                }
                            }.frame(height:220).chartXAxis{AxisMarks(values:.automatic(desiredCount:6))}
                            Text("Recorded-minute coverage: \(result.coverage.sample_ratio.formatted())%").foregroundStyle(SkyColors.dim).font(.caption)
                        }.skyCard()
                        ForEach(["category","type","airline","operator"],id:\.self){key in
                            if let rows=result.breakdowns[key],!rows.isEmpty {
                                DisclosureGroup(key.capitalized){ForEach(rows){row in HStack{Text(row.name);Spacer();Text(row.value.formatted())}.font(.subheadline).padding(.vertical,3)}}.skyCard()
                            }
                        }
                    }
                }.padding(16)
            }.refreshable {await load()}
        }.task(id:key){do {try await Task.sleep(for:.milliseconds(400));await load()}catch{}}
    }
    func stat(_ label:String,_ value:Int)->some View {VStack(alignment:.leading){Text(label).font(.caption).foregroundStyle(SkyColors.dim);Text(value.formatted()).font(.headline.monospacedDigit())}.skyCard()}
    func load() async {
        guard !base.isEmpty else {error="Configure Airspace Analytics in More.";return}
        busy=true;defer{busy=false}
        var q=["metric":metric,"period":period,"bucket":bucket]
        if filters {q.merge(["category":category,"type":type,"airline":airline,"icao":icao]){_,new in new}}
        if period=="custom" {q["start"]=String(Int(start.timeIntervalSince1970));q["end"]=String(Int(end.timeIntervalSince1970))}
        do {let data:Analytics=try await LocalAPI.shared.decoded(base,"/api/analytics",q);if !Task.isCancelled {result=data;error=nil}}
        catch {if !Task.isCancelled {result=nil;self.error=error.localizedDescription}}
    }
}
