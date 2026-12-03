import Foundation

enum SkyPanelSizing {
    static func compactWidth(screen:CGFloat)->CGFloat{min(142,max(80,(screen-32)*0.40))}
    static func expandedWidth(screen:CGFloat)->CGFloat{max(compactWidth(screen:screen),min(230,(screen-32)*0.56))}
    static func photoWidth(screen:CGFloat,progress:CGFloat)->CGFloat{
        let small=compactWidth(screen:screen)
        return small+(expandedWidth(screen:screen)-small)*max(0,min(1,progress))
    }
    static func headerHeight(photoWidth:CGFloat)->CGFloat{max(106,photoWidth/1.5+22)}
    static func progress(full:CGFloat,peek:CGFloat,offset:CGFloat)->CGFloat{
        max(0,min(1,1-offset/max(1,full-peek)))
    }
}
