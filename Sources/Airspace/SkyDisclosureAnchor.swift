import SwiftUI
import UIKit

// Preserve the scroll offset during disclosure resizing, even at the bottom.
// A temporary inset is only retained if necessary to keep the previous
// viewport reachable. It is surrendered as the reader scrolls back up.
final class SkyDisclosureAnchor {
    private weak var scroll:UIScrollView?
    private var sizeObservation:NSKeyValueObservation?
    private var offsetObservation:NSKeyValueObservation?
    private var lockedY:CGFloat?
    private var extra:CGFloat=0
    private var originalBottom:CGFloat=0
    private var adjusting=false
    var isAnimating:Bool{lockedY != nil}
    static func requiredInset(offset:CGFloat,contentHeight:CGFloat,viewport:CGFloat,top:CGFloat,bottom:CGFloat)->CGFloat{
        max(0,offset-max(-top,contentHeight-viewport+bottom))
    }
    func attach(_ s:UIScrollView){
        guard scroll !== s else{return}
        detach()
        scroll=s;originalBottom=s.contentInset.bottom
        sizeObservation=s.observe(\.contentSize,options:[.new]){[weak self] _,_ in
            DispatchQueue.main.async{self?.reconcile()}
        }
        offsetObservation=s.observe(\.contentOffset,options:[.new]){[weak self] _,_ in
            DispatchQueue.main.async{self?.reconcile()}
        }
    }
    func detach(){
        sizeObservation=nil;offsetObservation=nil
        if let s=scroll,extra>0{var inset=s.contentInset;inset.bottom=originalBottom;s.contentInset=inset}
        scroll=nil;lockedY=nil;extra=0
    }
    func begin(closingHeight:CGFloat){
        guard let s=scroll else{return}
        if lockedY==nil{lockedY=max(-s.adjustedContentInset.top,s.contentOffset.y)}
        // Reserve before SwiftUI shrinks content, not after UIKit clamps.
        let base=s.adjustedContentInset.bottom-extra
        let needed=Self.requiredInset(offset:lockedY ?? s.contentOffset.y,contentHeight:s.contentSize.height-max(0,closingHeight),viewport:s.bounds.height,top:s.adjustedContentInset.top,bottom:base)
        setExtra(max(extra,needed+2),in:s)
        reconcile()
    }
    func end(){reconcile();lockedY=nil;reconcile()}
    private func setExtra(_ amount:CGFloat,in s:UIScrollView){
        let target=max(0,amount)
        guard abs(target-extra)>0.5 else{return}
        let previous=s.contentOffset
        extra=target
        var inset=s.contentInset;inset.bottom=originalBottom+target
        s.contentInset=inset
        if abs(s.contentOffset.y-previous.y)>0.5{s.setContentOffset(previous,animated:false)}
    }
    private func reconcile(){
        guard !adjusting,let s=scroll else{return}
        adjusting=true;defer{adjusting=false}
        if let y=lockedY{
            if abs(s.contentOffset.y-y)>0.5{s.setContentOffset(CGPoint(x:s.contentOffset.x,y:y),animated:false)}
            return
        }
        guard extra>0 else{return}
        let need=Self.requiredInset(offset:s.contentOffset.y,contentHeight:s.contentSize.height,viewport:s.bounds.height,top:s.adjustedContentInset.top,bottom:s.adjustedContentInset.bottom-extra)
        if need<extra-0.5{setExtra(need,in:s)}
    }
}
private struct SkyDisclosureAnchorKey:EnvironmentKey {static let defaultValue:SkyDisclosureAnchor?=nil}
extension EnvironmentValues {
    var skyDisclosureAnchor:SkyDisclosureAnchor?{get{self[SkyDisclosureAnchorKey.self]}set{self[SkyDisclosureAnchorKey.self]=newValue}}
}
