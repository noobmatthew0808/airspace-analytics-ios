import SwiftUI
import UIKit

// Observe the existing native scroll pan rather than competing with its gesture recognizer.
// A single pull can scroll to the top and then move the entire panel.
struct SkyScrollPullBridge:UIViewRepresentable {
    var enabled:Bool
    var onActivity:(Bool)->Void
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
        private var initialScrollDistance:CGFloat=0
        private var beganAtTop=false
        private var idleSamples=0
        private var originalBounces=true
        private var originalAlwaysBounce=false
        private var busy=false
        private var activityToken=0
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
        private func beginActivity(){activityToken+=1;idleSamples=0;if !busy{busy=true;parent.onActivity(true)}}
        private func endActivity(){
            activityToken+=1
            let token=activityToken
            idleSamples=0
            waitForIdle(token)
        }
        private func waitForIdle(_ token:Int){
            DispatchQueue.main.asyncAfter(deadline:.now()+0.12){[weak self] in
                guard let self,self.activityToken==token else{return}
                // UIKit may still be settling a rubber-band after deceleration
                // ends. Keep changing receiver values frozen until both edges
                // are back in bounds for two consecutive samples.
                if let s=self.scroll{
                    let top = -s.adjustedContentInset.top
                    let bottom=max(top,s.contentSize.height-s.bounds.height+s.adjustedContentInset.bottom)
                    let outside=s.contentOffset.y<top-1 || s.contentOffset.y>bottom+1
                    if s.isTracking || s.isDragging || s.isDecelerating || outside{self.idleSamples=0;self.waitForIdle(token);return}
                }
                self.idleSamples+=1
                if self.idleSamples<2{self.waitForIdle(token);return}
                if self.busy{self.busy=false;self.parent.onActivity(false)}
            }
        }
        func detach(){
            activityToken+=1;busy=false
            if let s=scroll{s.panGestureRecognizer.removeTarget(self,action:#selector(pan(_:)));s.bounces=originalBounces;s.alwaysBounceVertical=originalAlwaysBounce}
            scroll=nil;origin=nil;distance=0
        }
        @objc private func pan(_ gesture:UIPanGestureRecognizer){
            guard let s=scroll else{return}
            let translation=gesture.translation(in:s.window).y
            let velocity=gesture.velocity(in:s.window).y
            let atTop=s.contentOffset.y <= -s.adjustedContentInset.top+2
            switch gesture.state {
            case .began:
                origin=nil;distance=0;initialScrollDistance=max(0,s.contentOffset.y+s.adjustedContentInset.top)
                beganAtTop=atTop
                originalBounces=s.bounces;if parent.enabled{beginActivity()}
            case .changed:
                guard parent.enabled else{return}

                // Let UIKit handle ordinary overscroll and its native bounce.
                // Hand off only an intentional pull past the top; preserve the
                // overscroll already visible rather than snapping the header.
                let horizontal=gesture.translation(in:s.window).x
                let top = -s.adjustedContentInset.top
                if origin==nil,atTop,abs(translation)>abs(horizontal),
                   SkyScrollHandoff.shouldTransfer(translation:translation,scrollDistance:initialScrollDistance,beganAtTop:beganAtTop),velocity>0 {
                    let overscroll=max(0,top-s.contentOffset.y)
                    // Preserve the visible rubber-band when ownership changes.
                    // Travel gain belongs to the panel, not the native scroll.
                    let initial=overscroll/1.45
                    origin=translation-initial
                    distance=initial
                    s.bounces=false
                    if abs(s.contentOffset.y-top)>0.5{s.setContentOffset(CGPoint(x:s.contentOffset.x,y:top),animated:false)}
                    parent.onPull(distance)
                }
                if let origin {
                    if translation<origin-8 {self.origin=nil;distance=0;s.bounces=originalBounces;parent.onPull(0);return}
                    let next=max(0,translation-origin)
                    if abs(next-distance)>0.5{distance=next;parent.onPull(distance)}
                }
            case .ended:
                if origin != nil{let d=distance;origin=nil;distance=0;s.bounces=originalBounces;parent.onEnd(d,velocity)}
                endActivity()
            case .cancelled,.failed:
                endActivity()
                if origin != nil{origin=nil;distance=0;s.bounces=originalBounces;parent.onCancel()}
            default:break
            }
        }
    }
}

enum SkyScrollHandoff {
    static func shouldTransfer(translation:CGFloat,scrollDistance:CGFloat,beganAtTop:Bool)->Bool{
        // A fresh pull at the top responds immediately. A pull arriving from
        // deeper in the list gets a longer native rebound before handoff.
        translation-max(0,scrollDistance)>(beganAtTop ? 10:64)
    }
}
