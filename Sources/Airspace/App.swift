import SwiftUI
import UIKit

extension Color {
    init(hex:UInt32) {self.init(red:Double((hex >> 16)&255)/255,green:Double((hex >> 8)&255)/255,blue:Double(hex&255)/255)}
}
enum SkyColors {
    static let bg=Color(hex:0x0F1117), card=Color(hex:0x1A1D27), accent=Color(hex:0x4F8FF7), selected=Color(hex:0x233456), dim=Color(hex:0x8B8FA3), text=Color(hex:0xE4E6EB), border=Color(hex:0x2A2D3A)
    static func altitude(_ a:Double?,_ ground:Bool)->Color {let (r,g,b)=AltitudePalette.rgb(a,ground:ground);return Color(red:r,green:g,blue:b)}
}
extension View {
    func skyCard()->some View {padding(14).frame(maxWidth:.infinity,alignment:.leading).background(SkyColors.card,in:RoundedRectangle(cornerRadius:16))}
}
enum Tab: String, CaseIterable {
    case map="Map", filters="Filters", traffic="Traffic", live="Live", history="History", alerts="Alerts", more="Settings"
    var icon:String {switch self {case .map:return "tower-control";case .filters:return "funnel";case .traffic:return "chart-no-axes-combined";case .live:return "tower-control";case .history:return "history";case .alerts:return "bell";case .more:return "settings"}}
}
@main struct AirspaceApp: App {
    var body:some Scene {WindowGroup {RootView().preferredColorScheme(.dark).tint(SkyColors.accent)}}
}
struct RootView: View {
    @AppStorage("analyticsURL") private var analytics=""
    @AppStorage("receiverURL") private var receiver=""
    @State private var tab:Tab = .map
    @State private var morePage:DashboardPage?
    @State private var filterRequest=0
    @State private var filterIndicator=false
    @State private var filterOpen=false
    @State private var historyQuery=""
    @AppStorage("keepScreenOn") private var keepScreenOn=false
    private var navBar:some View {
        HStack(spacing:4) {
            ForEach([Tab.map,.filters,.traffic,.history,.alerts,.more],id:\.self) {t in
                Button {
                    if t == .filters {tab = .map;filterRequest+=1;filterOpen=true;return}
                    filterOpen=false
                    if tab==t && t == .more {morePage=nil};tab=t
                } label:{
                    VStack(spacing:2) {
                        ZStack(alignment:.topTrailing) {
                            SkyUIIcon(name:t.icon,size:22)
                            if t == .filters && filterIndicator{Circle().fill(SkyColors.accent).frame(width:8,height:8).offset(x:3,y:-1)}
                        }
                        Text(t.rawValue).font(.system(size:11,weight:.medium)).tracking(0.35).lineLimit(1).minimumScaleFactor(0.85)
                    }.frame(maxWidth:.infinity).frame(height:52)
                     .foregroundStyle((tab==t && !filterOpen || t == .filters && filterOpen) ? SkyColors.text : SkyColors.dim)
                     .background((tab==t && !filterOpen || t == .filters && filterOpen) ? SkyColors.selected : .clear,in:Capsule())
                }.buttonStyle(.plain).accessibilityIdentifier("tab-"+t.rawValue.lowercased()).accessibilityAddTraits((tab==t && !filterOpen || t == .filters && filterOpen) ? .isSelected : [])
            }
        }.padding(6).frame(maxWidth:528).background(SkyColors.card.opacity(0.92),in:Capsule()).overlay(Capsule().stroke(SkyColors.border.opacity(0.5),lineWidth:1))
         .padding(.horizontal,12).padding(.bottom,2)
    }
    var body:some View {
        ZStack(alignment:.bottom){
            RadarView(base:receiver,analytics:analytics,navigationBar:AnyView(navBar),filterRequest:$filterRequest,filterIndicator:$filterIndicator,isActive:tab == .map,onHistory:{hex in historyQuery=hex;tab = .history},showFilters:$filterOpen)
                .opacity(tab == .map ? 1:0).allowsHitTesting(tab == .map).accessibilityHidden(tab != .map)
            if tab != .map {
                ZStack(alignment:.bottom){
                    SkyColors.bg.ignoresSafeArea()
                    Group{
                        switch tab {
                        case .map,.filters:EmptyView()
                        case .traffic:DashboardScreen(base:analytics,page:.traffic)
                        case .live:DashboardScreen(base:analytics,page:.live)
                        case .history:HistoryView(base:analytics,receiver:receiver,initialQuery:historyQuery).id(historyQuery)
                        case .alerts:DashboardScreen(base:analytics,page:.alerts)
                        case .more:
                            if let page=morePage{DashboardScreen(base:analytics,page:page,onBack:{morePage=nil})}
                            else{SettingsView(analytics:$analytics,receiver:$receiver,openPage:{morePage=$0})}
                        }
                    }.frame(maxWidth:.infinity,maxHeight:.infinity)
                     .environment(\.skyFloatingBottomPadding,84)
                    navBar
                }
            }
        }.background(SkyColors.bg.ignoresSafeArea())
         .onAppear {UIApplication.shared.isIdleTimerDisabled=keepScreenOn}
         .onChange(of:keepScreenOn){_,value in UIApplication.shared.isIdleTimerDisabled=value}
    }
}
private struct SkyFloatingBottomKey:EnvironmentKey {static let defaultValue:CGFloat=0}
extension EnvironmentValues {var skyFloatingBottomPadding:CGFloat{get{self[SkyFloatingBottomKey.self]}set{self[SkyFloatingBottomKey.self]=newValue}}}
struct SkyUIIcon:View {
    let name:String
    let size:CGFloat
    var body:some View{Image("ui_"+name).renderingMode(.template).resizable().scaledToFit().frame(width:size,height:size)}
}

