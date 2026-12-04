import SwiftUI

enum SkyPanelPhotoPaging {
    static func merge(_ first:[SkyPhotoInfo],_ second:[SkyPhotoInfo])->[SkyPhotoInfo]{
        var seen=Set<String>()
        return Array((first+second).filter{seen.insert($0.link).inserted}.prefix(3))
    }
    static func isHorizontal(_ x:CGFloat,_ y:CGFloat)->Bool{abs(x)>abs(y)*1.3}
    static func destination(index:Int,count:Int,width:CGFloat,translation:CGFloat,predicted:CGFloat)->Int{
        guard count>0 else{return 0}
        let threshold=max(24,width*0.20)
        let delta=abs(translation)>threshold ? translation:predicted
        let step=delta < -threshold ? 1:delta > threshold ? -1:0
        return max(0,min(count-1,index+step))
    }
}

// A stable, clipped photo strip: no TabView creation or image replacement
// while the aircraft header is morphing. Vertical gestures remain with the
// parent scroll view, horizontal gestures page only once expanded.
struct SkyPanelPhotoPager:View {
    let items:[SkyPhotoInfo]
    let interactive:Bool
    @State private var selected=0
    @State private var displacement:CGFloat=0
    @State private var horizontal=false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    private var index:Int{max(0,min(max(0,items.count-1),selected))}
    var body:some View{
        GeometryReader{g in
            ZStack{
                SkyColors.card
                if items.isEmpty {
                    Image(systemName:"photo").foregroundStyle(SkyColors.dim).accessibilityHidden(true)
                }else{
                    HStack(spacing:0){
                        ForEach(items.indices,id:\.self){i in
                            let item=items[i]
                            ZStack{
                                SkyColors.card
                                if let url=URL(string:item.large),let thumb=URL(string:item.thumbnail){
                                    SkyPhotoView(url:url,fallback:thumb,active:i==index || interactive).id(item.link)
                                }
                            }.frame(width:g.size.width,height:g.size.height).clipped()
                                .overlay(alignment:.bottomTrailing){
                                    Text("© "+item.photographer+" · "+item.source).font(.system(size:8)).lineLimit(1)
                                        .padding(3).frame(maxWidth:.infinity,alignment:.trailing).background(.black.opacity(0.65)).foregroundStyle(.white)
                                }
                                .accessibilityLabel("Aircraft photograph by "+item.photographer).accessibilityHidden(i != index)
                        }
                    }.offset(x:-CGFloat(index)*g.size.width+displacement)
                        .frame(width:g.size.width,height:g.size.height,alignment:.leading).clipped()
                    if interactive && items.count>1{
                        HStack(spacing:5){
                            ForEach(items.indices,id:\.self){i in
                                Circle().fill(i==index ? Color.white:Color.white.opacity(0.4)).frame(width:6,height:6)
                            }
                        }.padding(6).background(.black.opacity(0.4),in:Capsule()).frame(maxHeight:.infinity,alignment:.bottom).padding(.bottom,17)
                            .allowsHitTesting(false).accessibilityHidden(true)
                    }
                }
            }.contentShape(Rectangle())
                .simultaneousGesture(DragGesture(minimumDistance:14,coordinateSpace:.local).onChanged{v in
                    guard interactive,items.count>1 else{return}
                    if !horizontal{guard SkyPanelPhotoPaging.isHorizontal(v.translation.width,v.translation.height) else{return};horizontal=true}
                    let x=v.translation.width
                    displacement=(index==0 && x>0 || index==items.count-1 && x<0) ? x*0.25:x
                }.onEnded{v in
                    guard horizontal else{return}
                    horizontal=false
                    let target=SkyPanelPhotoPaging.destination(index:index,count:items.count,width:g.size.width,translation:v.translation.width,predicted:v.predictedEndTranslation.width)
                    withAnimation(reduceMotion ? .easeOut(duration:0.12):.spring(response:0.32,dampingFraction:0.94)){selected=target;displacement=0}
                },including:interactive ? .all:.none)
                .accessibilityElement(children:.contain).accessibilityIdentifier("aircraft-photo-gallery")
                .accessibilityValue(items.isEmpty ? "No photograph":"\(index+1) of \(items.count)")
                .accessibilityAdjustableAction{direction in
                    guard interactive else{return}
                    switch direction{
                    case .increment:selected=min(max(0,items.count-1),index+1)
                    case .decrement:selected=max(0,index-1)
                    @unknown default:break
                    }
                }
        }.onChange(of:interactive){_,active in if !active{horizontal=false;displacement=0}}
         .onChange(of:items.count){_,_ in selected=index}
    }
}
