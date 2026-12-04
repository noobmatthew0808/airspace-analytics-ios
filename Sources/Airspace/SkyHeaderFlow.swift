import SwiftUI

// All seven tiles and the photo remain the same children during the drag.
struct SkyHeaderFrames {
    let photo:CGRect, callsign:CGRect, model:CGRect, route:CGRect
    let registration:CGRect, altitude:CGRect, speed:CGRect, squawk:CGRect
    let height:CGFloat
    static func make(width:CGFloat,progress:CGFloat)->Self{
        let w=max(1,width),p=max(0,min(1,progress))
        // Compact header retains the original extra 4pt inset on each side.
        let inset:CGFloat=4
        let small=SkyPanelSizing.compactWidth(screen:w+24)
        let left=max(1,w-2*inset-small-10),half=(w-8)/2,third=(w-16)/3
        let compactHeight=SkyPanelSizing.headerHeight(photoWidth:small)
        let cy=compactHeight+10,unit=(w-16)/3.2
        let imageHeight=w/1.5+22
        let y=imageHeight+10,row2=y+80,row3=row2+94
        func mix(_ a:CGRect,_ b:CGRect)->CGRect {
            .init(x:a.minX+(b.minX-a.minX)*p,y:a.minY+(b.minY-a.minY)*p,width:a.width+(b.width-a.width)*p,height:a.height+(b.height-a.height)*p)
        }
        return .init(
            photo:mix(.init(x:w-inset-small,y:0,width:small,height:small/1.5+22),.init(x:0,y:0,width:w,height:imageHeight)),
            callsign:mix(.init(x:inset,y:0,width:left,height:38),.init(x:0,y:y,width:half,height:72)),
            model:mix(.init(x:inset,y:42,width:left,height:28),.init(x:0,y:row2,width:half,height:86)),
            route:mix(.init(x:inset,y:76,width:left,height:30),.init(x:half+8,y:y,width:half,height:72)),
            registration:mix(.init(x:unit*2.15+16,y:cy,width:unit*1.05,height:72),.init(x:half+8,y:row2,width:half,height:86)),
            altitude:mix(.init(x:0,y:cy,width:unit*1.2,height:72),.init(x:0,y:row3,width:third,height:72)),
            speed:mix(.init(x:unit*1.2+8,y:cy,width:unit*0.95,height:72),.init(x:third+8,y:row3,width:third,height:72)),
            squawk:mix(.init(x:w,y:cy,width:0,height:72),.init(x:2*third+16,y:row3,width:third,height:72)),
            height:cy+84+(row3+84-cy-84)*p)
    }
}
struct SkyHeaderFlow:Layout {
    var progress:CGFloat
    var animatableData:CGFloat{get{progress}set{progress=newValue}}
    func sizeThatFits(proposal:ProposedViewSize,subviews:Subviews,cache:inout ())->CGSize{
        let width=proposal.width ?? 340
        return .init(width:width,height:SkyHeaderFrames.make(width:width,progress:progress).height)
    }
    func placeSubviews(in bounds:CGRect,proposal:ProposedViewSize,subviews:Subviews,cache:inout ()){
        let f=SkyHeaderFrames.make(width:bounds.width,progress:progress)
        for (child,rect) in zip(subviews,[f.photo,f.callsign,f.model,f.route,f.registration,f.altitude,f.speed,f.squawk]){
            child.place(at:.init(x:bounds.minX+rect.minX,y:bounds.minY+rect.minY),anchor:.topLeading,proposal:.init(width:max(0,rect.width),height:rect.height))
        }
    }
}