struct ScreenHeader: View {
    let title:String
    var body:some View {Text(title).font(.title2.bold()).frame(maxWidth:.infinity,alignment:.leading).padding(.horizontal,16).padding(.vertical,10)}
}
struct ErrorCard: View {
    let message:String
    var body:some View {Label(message,systemImage:"exclamationmark.circle").font(.subheadline).foregroundStyle(SkyColors.dim).skyCard()}
}
struct SettingsView: View {
    @Environment(\.skyFloatingBottomPadding) private var floatingBottom
    @Binding var analytics:String
    @Binding var receiver:String
    var openPage:(DashboardPage)->Void
    @AppStorage("keepScreenOn") private var keepScreenOn=false
    @AppStorage("trailFullContact") private var trailFullContact=true
    @AppStorage("trailSeconds") private var trailSeconds=90.0
    @State private var a=""
    @State private var r=""
    @State private var status=""
    @State private var checking=false
    @FocusState private var editingServer:Bool
    var body:some View {
        VStack(spacing:0) {
            ScreenHeader(title:"Settings")
            ScrollView {
                VStack(alignment:.leading,spacing:12) {
                    VStack(alignment:.leading,spacing:12) {
                        Text("Local servers").font(.headline)
                        Text("Airspace Analytics").foregroundStyle(SkyColors.dim).font(.caption)
                        TextField("http://192.168.x.x:8088",text:$a).textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL).focused($editingServer)
                        Divider()
                        Text("tar1090").foregroundStyle(SkyColors.dim).font(.caption)
                        TextField("http://192.168.x.x:1090",text:$r).textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                        Button("Save and test") {
                            editingServer=false
                            do {
                                _=try LANAddress.url(a,path:"/api/health");_=try LANAddress.url(r,path:"/data/receiver.json")
                                analytics=a.trimmingCharacters(in:.whitespacesAndNewlines);receiver=r.trimmingCharacters(in:.whitespacesAndNewlines)
                                checking=true;status=""
                                Task {
                                    defer {checking=false}
                                    do {
                                        _=try await LocalAPI.shared.json(analytics,"/api/health")
                                        _=try await LocalAPI.shared.json(receiver,"/data/receiver.json")
                                        status="Both local servers responded."
                                    } catch {status=error.localizedDescription}
                                }
                            } catch {status=error.localizedDescription}
                        }.buttonStyle(.borderedProminent).disabled(checking)
                        if checking {ProgressView()}
                        if !status.isEmpty {Text(status).font(.caption)}
                    }.skyCard()
                    ForEach([DashboardPage.home,.live,.flights,.settings,.database],id:\.self){page in
                        Button {openPage(page)} label:{HStack{Label(page.title,systemImage:page.icon);Spacer();Image(systemName:"chevron.right").foregroundStyle(SkyColors.dim)}.skyCard()}.buttonStyle(.plain)
                    }
                    VStack(alignment:.leading,spacing:10){Text("Aircraft trails").font(.headline);Toggle("Full radar contact",isOn:$trailFullContact);if !trailFullContact{Text(trailSeconds==0 ? "Off":"\(Int(trailSeconds)) seconds");Slider(value:$trailSeconds,in:0...3600,step:30)}}.skyCard()
                    Toggle("Keep screen on",isOn:$keepScreenOn).skyCard()
                    Text("Local connection · v0.2 integration preview").font(.caption).foregroundStyle(SkyColors.dim)
                }.padding(16).padding(.bottom,floatingBottom)
            }
        }.onAppear {a=analytics;r=receiver}
    }
}
