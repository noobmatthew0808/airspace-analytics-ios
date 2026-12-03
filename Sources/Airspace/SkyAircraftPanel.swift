import SwiftUI
import MapKit
import UIKit

// Layout port of upstream AircraftSheet.kt (GPL-3.0-or-later).
enum SkyFormat {
    static func integer(_ n:Double)->String {String(String(format:"%.0f",n).reversed().enumerated().map{($0.offset>0 && $0.offset%3==0 ? " ":"")+String($0.element)}.joined().reversed()).replacingOccurrences(of:"- ",with:"-")}
    static func feet(_ n:Double?)->String? {n.map{integer($0)+" ft"}}
    static func knots(_ n:Double?)->String? {n.map{String(format:"%.0f kt",$0)}}
    static func rate(_ n:Double?)->String? {n.map{($0>0 ? "+":$0<0 ? "−":"")+integer(abs($0))+" ft/min"}}
    static func deg(_ n:Double?)->String? {n.map{String(format:"%.0f°",$0)}}
    static func decimal(_ n:Double?,_ unit:String)->String? {n.map{String(format:"%.1f",$0)+unit}}
    static func altitude(_ a:Aircraft)->String? {a.ground ? "Ground":feet(a.altitude)}
    static func labelAltitude(_ a:Aircraft)->String? {if a.ground{return "GND"};return a.altitude.map{ $0>=5000 ? String(format:"FL%03d",Int($0)/100):String(format:"%.0fft",$0)}}
    static func vertical(_ a:Aircraft)->Double? {number(a.raw["baro_rate"]) ?? number(a.raw["geom_rate"])}
    static func category(_ s:String?)->String? {
        let names=["A1":"Light","A2":"Small","A3":"Large","A4":"High vortex large","A5":"Heavy","A6":"High performance","A7":"Rotorcraft","B1":"Glider","B2":"Lighter than air","B3":"Parachutist","B4":"Ultralight","B6":"UAV","B7":"Space vehicle","C1":"Emergency vehicle","C2":"Service vehicle","C3":"Obstacle"]
        return s.map{code in names[code].map{code+" · "+$0} ?? code}
    }
    static func flags(_ flags:Int)->String? {let v=[(1,"Military"),(2,"Interesting"),(4,"PIA"),(8,"LADD")].filter{flags & $0.0 != 0}.map{$0.1};return v.isEmpty ? nil:v.joined(separator:", ")}
    static func messageAge(_ seconds:Double?)->String {
        guard let s=seconds,s.isFinite,s>=0 else{return "Last msg —"}
        if s<60{return String(format:"Last msg %.1f s ago",s)}
        if s<3600{return "Last msg "+String(Int(s)/60)+"m "+String(Int(s)%60)+"s ago"}
        return "Last msg "+String(Int(s)/3600)+"h ago"
    }
    static func source(_ s:String?)->String? {guard let s else{return nil};return ["adsb_icao":"ADS-B","adsb_icao_nt":"ADS-B","adsr_icao":"ADS-R","tisb_icao":"TIS-B","tisb_trackfile":"TIS-B","tisb_other":"TIS-B","mlat":"MLAT","mode_s":"Mode S","adsc":"ADS-C"][s] ?? s}
}
struct SkyTile:View,Equatable {
    let label:String
    let value:String?
    var marker:String?=nil
    var markerColor:Color=SkyColors.dim
    var body:some View {
        VStack(alignment:.leading,spacing:3) {
            Text(label.uppercased()).font(.system(size:11,weight:.medium)).tracking(0.4).foregroundStyle(SkyColors.dim).lineLimit(1)
            HStack(spacing:4){
                if let marker{Text(marker).foregroundStyle(markerColor).font(.system(size:16))}
                Text(value ?? "–").font(.system(size:16,weight:.medium)).lineLimit(2).minimumScaleFactor(0.75)
            }
        }.padding(.horizontal,12).padding(.vertical,10).frame(maxWidth:.infinity,minHeight:60,alignment:.leading).background(SkyColors.card,in:RoundedRectangle(cornerRadius:12))
    }
}
struct SkyTileGrid:View {
    let values:[(String,String?)]
    var body:some View {SkyTileGridContent(values:values).equatable()}
}
private struct SkyTileGridContent:View,Equatable {
    let values:[(String,String?)]
    static func ==(lhs:Self,rhs:Self)->Bool {lhs.values.elementsEqual(rhs.values,by:{a,b in a.0==b.0 && a.1==b.1})}
    var body:some View {
        let present=values.compactMap{pair in pair.1.map{(pair.0,$0)}}
        LazyVGrid(columns:[GridItem(.flexible(),spacing:8),GridItem(.flexible(),spacing:8)],spacing:8){
            ForEach(present.indices,id:\.self){i in SkyTile(label:present[i].0,value:present[i].1).equatable()}
        }
    }
}
struct SkyDetailSection<Content:View>:View {
    let title:String
    @State var open:Bool
    @ViewBuilder var content:()->Content
    var body:some View {
        VStack(spacing:0){
            Button{open.toggle()}label:{
                HStack{Text(title.uppercased()).font(.system(size:14,weight:.medium));Spacer();Image(systemName:open ? "chevron.up":"chevron.down").font(.system(size:14))}
                    .foregroundStyle(SkyColors.dim).padding(.horizontal,4).frame(maxWidth:.infinity,minHeight:44).contentShape(Rectangle())
            }.buttonStyle(.plain)
            if open{content().transition(.opacity)}
        }.animation(.easeOut(duration:0.18),value:open)
    }
}
private struct SkyPanelSnapshot {
    let aircraft:Aircraft
    let metadata:[String:Any]
    let photo:[String:Any]?
}
struct SkyAircraftPanel:View {
    let a:Aircraft
    let metadata:[String:Any]
    let photo:[String:Any]?
    let receiver:CLLocationCoordinate2D?
    @Binding var expanded:Bool
    @Binding var requested:Bool
    let following:Bool
    let onFollow:()->Void
    let onDismiss:()->Void
    let onHistory:()->Void
    let onAlert:()->Void
    @State private var dragY:CGFloat=0
    @State private var presented=false
    @State private var scrollSnapshot:SkyPanelSnapshot?
    private let headerHeight:CGFloat=116
    private let peekHeight:CGFloat=226
    private var panelAnimation:Animation {.spring(response:0.30,dampingFraction:0.93)}
    private var bottomInset:CGFloat {
        UIApplication.shared.connectedScenes.compactMap{$0 as? UIWindowScene}.flatMap{$0.windows}.first(where:{$0.isKeyWindow})?.safeAreaInsets.bottom ?? 0
    }
    private var displayed:Aircraft{scrollSnapshot?.aircraft ?? a}
    private var displayedMetadata:[String:Any]{scrollSnapshot?.metadata ?? metadata}
    private var displayedPhoto:[String:Any]?{if let snapshot=scrollSnapshot{return snapshot.photo};return photo}
    private func n(_ key:String)->Double?{number(displayed.raw[key])}
    private func s(_ key:String)->String?{string(displayed.raw[key])}
    private var route:String?{string(displayedMetadata["route"])}
    private var registration:String{displayed.registration ?? string(displayedMetadata["registration"]) ?? "—"}
    private var messageAge:String{SkyFormat.messageAge(n("seen"))}
    private var model:String?{s("desc") ?? string(displayedMetadata["aircraft_type_desc"]) ?? string(displayedMetadata["description"]) ?? displayed.type}
    private var distance:Double? {
        if let nm=n("r_dst"){return nm}
        if let receiver,let lat=displayed.lat,let lon=displayed.lon{return CLLocation(latitude:lat,longitude:lon).distance(from:CLLocation(latitude:receiver.latitude,longitude:receiver.longitude))/1852}
        return nil
    }
    private func photoURL(_ keys:[String])->URL? {
        for key in keys{if let str=string(displayedPhoto?[key]),let u=URL(string:str),u.scheme=="https",u.user==nil,u.password==nil{return u}}
        return nil
    }
    var body:some View {
        GeometryReader{g in
        let peek=peekHeight+bottomInset
        let y=presented ? SkyPanelMotion.offset(full:g.size.height,peek:peek,expanded:expanded,drag:dragY):g.size.height
        VStack(spacing:0){
            VStack(spacing:0){
                ZStack {
                    Capsule().fill(SkyColors.dim.opacity(0.55)).frame(width:36,height:4)
                    if expanded {
                        HStack{Spacer();Button{settle(.collapsed)}label:{Image(systemName:"chevron.down").font(.system(size:14,weight:.semibold)).frame(width:44,height:30).contentShape(Rectangle())}.buttonStyle(.plain).accessibilityLabel("Collapse to map")}
                    }
                }.frame(height:28)
                HStack(spacing:10){
                    VStack(alignment:.leading,spacing:4){
                        Text("HEX  "+displayed.id.uppercased()).font(.system(size:11,weight:.medium)).tracking(0.8).foregroundStyle(SkyColors.dim)
                        HStack(spacing:6){
                            Text(displayed.title).font(.system(size:28,weight:.bold)).lineLimit(1).minimumScaleFactor(0.65).onLongPressGesture(perform:onFollow)
                            if following{Button(action:onFollow){Image(systemName:"mappin").font(.system(size:22)).foregroundStyle(SkyColors.accent)}.buttonStyle(.plain).accessibilityLabel("Stop following")}
                        }
                        if let model{Text(model).font(.system(size:14)).foregroundStyle(SkyColors.dim).lineLimit(1)}
                        HStack(spacing:5){Text(registration).font(.system(size:12,weight:.semibold));Text("·");Text(messageAge).font(.system(size:11)).monospacedDigit()}.foregroundStyle(SkyColors.dim).lineLimit(1).minimumScaleFactor(0.75)
                        Text(route ?? "Route unavailable").font(.system(size:16,weight:.semibold)).foregroundStyle(route == nil ? SkyColors.dim:SkyColors.accent).lineLimit(1).accessibilityIdentifier("compact-aircraft-route").transaction{$0.animation=nil}
                    }
                    Spacer(minLength:0)
                    if !expanded {
                        ZStack {
                            RoundedRectangle(cornerRadius:10).fill(SkyColors.card)
                            if let u=photoURL(["thumbnail_url"]),let link=photoURL(["photo_link"]),let credit=string(displayedPhoto?["photographer"]){
                                Link(destination:link){
                                    SkyPhotoView(url:u).id(u)
                                        .overlay(alignment:.bottomTrailing){Text("© "+credit).font(.system(size:8)).lineLimit(1).padding(3).frame(maxWidth:.infinity,alignment:.trailing).background(.black.opacity(0.65)).foregroundStyle(.white)}
                                }.buttonStyle(.plain).accessibilityLabel("Aircraft photograph by "+credit)
                            }else{Image(systemName:"photo").foregroundStyle(SkyColors.dim).accessibilityHidden(true)}
                        }.frame(width:120,height:80).clipped()
                         .clipShape(RoundedRectangle(cornerRadius:10))
                         .accessibilityIdentifier("compact-aircraft-photo")
                         .transaction{$0.animation=nil}
                    }
                }.frame(height:headerHeight,alignment:.center).padding(.horizontal,16)
                GeometryReader{g in
                    let unit=(g.size.width-16)/3.2
                    HStack(spacing:8){
                    SkyTile(label:"Baro alt",value:SkyFormat.altitude(displayed),marker:displayed.ground ? "●":(SkyFormat.vertical(displayed) ?? 0)>=200 ? "▲":(SkyFormat.vertical(displayed) ?? 0)<=(-200) ? "▼":"●",markerColor:SkyColors.altitude(displayed.altitude,displayed.ground)).frame(width:unit*1.2)
                    SkyTile(label:"V/S",value:SkyFormat.rate(SkyFormat.vertical(displayed))).frame(width:unit*1.1)
                    SkyTile(label:"Speed",value:SkyFormat.knots(displayed.speed)).frame(width:unit*0.9)
                    }
                }.frame(height:60).padding(.horizontal,12).padding(.top,10).padding(.bottom,12)
            }
                .contentShape(Rectangle())
                .accessibilityElement(children:.contain).accessibilityIdentifier("aircraft-header").accessibilityValue(expanded ? "Expanded":"Collapsed")
                .onTapGesture{settle(expanded ? .collapsed:.expanded)}
                .accessibilityAction(named:Text(expanded ? "Collapse aircraft details":"Expand aircraft details")){settle(expanded ? .collapsed:.expanded)}
                .highPriorityGesture(headerDrag)
            Group {
                ScrollView {
                    LazyVStack(alignment:.leading,spacing:8){
                        if displayedPhoto != nil,let url=photoURL(["large_url","thumbnail_url"]){
                            if requested && expanded{
                                SkyPhotoView(url:url,fallback:photoURL(["thumbnail_url"]),active:expanded).id(url)
                                    .frame(maxWidth:.infinity).aspectRatio(1.5,contentMode:.fit).clipped().overlay(alignment:.bottomTrailing){
                                        Text("© "+(string(displayedPhoto?["photographer"]) ?? "Unknown")+" · planespotters.net").font(.system(size:11)).foregroundStyle(.white).padding(8).frame(maxWidth:.infinity,alignment:.trailing).background(.black.opacity(0.55))
                                    }.clipShape(RoundedRectangle(cornerRadius:12))
                                     .accessibilityIdentifier("expanded-aircraft-photo").transaction{$0.animation=nil}
                                if let link=photoURL(["photo_link"]){Link("View original photograph",destination:link).font(.caption)}
                            }else if expanded{Button("Load aircraft photograph"){requested=true}.font(.subheadline).foregroundStyle(SkyColors.accent)}
                        }
                        SkyTileGrid(values:[
                            ("Model",model),("Country",SkyCountry.of(displayed.id)),("Registration",displayed.registration ?? string(displayedMetadata["registration"])),("Type",displayed.type ?? string(displayedMetadata["aircraft_type"])),("Squawk",s("squawk")),("Category",SkyFormat.category(s("category"))),("Flags",SkyFormat.flags(displayed.flags)),("Emergency",s("emergency").flatMap{$0=="none" ? nil:$0})
                        ])
                        if let route{
                            VStack(alignment:.leading,spacing:4){
                                Text("ROUTE").font(.system(size:11,weight:.medium)).foregroundStyle(SkyColors.dim)
                                Text(route).font(.system(size:16,weight:.semibold)).foregroundStyle(SkyColors.accent)
                            }.padding(12).frame(maxWidth:.infinity,alignment:.leading).background(SkyColors.card,in:RoundedRectangle(cornerRadius:12))
                        }
                        if displayed.validHex{
                            HStack(spacing:8){
                                action("Past flights","clock.arrow.circlepath",onHistory)
                                action("Alert me","bell",onAlert)
                            }
                        }
                        SkyDetailSection(title:"Position",open:true){
                            SkyTileGrid(values:[
                                ("Geometric alt.",SkyFormat.feet(n("alt_geom"))),("Track",SkyFormat.deg(n("track"))),("Position",displayed.lat.flatMap{lat in displayed.lon.map{String(format:"%.3f°, %.3f°",lat,$0)}}),("Distance",SkyFormat.decimal(distance," nm")),("Bearing",SkyFormat.deg(n("r_dir"))),("Position age",SkyFormat.decimal(n("seen_pos")," s"))
                            ])
                        }
                        SkyDetailSection(title:"Speed",open:false){
                            SkyTileGrid(values:[("Ground speed",SkyFormat.knots(displayed.speed)),("IAS",SkyFormat.knots(n("ias"))),("TAS",SkyFormat.knots(n("tas"))),("Mach",n("mach").map{String(format:"%.3f",$0)}),("Baro rate",SkyFormat.rate(n("baro_rate"))),("Geom. rate",SkyFormat.rate(n("geom_rate")))])
                        }
                        SkyDetailSection(title:"Autopilot / FMS",open:false){
                            SkyTileGrid(values:[("Selected alt. (MCP)",SkyFormat.feet(n("nav_altitude_mcp"))),("Selected alt. (FMS)",SkyFormat.feet(n("nav_altitude_fms"))),("Selected heading",SkyFormat.deg(n("nav_heading"))),("QNH",SkyFormat.decimal(n("nav_qnh")," hPa")),("Modes",(displayed.raw["nav_modes"] as? [String]).flatMap{$0.isEmpty ? nil:$0.joined(separator:", ")}),("True heading",SkyFormat.deg(n("true_heading"))),("Mag. heading",SkyFormat.deg(n("mag_heading"))),("Track rate",SkyFormat.decimal(n("track_rate"),"°/s")),("Roll",SkyFormat.decimal(n("roll"),"°"))])
                        }
                        SkyDetailSection(title:"Wind & air",open:false){
                            SkyTileGrid(values:[("Wind",n("wd").flatMap{wd in n("ws").map{String(format:"%.0f° / %.0f kt",wd,$0)}}),("Outside air temp.",n("oat").map{String(format:"%.0f °C",$0)}),("Total air temp.",n("tat").map{String(format:"%.0f °C",$0)})])
                        }
                        SkyDetailSection(title:"Signal",open:false){
                            SkyTileGrid(values:[("Source",SkyFormat.source(s("type"))),("RSSI",SkyFormat.decimal(n("rssi")," dBFS")),("Messages",n("messages").map{String(format:"%.0f",$0)}),("Last seen",SkyFormat.decimal(n("seen")," s ago")),("ADS-B version",n("version").map{String(format:"%.0f",$0)}),("NACp / NIC / SIL",["nac_p","nic","sil"].compactMap{k in n(k).map{String(format:"%.0f",$0)}}.isEmpty ? nil:["nac_p","nic","sil"].map{k in n(k).map{String(format:"%.0f",$0)} ?? "–"}.joined(separator:" / "))])
                        }
                        SkyDetailSection(title:"All ADS-B fields",open:false){
                            SkyTileGrid(values:displayed.raw.keys.sorted().map{($0,String(describing:displayed.raw[$0] ?? "–"))})
                        }
                    }.padding(.horizontal,12).padding(.bottom,16+bottomInset)
                     .background(SkyScrollPullBridge(enabled:expanded,onActivity:{busy in setScrolling(busy)},onPull:{distance in setDrag(distance)},onEnd:{distance,velocity in finishDrag(distance,velocity:velocity)},onCancel:{if expanded{settle(.expanded)}}).frame(width:0,height:0))
                }.scrollDisabled(!expanded)
                 .opacity(expanded || dragY < -bottomInset-4 ? 1:0)
                 .accessibilityIdentifier(expanded ? "aircraft-expanded-body":"aircraft-collapsed-body").accessibilityHidden(!expanded).allowsHitTesting(expanded)
            }
            Spacer(minLength:0)
        }.frame(width:g.size.width,height:g.size.height,alignment:.top)
            .foregroundStyle(SkyColors.text)
            .background(SkyColors.bg)
            .clipShape(UnevenRoundedRectangle(topLeadingRadius:30,topTrailingRadius:30,style:.continuous))
            .offset(y:y)
        }.clipped().ignoresSafeArea(.container,edges:.bottom)
         .onAppear{withAnimation(panelAnimation){presented=true}}
    }
    private func setScrolling(_ busy:Bool){
        if busy && scrollSnapshot==nil{scrollSnapshot=SkyPanelSnapshot(aircraft:a,metadata:metadata,photo:photo)}
        else if !busy && scrollSnapshot != nil{var t=Transaction();t.disablesAnimations=true;withTransaction(t){scrollSnapshot=nil}}
    }
    private var headerDrag:some Gesture {
        DragGesture(minimumDistance:6,coordinateSpace:.global).onChanged{value in setDrag(value.translation.height)}.onEnded{value in
            finishDrag(value.translation.height,predicted:value.predictedEndTranslation.height)
        }
    }
    private func setDrag(_ value:CGFloat){guard abs(dragY-value)>0.5 else{return};var t=Transaction();t.disablesAnimations=true;withTransaction(t){dragY=value}}
    private func finishDrag(_ value:CGFloat,velocity:CGFloat){finishDrag(value,predicted:value+velocity*0.12)}
    private func finishDrag(_ value:CGFloat,predicted:CGFloat){settle(SkyPanelMotion.destination(expanded:expanded,translation:value,predicted:predicted))}
    private func settle(_ destination:SkyPanelMotion.Destination){
        switch destination{
        case .expanded:withAnimation(panelAnimation){dragY=0;expanded=true}
        case .collapsed:setScrolling(false);withAnimation(panelAnimation){dragY=0;expanded=false}
        case .dismissed:setScrolling(false);withAnimation(panelAnimation){dragY=0;presented=false};onDismiss()
        }
    }
    private func action(_ title:String,_ icon:String,_ fn:@escaping()->Void)->some View {
        Button(action:fn){HStack(spacing:8){SkyUIIcon(name:icon=="bell" ? "bell":"history",size:18);Text(title)}.font(.system(size:14,weight:.medium)).frame(maxWidth:.infinity).padding(.vertical,12).background(SkyColors.selected,in:Capsule()).foregroundStyle(SkyColors.text)}.buttonStyle(.plain)
    }
}
struct SkyMapButton:View {
    let icon:String
    let label:String
    let action:()->Void
    var body:some View{Button(action:action){Image(systemName:icon).font(.system(size:22)).foregroundStyle(SkyColors.text).frame(width:44,height:44).background(SkyColors.card.opacity(0.92),in:Circle()).overlay(Circle().stroke(SkyColors.border.opacity(0.5),lineWidth:1))}.buttonStyle(.plain).accessibilityLabel(label)}
}
struct SkyAircraftMarker:View {
    let aircraft:Aircraft
    let scale:Double
    var mapHeading:Double=0
    let matched:Bool
    let selected:Bool
    let label:String
    let tap:()->Void
    let hold:()->Void
    private var color:Color{matched ? SkyColors.altitude(aircraft.altitude,aircraft.ground):Color(hex:0x8A909C)}
    var body:some View{
        let size=CGFloat(28*scale*(AircraftIcons.scales[aircraft.icon] ?? 1))
        Image("ac_"+aircraft.icon).renderingMode(.template).resizable().scaledToFit().frame(width:size,height:size)
            .foregroundStyle(color)
            .shadow(color:selected ? .white:.clear,radius:1.1,x:1,y:0)
            .shadow(color:selected ? .white:.clear,radius:1.1,x:-1,y:0)
            .shadow(color:selected ? .white:.clear,radius:1.1,x:0,y:1)
            .shadow(color:selected ? .white:.clear,radius:1.1,x:0,y:-1)
            .rotationEffect(.degrees(aircraft.heading-mapHeading))
            .opacity(matched ? 1:0.45)
            .overlay(alignment:.leading){
                if matched && !label.isEmpty{
                    Text(label).font(.system(size:10)).foregroundStyle(Color(hex:0xF0F0F0)).multilineTextAlignment(.leading).fixedSize()
                        .shadow(color:.black,radius:0.8,x:0,y:1)
                        .offset(x:size+6)
                        .allowsHitTesting(false)
                }
            }.contentShape(Rectangle()).onTapGesture(perform:tap).onLongPressGesture(perform:hold)
            .accessibilityElement(children:.ignore).accessibilityLabel(aircraft.title+" "+aircraft.altitudeText).accessibilityIdentifier("plane-"+aircraft.id).accessibilityAddTraits(.isButton)
    }
}

