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
    case map="Map", traffic="Traffic", history="History", alerts="Alerts", more="More"
    var icon:String {switch self {case .map:return "map";case .traffic:return "chart.bar.xaxis";case .history:return "clock.arrow.circlepath";case .alerts:return "bell";case .more:return "ellipsis"}}
}
@main struct AirspaceApp: App {
    var body:some Scene {WindowGroup {RootView().preferredColorScheme(.dark).tint(SkyColors.accent)}}
}
struct RootView: View {
    @AppStorage("analyticsURL") private var analytics=""
    @AppStorage("receiverURL") private var receiver=""
    @State private var tab:Tab = .map
    var body:some View {
        VStack(spacing:0) {
            Group {
                switch tab {
                case .map: RadarView(base:receiver)
                case .traffic: TrafficView(base:analytics)
                case .history: HistoryView(base:analytics)
                case .alerts: AlertsOverview(base:analytics)
                case .more: SettingsView(analytics:$analytics,receiver:$receiver)
                }
            }.frame(maxWidth:.infinity,maxHeight:.infinity)
            HStack(spacing:4) {
                ForEach(Tab.allCases,id:\.self) {t in
                    Button {tab=t} label:{
                        VStack(spacing:4) {
                            Image(systemName:t.icon).font(.system(size:21))
                            Text(t.rawValue).font(.caption2)
                        }.frame(maxWidth:.infinity).frame(height:52)
                         .foregroundStyle(tab==t ? SkyColors.text : SkyColors.dim)
                         .background(tab==t ? SkyColors.selected : .clear,in:Capsule())
                    }.buttonStyle(.plain).accessibilityAddTraits(tab==t ? .isSelected : [])
                }
            }.padding(6).background(SkyColors.card.opacity(0.92),in:Capsule()).overlay(Capsule().stroke(SkyColors.border,lineWidth:1))
             .padding(.horizontal,12).padding(.vertical,8)
        }.background(SkyColors.bg.ignoresSafeArea())
    }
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
    @Binding var analytics:String
    @Binding var receiver:String
    @State private var a=""
    @State private var r=""
    @State private var status=""
    @State private var checking=false
    var body:some View {
        VStack(spacing:0) {
            ScreenHeader(title:"More")
            ScrollView {
                VStack(alignment:.leading,spacing:12) {
                    VStack(alignment:.leading,spacing:12) {
                        Text("Local servers").font(.headline)
                        Text("Airspace Analytics").foregroundStyle(SkyColors.dim).font(.caption)
                        TextField("http://192.168.x.x:8088",text:$a).textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                        Divider()
                        Text("tar1090").foregroundStyle(SkyColors.dim).font(.caption)
                        TextField("http://192.168.x.x:1099/map",text:$r).textInputAutocapitalization(.never).autocorrectionDisabled().keyboardType(.URL)
                        Button("Save and test") {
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
                    if let url=try? LANAddress.url(analytics,path:"/") {
                        Link(destination:url) {Label("Existing website (all controls)",systemImage:"safari").frame(maxWidth:.infinity,alignment:.leading)}.skyCard()
                    }
                    Text("Development build · local connection only. Full feature parity is not yet implemented.").font(.caption).foregroundStyle(SkyColors.dim)
                }.padding(16)
            }
        }.onAppear {a=analytics;r=receiver}
    }
}
