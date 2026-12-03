import Foundation

enum SkyPanelSizing {
    static func compactWidth(screen:CGFloat)->CGFloat{min(142,max(80,(screen-32)*0.40))}
    static func expandedWidth(screen:CGFloat)->CGFloat{max(compactWidth(screen:screen),min(230,(screen-32)*0.56))}
    static func photoWidth(screen:CGFloat,progress:CGFloat)->CGFloat{
        let small=compactWidth(screen:screen)
        return small+(expandedWidth(screen:screen)-small)*max(0,min(1,progress))
    }
    static func headerHeight(photoWidth:CGFloat,expanded:Bool=false)->CGFloat{max(expanded ? 130:106,photoWidth/1.5+22)}
    static func scrollStep(_ offset:CGFloat)->Int{Int((max(0,min(144,offset))/12).rounded())}
    static func scrolledPhotoWidth(screen:CGFloat,step:Int)->CGFloat{
        let large=expandedWidth(screen:screen)
        let small=max(112,compactWidth(screen:screen)*0.88)
        return large+(small-large)*CGFloat(max(0,min(12,step)))/12
    }
    static func progress(full:CGFloat,peek:CGFloat,offset:CGFloat)->CGFloat{
        max(0,min(1,1-offset/max(1,full-peek)))
    }
}
