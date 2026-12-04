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
        guard let s=seconds,s.isFinite,s>=0 else{return "—"}
        return s<10 ? String(format:"%.1fs",s):String(format:"%.0fs",s)
    }
    static func source(_ s:String?)->String? {guard let s else{return nil};return ["adsb_icao":"ADS-B","adsb_icao_nt":"ADS-B","adsr_icao":"ADS-R","tisb_icao":"TIS-B","tisb_trackfile":"TIS-B","tisb_other":"TIS-B","mlat":"MLAT","mode_s":"Mode S","adsc":"ADS-C"][s] ?? s}
}
struct SkyTile:View,Equatable {
    let label:String
    let value:String?
    var marker:String?=nil
    var markerColor:Color=SkyColors.dim
    var secondary:String?=nil
    var flag:String?=nil
    var secondaryLines:Int=1
    var tileHeight:CGFloat?=nil
    var body:some View {
        VStack(alignment:.leading,spacing:3) {
            Text(label.uppercased()).font(.system(size:11,weight:.medium)).tracking(0.4).foregroundStyle(SkyColors.dim).lineLimit(1)
            HStack(spacing:4){
                if let marker{Text(marker).foregroundStyle(markerColor).font(.system(size:16))}
                Text(value ?? "–").font(.system(size:16,weight:.medium)).lineLimit(2).minimumScaleFactor(0.75)
                if let flag{Text(flag).font(.system(size:13)).accessibilityHidden(true)}
            }
            if let secondary{Text(secondary).font(.system(size:secondaryLines>1 ? 10:11,weight:.medium)).foregroundStyle(SkyColors.dim).lineLimit(secondaryLines).minimumScaleFactor(0.7)}
        }.padding(.horizontal,10).padding(.vertical,secondaryLines>1 ? 5:8).frame(maxWidth:.infinity,alignment:.leading).frame(height:tileHeight ?? (secondary==nil ? 64:72),alignment:.leading).background(SkyColors.card,in:RoundedRectangle(cornerRadius:12))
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
        VStack(spacing:8){
            ForEach(0..<((present.count+1)/2),id:\.self){row in
                HStack(spacing:8){
                    let i=row*2
                    SkyTile(label:present[i].0,value:present[i].1).equatable()
                    if i+1<present.count{SkyTile(label:present[i+1].0,value:present[i+1].1).equatable()}
                    else{Color.clear.frame(maxWidth:.infinity).frame(height:64)}
                }
            }
        }
    }
}
// The disclosure's measured height animates with its content clipped inside it.
// Closing never leaves a disappearing grid painted over the next section.
private struct SkyRevealLayout:Layout {
    var fraction:CGFloat
    var animatableData:CGFloat{get{fraction}set{fraction=newValue}}
    func sizeThatFits(proposal:ProposedViewSize,subviews:Subviews,cache:inout ())->CGSize{
        guard let child=subviews.first else{return .zero}
        let size=child.sizeThatFits(.init(width:proposal.width,height:nil))
        return CGSize(width:proposal.width ?? size.width,height:size.height*max(0,min(1,fraction)))
    }
    func placeSubviews(in bounds:CGRect,proposal:ProposedViewSize,subviews:Subviews,cache:inout ()){
        guard let child=subviews.first else{return}
        child.place(at:bounds.origin,anchor:.topLeading,proposal:.init(width:bounds.width,height:nil))
    }
}
struct SkyDetailSection<Content:View>:View {
    let title:String
    @State private var open:Bool
    @State private var mounted:Bool
    let content:()->Content
    init(title:String,open:Bool,@ViewBuilder content:@escaping()->Content){
        self.title=title;_open=State(initialValue:open);_mounted=State(initialValue:open);self.content=content
    }
    var body:some View {
        VStack(spacing:0){
            Button(action:toggle){
                HStack{Text(title.uppercased()).font(.system(size:14,weight:.medium));Spacer();Image(systemName:"chevron.down").font(.system(size:14)).rotationEffect(.degrees(open ? 180:0))}
                    .foregroundStyle(SkyColors.dim).padding(.horizontal,4).frame(maxWidth:.infinity,minHeight:44).contentShape(Rectangle())
            }.buttonStyle(.plain).accessibilityIdentifier("section-"+title)
            SkyRevealLayout(fraction:open ? 1:0){
                if mounted{content().transition(.identity)}
            }.clipped().accessibilityHidden(!open).allowsHitTesting(open)
        }
    }
    private func toggle(){
        let next = !open
        if next{mounted=true}
        withAnimation(.easeInOut(duration:0.20),completionCriteria:.logicallyComplete){open=next} completion:{
            if !open{mounted=false}
        }
    }
}
struct SkyAircraftPanel:View {
    let a:Aircraft
    let analytics:String
    let receiverURL:String
    let metadata:[String:Any]
    let photo:[String:Any]?
    let route:String?
    let receiver:CLLocationCoordinate2D?
    @Binding var expanded:Bool
    @Binding var requested:Bool
    let following:Bool
    let onFollow:()->Void
    let onDismiss:()->Void
    let onHistory:()->Void
    let onAlert:()->Void
    @State private var dragY:CGFloat=0
    @State private var scrollSnapshot:SkyPanelSnapshot?
    @State private var detailsMounted=false
    @State private var showRegistration=false
    @State private var settling=false
    @State private var nativeScrollBusy=false
    @State private var motionID=0
    @State private var frozenRoute:String?
    @State private var gallery:[SkyPhotoInfo]=[]
    @AppStorage("allowExternalAircraftPhotos") private var allowExternalPhotos=true
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    private var panelAnimation:Animation {reduceMotion ? .easeOut(duration:0.12):.spring(response:0.23,dampingFraction:0.88,blendDuration:0.04)}
    private var returnAnimation:Animation {reduceMotion ? .easeOut(duration:0.10):.spring(response:0.25,dampingFraction:0.80,blendDuration:0.04)}
    private var bottomInset:CGFloat {
        UIApplication.shared.connectedScenes.compactMap{$0 as? UIWindowScene}.flatMap{$0.windows}.first(where:{$0.isKeyWindow})?.safeAreaInsets.bottom ?? 0
    }
    private var displayed:Aircraft{scrollSnapshot?.aircraft ?? a}
    private var displayedMetadata:[String:Any]{scrollSnapshot?.metadata ?? metadata}
    private var displayedPhoto:[String:Any]?{if let snapshot=scrollSnapshot{return snapshot.photo};return photo}
    private func n(_ key:String)->Double?{number(displayed.raw[key])}
    private func s(_ key:String)->String?{string(displayed.raw[key])}
    private var registration:String{displayed.registration ?? string(displayedMetadata["registration"]) ?? "—"}
    private var messageAge:String{SkyFormat.messageAge(n("seen"))}
    private var age:String?{SkyAirframeAge.display(displayedMetadata.merging(displayed.raw){old,_ in old})}
    private var displayedRoute:String?{scrollSnapshot != nil ? frozenRoute:route}
    private var photos:[SkyPhotoInfo]{
        SkyPanelPhotoPaging.merge(displayedPhoto.flatMap(SkyPhotoInfo.local).map{[$0]} ?? [],gallery)
    }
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
    private var photoColumn:some View {
        VStack(spacing:5){
            ZStack{
                // Keep the original compact/single-photo subtree mounted, so
                // map selection and header accessibility are unchanged.
                RoundedRectangle(cornerRadius:12).fill(SkyColors.card)
                if expanded && !settling && !photos.isEmpty {
                    SkyPanelPhotoPager(items:photos,interactive:dragY==0)
                        .transition(.identity)
                }else if let thumb=photoURL(["thumbnail_url"]),let credit=string(displayedPhoto?["photographer"]){
                    SkyPhotoView(url:thumb,fallback:thumb)
                        .overlay(alignment:.bottomTrailing){
                            Text("© "+credit+" · planespotters.net").font(.system(size:8)).lineLimit(1)
                                .padding(3).frame(maxWidth:.infinity,alignment:.trailing).background(.black.opacity(0.65)).foregroundStyle(.white)
                        }.accessibilityLabel("Aircraft photograph by "+credit)
                }else{Image(systemName:"photo").foregroundStyle(SkyColors.dim).accessibilityHidden(true)}
            }.aspectRatio(1.5,contentMode:.fit).clipped().clipShape(RoundedRectangle(cornerRadius:12))
            HStack(spacing:2){
                Text("HEX "+displayed.id.uppercased()).font(.system(size:9,weight:.medium)).lineLimit(1)
                Spacer(minLength:1)
                Text(SkyFormat.decimal(n("rssi")," dBFS") ?? "—").font(.system(size:9)).monospacedDigit().accessibilityLabel("RSSI "+(SkyFormat.decimal(n("rssi")," dBFS") ?? "Unknown"))
                Spacer(minLength:1)
                Text(messageAge).font(.system(size:11,weight:.medium)).monospacedDigit().accessibilityLabel("Time since last message "+messageAge)
            }.foregroundStyle(SkyColors.dim).lineLimit(1).minimumScaleFactor(0.75)
        }.frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topTrailing).accessibilityIdentifier("aircraft-photo-column")
    }
    private func identityCard(_ label:String,_ value:String,progress:CGFloat,color:Color=SkyColors.text,large:CGFloat=20,identifier:String="")->some View {
        let titleFraction=max(0,min(1,(progress-0.20)/0.80))
        let subtitleFraction=max(0,min(1,(progress-0.38)/0.62))
        return VStack(alignment:.leading,spacing:0){
            if progress>0 {
                Text(label.uppercased()).font(.system(size:11,weight:.medium)).foregroundStyle(SkyColors.dim)
                    .frame(height:14*titleFraction,alignment:.bottom).clipped()
                    .opacity(Double(titleFraction)).accessibilityHidden(progress<0.75)
                    .padding(.bottom,3*titleFraction)
            }
            Text(value).font(.system(size:large+(16-large)*progress,weight:label=="Model" ? .medium:.semibold))
                .foregroundStyle(color).lineLimit(label=="Model" ? 2:1).minimumScaleFactor(0.65).accessibilityIdentifier(identifier)
            if label=="Model" && progress>0 {
                VStack(alignment:.leading,spacing:1){
                    if let type=displayed.type ?? string(displayedMetadata["aircraft_type"]){Text(type).font(.system(size:10,weight:.medium)).foregroundStyle(SkyColors.dim).lineLimit(1)}
                    if let category=SkyFormat.category(s("category")){Text(category).font(.system(size:10,weight:.medium)).foregroundStyle(SkyColors.dim).lineLimit(1).minimumScaleFactor(0.75)}
                }.frame(height:24*subtitleFraction,alignment:.top).clipped().opacity(Double(subtitleFraction))
                    .accessibilityHidden(progress<0.75).padding(.top,3*subtitleFraction)
            }
        }.padding(.horizontal,10*progress).frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.leading)
            .background(SkyColors.card.opacity(Double(progress)),in:RoundedRectangle(cornerRadius:12)).clipped()
    }
    private func header(progress:CGFloat)->some View {
        SkyHeaderFlow(progress:progress){
            photoColumn
            identityCard("Callsign",displayed.title,progress:progress,large:30).onLongPressGesture(perform:onFollow)
            identityCard("Model",model ?? "—",progress:progress,color:progress>0.85 ? SkyColors.text:SkyColors.dim,large:14)
            identityCard("Route",displayedRoute ?? "—",progress:progress,color:displayedRoute==nil ? SkyColors.dim:SkyColors.accent,large:20,identifier:"compact-aircraft-route")
            Button{showRegistration=true}label:{
                SkyTile(label:expanded ? "Registration":"Reg",value:registration,secondary:[SkyCountry.of(displayed.id),age.map{"("+$0+")"}].compactMap{$0}.joined(separator:" · "),flag:SkyCountry.flag(displayed.id),secondaryLines:2,tileHeight:72+14*progress)
            }.buttonStyle(.plain).disabled(registration=="—").accessibilityIdentifier("aircraft-registration-tile")
            SkyTile(label:"Baro alt",value:SkyFormat.altitude(displayed),marker:displayed.ground ? "●":(SkyFormat.vertical(displayed) ?? 0)>=200 ? "▲":(SkyFormat.vertical(displayed) ?? 0)<=(-200) ? "▼":"●",markerColor:SkyColors.altitude(displayed.altitude,displayed.ground),secondary:SkyFormat.rate(SkyFormat.vertical(displayed)) ?? "– ft/min",tileHeight:72)
            SkyTile(label:"Speed",value:SkyFormat.knots(displayed.speed),tileHeight:72)
            SkyTile(label:"Squawk",value:s("squawk"),tileHeight:72).opacity(Double(progress)).accessibilityHidden(!expanded)
        }.padding(.horizontal,12)
            .contentShape(Rectangle())
            .onTapGesture{if !expanded{settle(.expanded)}}
            .simultaneousGesture(headerDrag,including:expanded ? .none:.all)
    }
    private var grabber:some View {
        ZStack{
            Capsule().fill(SkyColors.dim.opacity(0.55)).frame(width:36,height:4)
            if following{HStack{Spacer();Button(action:onFollow){Image(systemName:"mappin").foregroundStyle(SkyColors.accent)}.buttonStyle(.plain).accessibilityLabel("Stop following")}.padding(.horizontal,16)}
        }.frame(maxWidth:.infinity).frame(height:28).contentShape(Rectangle())
            .onTapGesture{settle(expanded ? .collapsed:.expanded)}
            .simultaneousGesture(headerDrag)
            .accessibilityIdentifier("aircraft-grabber")
    }
    var body:some View {
        GeometryReader{g in
            let small=SkyPanelSizing.compactWidth(screen:g.size.width)
            let peek=28+SkyPanelSizing.headerHeight(photoWidth:small)+72+22+bottomInset
            let height=max(0,min(g.size.height,(expanded ? g.size.height:peek)-SkyPanelMotion.interactiveTravel(dragY,expanded:expanded)))
            let progress=SkyPanelSizing.progress(full:g.size.height,peek:peek,offset:g.size.height-height)
            VStack(spacing:0){
                grabber
                panelScroll(progress:progress)
            }
            .frame(width:g.size.width,height:height,alignment:.top)
            .foregroundStyle(SkyColors.text)
            .background(SkyColors.bg)
            .clipShape(UnevenRoundedRectangle(topLeadingRadius:30,topTrailingRadius:30,style:.continuous))
            .contentShape(Rectangle())
            .frame(maxHeight:.infinity,alignment:.bottom)
        }.ignoresSafeArea(.container,edges:.bottom)
         .task(id:expanded && allowExternalPhotos){
             guard expanded && allowExternalPhotos else{return}
             // Let the opening animation finish before starting extra photo work.
             do{try await Task.sleep(for:.milliseconds(300))}catch{return}
             await loadPanelGallery()
         }
         .onChange(of:expanded){_,value in
             if !value{nativeScrollBusy=false;setScrolling(false)}
         }
         .onChange(of:allowExternalPhotos){_,enabled in if !enabled{gallery=[]}}
         .sheet(isPresented:$showRegistration){SkyRegistrationView(a:a,analytics:analytics,receiver:receiverURL,metadata:metadata,photo:photo,route:route)}
    }
    @ViewBuilder private func panelScroll(progress:CGFloat)->some View {
        if #available(iOS 18.0,*) {
            scrollContent(progress:progress).defaultScrollAnchor(.top,for:.initialOffset)
        }else{scrollContent(progress:progress)}
    }
    private func scrollContent(progress:CGFloat)->some View {
        ScrollView {
            VStack(alignment:.leading,spacing:0){
                header(progress:progress)
                    .accessibilityElement(children:.contain).accessibilityIdentifier("aircraft-header").accessibilityValue(expanded ? "Expanded":"Collapsed")
                    .accessibilityAction(named:Text(expanded ? "Collapse aircraft details":"Expand aircraft details")){settle(expanded ? .collapsed:.expanded)}
                if detailsMounted || expanded {
                    VStack(alignment:.leading,spacing:8){
                        SkyTileGrid(values:[
                            ("Flags",SkyFormat.flags(displayed.flags)),("Emergency",s("emergency").flatMap{$0=="none" ? nil:$0})
                        ])
                        SkyDetailSection(title:"Position",open:false){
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
                    }.padding(.horizontal,12).padding(.bottom,16)
                    .accessibilityHidden(!expanded).allowsHitTesting(expanded && !settling)
                }
            }.padding(.bottom,bottomInset)
             .background(SkyScrollPullBridge(enabled:expanded && !settling,onActivity:{busy in nativeScrollBusy=busy;setScrolling(busy)},onCollapse:{settle(.collapsed)}).frame(width:0,height:0))
        }.scrollDisabled(!expanded)
         .scrollIndicators(expanded ? .visible:.hidden)
         .accessibilityIdentifier(expanded ? "aircraft-expanded-body":"aircraft-collapsed-body")
    }
    private func loadPanelGallery() async {
        var items=SkyPanelPhotoPaging.merge(gallery,SkyPhotoInfo.skylinkGallery(metadata))
        if items.count<3 {
            let extra=await SkyPhotoLookup.shared.gallery(a.id,registration:a.registration ?? string(metadata["registration"]))
            guard !Task.isCancelled else{return}
            items=SkyPanelPhotoPaging.merge(items,extra)
        }
        guard !Task.isCancelled,allowExternalPhotos else{return}
        // Do not insert photo pages while native scrolling is moving.
        while nativeScrollBusy || settling {
            do{try await Task.sleep(for:.milliseconds(100))}catch{return}
        }
        guard !Task.isCancelled,allowExternalPhotos else{return}
        var transaction=Transaction();transaction.disablesAnimations=true
        withTransaction(transaction){gallery=items}
    }
    private func setScrolling(_ busy:Bool){
        if busy && scrollSnapshot==nil{
            scrollSnapshot=SkyPanelSnapshot(aircraft:a,metadata:metadata,photo:photo)
            frozenRoute=route
        }else if !busy && !nativeScrollBusy && !settling && dragY==0 && scrollSnapshot != nil{
            var t=Transaction();t.disablesAnimations=true
            withTransaction(t){scrollSnapshot=nil;frozenRoute=nil}
        }
    }
    private var headerDrag:some Gesture {
        DragGesture(minimumDistance:3,coordinateSpace:.global).onChanged{value in
            guard abs(value.translation.height)>abs(value.translation.width) else{return}
            setScrolling(true);setDrag(value.translation.height)
        }.onEnded{value in
            guard abs(value.translation.height)>abs(value.translation.width) || dragY != 0 else{return}
            finishDrag(value.translation.height,predicted:value.predictedEndTranslation.height)
        }
    }
    private func setDrag(_ value:CGFloat){
        guard abs(dragY-value)>0.5 else{return}
        if settling{motionID+=1;settling=false}
        var t=Transaction();t.disablesAnimations=true
        withTransaction(t){if value < -3 && !expanded{detailsMounted=true};dragY=value}
    }
    private func finishDrag(_ value:CGFloat,velocity:CGFloat){
        // A short pull from the native scroll bounce must not turn into a collapse
        // merely because the user arrived at the top with scroll momentum.
        let prediction=SkyPanelMotion.scrollPrediction(translation:value,velocity:velocity)
        finishDrag(value,predicted:prediction)
    }
    private func finishDrag(_ value:CGFloat,predicted:CGFloat){settle(SkyPanelMotion.destination(expanded:expanded,translation:value,predicted:predicted))}
    private func settle(_ destination:SkyPanelMotion.Destination){
        switch destination{
        case .expanded,.collapsed:
            let target=destination == .expanded
            let returning=target==expanded
            setScrolling(true)
            if target{detailsMounted=true}
            motionID+=1;let id=motionID
            settling=true
            withAnimation(returning ? returnAnimation:panelAnimation,completionCriteria:.logicallyComplete){
                dragY=0;expanded=target
            } completion:{
                guard motionID==id else{return}
                var t=Transaction();t.disablesAnimations=true
                withTransaction(t){
                    if !expanded{detailsMounted=false}
                    settling=false
                    setScrolling(false)
                }
            }
        case .dismissed:
            motionID+=1;settling=false;dragY=0
            setScrolling(false)
            onDismiss()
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
    // Short flicks move the panel perceptibly before release. Keep downward
    // dismissal of the compact card at its original travel and threshold.
    static func interactiveTravel(_ translation:CGFloat,expanded:Bool)->CGFloat {
        if expanded{return translation>0 ? translation*1.45:translation}
        return translation<0 ? translation*1.65:translation
    }
    static func scrollPrediction(translation:CGFloat,velocity:CGFloat)->CGFloat{
        // A short, slow pull rebounds; a purposeful flick carries momentum.
        guard translation>=16,velocity>0 else{return translation}
        return translation+min(90,velocity*0.10)
    }
    static func destination(expanded:Bool,translation:CGFloat,predicted:CGFloat)->Destination {
        if translation < -22 || predicted < -46{return .expanded}
        if translation > (expanded ? 26:35) || predicted > (expanded ? 48:65){return expanded ? .collapsed:.dismissed}
        return expanded ? .expanded:.collapsed
    }
}
