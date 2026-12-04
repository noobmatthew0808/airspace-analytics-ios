import SwiftUI
import UIKit

// Ordinary scrolling and both edge rebounds stay entirely in UIScrollView.
// Observe the vertical pan; never change bounces, contentOffset, or SwiftUI
// panel height during a normal drag. Only a deliberate release at the top
// requests a detent change.
struct SkyScrollPullBridge:UIViewRepresentable {
    var enabled:Bool
    var onActivity:(Bool)->Void
    var onCollapse:()->Void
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
        private var pull=SkyScrollPullTracking()
        private var tracking=false
        private var originalAlwaysBounce=false
        private var originalDirectionalLock=false
        private var busy=false
        private var activityToken=0
        private var idleSamples=0
        init(_ parent:SkyScrollPullBridge){self.parent=parent}
        func attach(_ v:UIView){
            var ancestor=v.superview
            while let current=ancestor {
                if let s=current as? UIScrollView {
                    if scroll !== s {
                        detach();scroll=s
                        originalAlwaysBounce=s.alwaysBounceVertical
                        originalDirectionalLock=s.isDirectionalLockEnabled
                        s.panGestureRecognizer.addTarget(self,action:#selector(pan(_:)))
                        s.isDirectionalLockEnabled=true
                    }
                    let wanted=parent.enabled || originalAlwaysBounce
                    if s.alwaysBounceVertical != wanted{s.alwaysBounceVertical=wanted}
                    return
                }
                ancestor=current.superview
            }
        }
        private func beginActivity(){
            activityToken+=1;idleSamples=0
            if !busy{busy=true;parent.onActivity(true)}
        }
        private func endActivity(){
            activityToken+=1;idleSamples=0
            waitForIdle(activityToken)
        }
        private func waitForIdle(_ token:Int){
            DispatchQueue.main.asyncAfter(deadline:.now()+0.10){[weak self] in
                guard let self,self.activityToken==token else{return}
                if let s=self.scroll,self.parent.enabled{
                    let top = -s.adjustedContentInset.top
                    let bottom=max(top,s.contentSize.height-s.bounds.height+s.adjustedContentInset.bottom)
                    if s.isTracking || s.isDragging || s.isDecelerating || s.contentOffset.y<top-1 || s.contentOffset.y>bottom+1{
                        self.idleSamples=0;self.waitForIdle(token);return
                    }
                    self.idleSamples+=1
                    if self.idleSamples<2{self.waitForIdle(token);return}
                }
                if self.busy{self.busy=false;self.parent.onActivity(false)}
            }
        }
        func detach(){
            activityToken+=1;busy=false;tracking=false;pull=SkyScrollPullTracking()
            if let s=scroll{
                s.panGestureRecognizer.removeTarget(self,action:#selector(pan(_:)))
                s.alwaysBounceVertical=originalAlwaysBounce
                s.isDirectionalLockEnabled=originalDirectionalLock
            }
            scroll=nil
        }
        @objc private func pan(_ gesture:UIPanGestureRecognizer){
            guard let s=scroll else{return}
            let point=gesture.location(in:s.window)
            let offset=s.contentOffset.y+s.adjustedContentInset.top
            switch gesture.state {
            case .began:
                tracking=parent.enabled
                pull=SkyScrollPullTracking()
                pull.begin(point:point,offset:offset)
                if tracking{beginActivity()}
            case .changed:
                guard tracking,parent.enabled else{return}
                pull.update(point:point,offset:offset)
            case .ended:
                guard tracking else{return}
                tracking=false
                // UIScrollView may reset its pan translation or begin its
                // rebound before this target receives .ended. Use the last
                // actual finger position and observed top crossing instead.
                let collapse=parent.enabled && pull.shouldCollapse(velocity:gesture.velocity(in:s.window).y)
                pull=SkyScrollPullTracking()
                endActivity()
                if collapse{
                    DispatchQueue.main.async{[weak self] in
                        guard let self,self.parent.enabled,!self.tracking else{return}
                        self.parent.onCollapse()
                    }
                }
            case .cancelled,.failed:
                if tracking{tracking=false;pull=SkyScrollPullTracking();endActivity()}
            default:break
            }
        }
    }
}

enum SkyScrollHandoff {
    // Keep short flicks, bottom overscroll, and a return from deep scrolling
    // as native bounces. An intentional top pull still collapses on release.
    static func shouldCollapse(pull:CGFloat,horizontal:CGFloat,vertical:CGFloat,velocity:CGFloat,beganAtTop:Bool)->Bool{
        guard vertical>0,vertical>abs(horizontal)*1.25,velocity >= -80 else{return false}
        if beganAtTop{return pull>=68 || (pull>=42 && velocity>650)}
        return pull>=125
    }
}

// A recognizer's translation can be reset by UIScrollView itself. Absolute
// touch positions and the observed content edge are stable across that reset.
struct SkyScrollPullTracking {
    private var start=CGPoint.zero
    private var last=CGPoint.zero
    private var initialOffset:CGFloat=0
    private var topReached=false
    private var beganAtTop=false
    private var currentPull:CGFloat=0
    mutating func begin(point:CGPoint,offset:CGFloat){
        start=point;last=point
        initialOffset=max(0,offset)
        beganAtTop=offset<=3
        topReached=beganAtTop;currentPull=0
    }
    mutating func update(point:CGPoint,offset:CGFloat){
        last=point
        // Once the top is reached, keep the measured pull until the gesture
        // ends. Small contentOffset resets during rebound cannot erase it.
        if offset<=3{topReached=true}
        currentPull=topReached ? max(0,point.y-start.y-initialOffset):0
    }
    func shouldCollapse(velocity:CGFloat)->Bool{
        guard topReached else{return false}
        return SkyScrollHandoff.shouldCollapse(pull:currentPull,horizontal:last.x-start.x,vertical:last.y-start.y,velocity:velocity,beganAtTop:beganAtTop)
    }
}