struct SkyFilterChip:View{
    let title:String
    let selected:Bool
    let action:()->Void
    var body:some View{
        Button(action:action){HStack(spacing:5){if selected{Image(systemName:"checkmark").font(.system(size:14))};Text(title).font(.system(size:14,weight:.medium)).lineLimit(1).minimumScaleFactor(0.7)}.padding(.horizontal,10).frame(height:32).foregroundStyle(SkyColors.text).background(selected ? SkyColors.selected:.clear,in:RoundedRectangle(cornerRadius:8)).overlay(RoundedRectangle(cornerRadius:8).stroke(selected ? Color.clear:SkyColors.dim.opacity(0.65),lineWidth:1))}.buttonStyle(.plain)
    }
}
struct SkyAltitudeBand:View{
    @Binding var low:Double
    @Binding var high:Double
    var body:some View{
        GeometryReader{g in
            let w=max(1,g.size.width-28)
            let l=w*CGFloat(low/45000)+14,h=w*CGFloat(high/45000)+14
            ZStack(alignment:.leading){
                Capsule().fill(SkyColors.selected).frame(height:4).padding(.horizontal,14)
                Capsule().fill(SkyColors.accent).frame(width:max(1,h-l),height:4).offset(x:l)
                Circle().fill(SkyColors.accent).frame(width:20,height:20).position(x:l,y:18)
                Circle().fill(SkyColors.accent).frame(width:20,height:20).position(x:h,y:18)
            }.frame(height:36).contentShape(Rectangle()).gesture(DragGesture(minimumDistance:0).onChanged{v in
                let value=Double((max(0,min(1,(v.location.x-14)/w))*45).rounded()*1000)
                let initial=Double((max(0,min(1,(v.startLocation.x-14)/w))*45).rounded()*1000)
                if abs(initial-low)<=abs(initial-high){low=min(high,value)}else{high=max(low,value)}
            })
        }.frame(height:36).accessibilityLabel("Altitude range")
        HStack{
            Button("Lower −"){low=max(0,low-1000)};Button("Lower +"){low=min(high,low+1000)};Spacer()
            Button("Upper −"){high=max(low,high-1000)};Button("Upper +"){high=min(45000,high+1000)}
        }.font(.caption2)
    }
}

enum SkyPanelMotion {
    enum Destination:Equatable{case expanded,collapsed,dismissed}
    static func offset(full:CGFloat,peek:CGFloat,expanded:Bool,drag:CGFloat)->CGFloat{
        max(0,min(full,(expanded ? 0:max(0,full-peek))+drag))
    }
    static func destination(expanded:Bool,translation:CGFloat,predicted:CGFloat)->Destination {
        if translation < -35 || predicted < -65{return .expanded}
        if translation > 35 || predicted > 65{return expanded ? .collapsed:.dismissed}
        return expanded ? .expanded:.collapsed
    }
}
