import UIKit
import MapKit

struct SkyLabelCandidate {
    let id:String
    let coordinate:CLLocationCoordinate2D
    let iconSize:CGFloat
    let text:String
    let selected:Bool
}
struct SkyScreenLabel {
    let id:String
    let icon:CGRect
    let label:CGRect
    let text:String
    let selected:Bool
}
enum SkyLabelLayout {
    static func nonOverlapping(_ items:[SkyScreenLabel])->[String:String] {
        var accepted:[CGRect]=[]
        var result:[String:String]=[:]
        let sorted=items.sorted{a,b in a.selected==b.selected ? a.id<b.id:a.selected}
        for item in sorted where !item.text.isEmpty {
            // Never cover any aircraft icon; omit only the conflicting label.
            if items.contains(where:{$0.id != item.id && $0.icon.intersects(item.label)}) || accepted.contains(where:{$0.intersects(item.label)}){continue}
            accepted.append(item.label);result[item.id]=item.text
        }
        return result
    }
    static func place(_ items:[SkyLabelCandidate],region:MKCoordinateRegion,heading:Double,size:CGSize)->[String:String] {
        guard size.width>1,size.height>1,region.span.longitudeDelta>0,region.span.latitudeDelta>0 else{return [:]}
        let center=MKMapPoint(region.center)
        let spanX=MKMapSize.world.width*min(360,region.span.longitudeDelta)/360
        let top=MKMapPoint(CLLocationCoordinate2D(latitude:min(85,region.center.latitude+region.span.latitudeDelta/2),longitude:region.center.longitude))
        let bottom=MKMapPoint(CLLocationCoordinate2D(latitude:max(-85,region.center.latitude-region.span.latitudeDelta/2),longitude:region.center.longitude))
        let spanY=max(1,abs(top.y-bottom.y))
        let theta = -heading*Double.pi/180
        let screen=CGRect(origin:.zero,size:size).insetBy(dx:-100,dy:-100)
        let font=UIFont.systemFont(ofSize:10)
        var projected:[SkyScreenLabel]=[]
        for item in items {
            let p=MKMapPoint(item.coordinate)
            var dx=p.x-center.x
            let world=MKMapSize.world.width
            if dx>world/2{dx-=world}else if dx < -world/2{dx+=world}
            let x=dx/spanX*Double(size.width),y=(p.y-center.y)/spanY*Double(size.height)
            let pt=CGPoint(x:Double(size.width)/2+x*cos(theta)-y*sin(theta),y:Double(size.height)/2+x*sin(theta)+y*cos(theta))
            guard screen.contains(pt) else{continue}
            // Allow a little space for rotated silhouettes, outlines and text shadows.
            let half=item.iconSize*0.72
            let icon=CGRect(x:pt.x-half,y:pt.y-half,width:half*2,height:half*2)
            let lines=item.text.components(separatedBy:"\n")
            let width=lines.map{($0 as NSString).size(withAttributes:[.font:font]).width}.max() ?? 0
            let height=ceil(font.lineHeight*CGFloat(lines.count))+4
            let label=CGRect(x:pt.x+item.iconSize/2+4,y:pt.y-height/2,width:ceil(width)+4,height:height)
            projected.append(SkyScreenLabel(id:item.id,icon:icon,label:label,text:item.text,selected:item.selected))
        }
        return nonOverlapping(projected)
    }
}
