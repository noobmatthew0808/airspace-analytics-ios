import SwiftUI

// One animatable scalar drives the panel's viewport AND its internal header
// geometry. Children receive the presentation progress, not the final detent.
struct SkyPanelPresentation<Content:View>:View,Animatable {
    var offset:CGFloat
    let full:CGFloat
    let peek:CGFloat
    let width:CGFloat
    @ViewBuilder let content:(CGFloat)->Content
    var animatableData:CGFloat{
        get{offset}
        set{offset=newValue}
    }
    var body:some View{
        let visible=max(0,min(full,full-offset))
        let progress=SkyPanelSizing.progress(full:full,peek:peek,offset:full-visible)
        content(progress)
            .frame(width:width,height:visible,alignment:.top)
            .foregroundStyle(SkyColors.text)
            .background(SkyColors.bg)
            .clipShape(UnevenRoundedRectangle(topLeadingRadius:30,topTrailingRadius:30,style:.continuous))
            .contentShape(Rectangle())
            .frame(maxHeight:.infinity,alignment:.bottom)
    }
}
