import SwiftUI

// One set of children throughout the interactive drag: photo, callsign,
// model and route. Interpolate their actual frames, not replacement views.
struct SkyHeaderFrames {
    let photo:CGRect, callsign:CGRect, model:CGRect, route:CGRect
    let height:CGFloat
    static func make(width:CGFloat,progress:CGFloat)->Self{
        let w=max(1,width),p=max(0,min(1,progress))
        let small=SkyPanelSizing.compactWidth(screen:w+32)
        let left=max(1,w-small-10),half=(w-8)/2
        let compactHeight=SkyPanelSizing.headerHeight(photoWidth:small)
        let imageHeight=w/1.5+22
        let y=imageHeight+10
        func mix(_ a:CGRect,_ b:CGRect)->CGRect {
            .init(x:a.minX+(b.minX-a.minX)*p,y:a.minY+(b.minY-a.minY)*p,width:a.width+(b.width-a.width)*p,height:a.height+(b.height-a.height)*p)
        }
        return .init(photo:mix(.init(x:w-small,y:0,width:small,height:small/1.5+22),.init(x:0,y:0,width:w,height:imageHeight)),
                     callsign:mix(.init(x:0,y:0,width:left,height:38),.init(x:0,y:y,width:half,height:64)),
                     model:mix(.init(x:0,y:42,width:left,height:28),.init(x:0,y:y+72,width:w,height:64)),
                     route:mix(.init(x:0,y:76,width:left,height:30),.init(x:half+8,y:y,width:half,height:64)),
                     height:compactHeight+(y+136-compactHeight)*p)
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
        for (child,rect) in zip(subviews,[f.photo,f.callsign,f.model,f.route]){
            child.place(at:.init(x:bounds.minX+rect.minX,y:bounds.minY+rect.minY),anchor:.topLeading,proposal:.init(width:rect.width,height:rect.height))
        }
    }
}
