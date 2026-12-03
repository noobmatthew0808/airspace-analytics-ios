import SwiftUI
import UIKit

// Observe the existing native scroll pan rather than competing with its gesture recognizer.
// A single pull can scroll to the top and then move the entire panel.
struct SkyScrollPullBridge:UIViewRepresentable {
    var enabled:Bool
    var onPull:(CGFloat)->Void
    var onEnd:(CGFloat,CGFloat)->Void
    var onCancel:()->Void
    func makeCoordinator()->Coordinator{Coordinator(self)}
    func makeUIView(context:Context)->Probe{
        let v=Probe();v.isUserInteractionEnabled=false;v.backgroundColor = .clear
        v.attach={ [weak coordinator=context.coordinator] view in coordinator?.attach(view)}
        return v
    }
    func updateUIView(_ uiView:Probe,context:Context){context.coordinator.parent=self;context.coordinator.attach(uiView)}
    static func dismantleUIView(_ uiView:Probe,coordinator:Coordinator){coordinator.detach()}
    final class Probe:UIView{
        var attach:((UIView)->Void)?
        override func didMoveToWindow(){super.didMoveToWindow();DispatchQueue.main.async{[weak self] in guard let self else{return};self.attach?(self)}}
        override func didMoveToSuperview(){super.didMoveToSuperview();DispatchQueue.main.async{[weak self] in guard let self else{return};self.attach?(self)}}
    }
    final class Coordinator:NSObject{
        var parent:SkyScrollPullBridge
        weak var scroll:UIScrollView?
        private var origin:CGFloat?
        private var distance:CGFloat=0
        private var startedAtTop=false
        private var originalBounces=true
        private var originalAlwaysBounce=false
        init(_ parent:SkyScrollPullBridge){self.parent=parent}
        func attach(_ v:UIView){
            var ancestor=v.superview
            while let current=ancestor {
                if let s=current as? UIScrollView {
                    if scroll !== s {detach();scroll=s;originalBounces=s.bounces;originalAlwaysBounce=s.alwaysBounceVertical;s.panGestureRecognizer.addTarget(self,action:#selector(pan(_:)))}
                    let wanted=parent.enabled || originalAlwaysBounce
                    if s.alwaysBounceVertical != wanted{s.alwaysBounceVertical=wanted}
                    return
                }
                ancestor=current.superview
            }
        }
        func detach(){
            if let s=scroll{s.panGestureRecognizer.removeTarget(self,action:#selector(pan(_:)));s.bounces=originalBounces;s.alwaysBounceVertical=originalAlwaysBounce}
            scroll=nil;origin=nil;distance=0
        }
        @objc private func pan(_ gesture:UIPanGestureRecognizer){
            guard let s=scroll else{return}
            let translation=gesture.translation(in:s.window).y
            let velocity=gesture.velocity(in:s.window).y
            let atTop=s.contentOffset.y <= -s.adjustedContentInset.top+2
            switch gesture.state {
            case .began:origin=nil;distance=0;startedAtTop=atTop;originalBounces=s.bounces
            case .changed:
                guard parent.enabled else{return}
                if origin==nil,atTop,translation>0,(startedAtTop || velocity>=0) {
                    origin=startedAtTop ? 0:translation
                    s.bounces=false
                }
                if let origin {
                    distance=max(0,translation-origin)
                    let top = -s.adjustedContentInset.top
                    if abs(s.contentOffset.y-top)>0.5{s.setContentOffset(CGPoint(x:s.contentOffset.x,y:top),animated:false)}
                    parent.onPull(distance)
                }
            case .ended:
                if origin != nil{let d=distance;origin=nil;distance=0;s.bounces=originalBounces;parent.onEnd(d,velocity)}
            case .cancelled,.failed:
                if origin != nil{origin=nil;distance=0;s.bounces=originalBounces;parent.onCancel()}
            default:break
            }
        }
    }
}
