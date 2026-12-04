import SwiftUI
import UIKit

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

// Native horizontal paging, not a simultaneous SwiftUI drag. The outer
// vertical scroll recognizer waits for this recognizer to reject vertical
// intent; a horizontal swipe can therefore never translate the parent.
struct SkyPanelPhotoPager:UIViewRepresentable {
    let items:[SkyPhotoInfo]
    let interactive:Bool
    func makeUIView(context:Context)->SkyNativePhotoPager{
        let view=SkyNativePhotoPager()
        view.accessibilityIdentifier="aircraft-photo-gallery"
        return view
    }
    func updateUIView(_ view:SkyNativePhotoPager,context:Context){
        view.update(items:items,interactive:interactive)
    }
    static func dismantleUIView(_ view:SkyNativePhotoPager,coordinator:()){
        view.cancelLoads()
    }
}

final class SkyHorizontalPhotoScroll:UIScrollView {
    override func gestureRecognizerShouldBegin(_ gestureRecognizer:UIGestureRecognizer)->Bool{
        if gestureRecognizer === panGestureRecognizer{
            let velocity=panGestureRecognizer.velocity(in:self)
            guard SkyPanelPhotoPaging.isHorizontal(velocity.x,velocity.y) else{return false}
        }
        return super.gestureRecognizerShouldBegin(gestureRecognizer)
    }
}

final class SkyNativePhotoPager:UIView,UIScrollViewDelegate {
    private let pages=SkyHorizontalPhotoScroll()
    private let dots=UIPageControl()
    private var images:[UIImageView]=[]
    private var credits:[UILabel]=[]
    private var keys:[String]=[]
    private var loads:[Task<Void,Never>]=[]
    private var index=0
    private var lastWidth:CGFloat=0
    private weak var parentScroll:UIScrollView?
    override init(frame:CGRect){
        super.init(frame:frame)
        clipsToBounds=true
        pages.isPagingEnabled=true
        pages.isDirectionalLockEnabled=true
        pages.alwaysBounceVertical=false
        pages.showsHorizontalScrollIndicator=false
        pages.showsVerticalScrollIndicator=false
        pages.contentInsetAdjustmentBehavior = .never
        pages.delegate=self
        addSubview(pages)
        dots.isUserInteractionEnabled=false
        dots.hidesForSinglePage=true
        dots.currentPageIndicatorTintColor = .white
        dots.pageIndicatorTintColor=UIColor.white.withAlphaComponent(0.45)
        addSubview(dots)
        isAccessibilityElement=true
        accessibilityLabel="Aircraft photographs"
        accessibilityTraits = [.adjustable]
    }
    required init?(coder:NSCoder){fatalError("init(coder:) has not been implemented")}
    override func didMoveToSuperview(){super.didMoveToSuperview();connectParent()}
    override func didMoveToWindow(){super.didMoveToWindow();connectParent()}
    private func connectParent(){
        var current=superview
        while let v=current {
            if let scroll=v as? UIScrollView,scroll !== pages{
                if parentScroll !== scroll{
                    parentScroll=scroll
                    scroll.panGestureRecognizer.require(toFail:pages.panGestureRecognizer)
                }
                return
            }
            current=v.superview
        }
    }
    func cancelLoads(){loads.forEach{$0.cancel()};loads.removeAll()}
    func update(items:[SkyPhotoInfo],interactive:Bool){
        if pages.isScrollEnabled != (interactive && items.count>1){pages.isScrollEnabled=interactive && items.count>1}
        connectParent()
        let next=items.map{$0.link+"|"+$0.large+"|"+$0.photographer+"|"+$0.source}
        guard next != keys else{return}
        let selectedKey=keys.indices.contains(index) ? keys[index]:nil
        // Do not rebuild pages in the middle of a horizontal swipe.
        if pages.isDragging || pages.isDecelerating{return}
        cancelLoads()
        images.forEach{$0.removeFromSuperview()};credits.forEach{$0.removeFromSuperview()}
        images=[];credits=[];keys=next
        index=selectedKey.flatMap{next.firstIndex(of:$0)} ?? min(index,max(0,items.count-1))
        for item in items{
            let image=UIImageView()
            image.contentMode = .scaleAspectFill
            image.clipsToBounds=true
            image.backgroundColor=UIColor(white:0.14,alpha:1)
            let credit=UILabel()
            credit.text="© "+item.photographer+" · "+item.source+"  "
            credit.font = .systemFont(ofSize:8)
            credit.textColor = .white
            credit.backgroundColor=UIColor.black.withAlphaComponent(0.65)
            credit.textAlignment = .right
            credit.lineBreakMode = .byTruncatingTail
            pages.addSubview(image);pages.addSubview(credit)
            images.append(image);credits.append(credit)
            if let thumb=URL(string:item.thumbnail){
                image.image=SkyPhotoImages.shared.cachedImage(thumb)
                let large=URL(string:item.large) ?? thumb
                if let cached=SkyPhotoImages.shared.cachedImage(large){image.image=cached}
                else{
                    loads.append(Task{[weak image] in
                        let loaded=await SkyPhotoImages.shared.image(large)
                        if Task.isCancelled{return}
                        if let loaded{image?.image=loaded}
                        else if image?.image==nil{
                            let fallback=await SkyPhotoImages.shared.image(thumb)
                            if !Task.isCancelled{image?.image=fallback}
                        }
                    })
                }
            }
        }
        dots.numberOfPages=items.count
        dots.currentPage=index
        accessibilityValue=items.isEmpty ? "No photograph":"\(index+1) of \(items.count)"
        lastWidth=0
        setNeedsLayout()
    }
    override func layoutSubviews(){
        super.layoutSubviews()
        let w=bounds.width,h=bounds.height
        guard w>0,h>0 else{return}
        pages.frame=bounds
        let size=CGSize(width:w*CGFloat(images.count),height:h)
        if pages.contentSize != size{pages.contentSize=size}
        for i in images.indices{
            images[i].frame=CGRect(x:CGFloat(i)*w,y:0,width:w,height:h)
            credits[i].frame=CGRect(x:CGFloat(i)*w,y:max(0,h-14),width:w,height:14)
        }
        dots.frame=CGRect(x:0,y:max(0,h-43),width:w,height:29)
        if lastWidth != w{lastWidth=w;pages.setContentOffset(CGPoint(x:CGFloat(index)*w,y:0),animated:false)}
    }
    func scrollViewDidScroll(_ scrollView:UIScrollView){
        guard bounds.width>0,!images.isEmpty else{return}
        let next=max(0,min(images.count-1,Int((scrollView.contentOffset.x/bounds.width).rounded())))
        if next != index{index=next;dots.currentPage=next;accessibilityValue="\(next+1) of \(images.count)"}
    }
    override func accessibilityIncrement(){go(to:index+1)}
    override func accessibilityDecrement(){go(to:index-1)}
    private func go(to value:Int){
        guard pages.isScrollEnabled,!images.isEmpty else{return}
        let next=max(0,min(images.count-1,value))
        pages.setContentOffset(CGPoint(x:CGFloat(next)*bounds.width,y:0),animated:true)
    }
}
