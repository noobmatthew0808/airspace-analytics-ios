import Foundation
import SwiftUI
import UIKit
import ImageIO

struct SkyPhotoInfo:Sendable {
    let thumbnail:String
    let large:String
    let link:String
    let photographer:String
    var fields:[String:Any]{["thumbnail_url":thumbnail,"large_url":large,"photo_link":link,"photographer":photographer]}
    static func https(_ s:Any?)->String?{
        guard let text=string(s),let u=URL(string:text),u.scheme=="https",u.host != nil,u.user==nil,u.password==nil else{return nil}
        return text
    }
    static func local(_ row:[String:Any])->SkyPhotoInfo? {
        guard let thumb=https(row["thumbnail_url"]),let link=https(row["photo_link"]),let credit=string(row["photographer"]) else{return nil}
        return .init(thumbnail:thumb,large:https(row["large_url"]) ?? https(row["thumbnail_large_url"]) ?? thumb,link:link,photographer:credit)
    }
    static func parse(_ json:[String:Any])->SkyPhotoInfo? {
        guard let p=(json["photos"] as? [[String:Any]])?.first,
              let thumb=https((p["thumbnail"] as? [String:Any])?["src"]),
              let link=https(p["link"]),let credit=string(p["photographer"]) else{return nil}
        return .init(thumbnail:thumb,large:https((p["thumbnail_large"] as? [String:Any])?["src"]) ?? thumb,link:link,photographer:credit)
    }
}
actor SkyPhotoLookup {
    static let shared=SkyPhotoLookup()
    private var cached:[String:SkyPhotoInfo]=[:]
    private var unavailable:[String:Date]=[:]
    private let session:URLSession={
        let c=URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest=7;c.timeoutIntervalForResource=12;c.httpCookieStorage=nil
        return URLSession(configuration:c)
    }()
    func lookup(_ hex:String) async ->SkyPhotoInfo? {
        guard hex.range(of:"^[0-9a-f]{6}$",options:.regularExpression) != nil else{return nil}
        if let info=cached[hex]{return info}
        if let time=unavailable[hex],Date().timeIntervalSince(time)<300{return nil}
        guard let url=URL(string:"https://api.planespotters.net/pub/photos/hex/"+hex) else{return nil}
        do{
            let (bytes,response)=try await session.data(from:url)
            guard !Task.isCancelled,(response as? HTTPURLResponse)?.statusCode==200,
                  let json=try JSONSerialization.jsonObject(with:bytes) as? [String:Any] else{return nil}
            if let info=SkyPhotoInfo.parse(json){if cached.count>=256{cached.removeAll()};cached[hex]=info;return info}
            if unavailable.count>=256{unavailable.removeAll()};unavailable[hex]=Date()
        }catch{}
        return nil
    }
}
final class SkyPhotoImages {
    static let shared=SkyPhotoImages()
    private let cache=NSCache<NSURL,UIImage>()
    private let session:URLSession={
        let c=URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest=10;c.timeoutIntervalForResource=15;c.httpCookieStorage=nil
        return URLSession(configuration:c)
    }()
    private init(){cache.countLimit=32;cache.totalCostLimit=32*1024*1024}
    func image(_ url:URL) async ->UIImage? {
        if let image=cache.object(forKey:url as NSURL){return image}
        do{
            let (data,response)=try await session.data(from:url)
            guard !Task.isCancelled,(response as? HTTPURLResponse)?.statusCode==200,data.count<10*1024*1024,
                  let source=CGImageSourceCreateWithData(data as CFData,nil),
                  let cg=CGImageSourceCreateThumbnailAtIndex(source,0,[kCGImageSourceCreateThumbnailFromImageAlways:true,kCGImageSourceThumbnailMaxPixelSize:1000,kCGImageSourceCreateThumbnailWithTransform:true] as CFDictionary) else{return nil}
            let image=UIImage(cgImage:cg)
            cache.setObject(image,forKey:url as NSURL,cost:cg.bytesPerRow*cg.height)
            return image
        }catch{return nil}
    }
}
struct SkyPhotoView:View {
    let url:URL
    @State private var image:UIImage?
    @State private var failed=false
    var body:some View{
        GeometryReader{g in
            ZStack{
                SkyColors.card
                if let image{Image(uiImage:image).resizable().scaledToFill().frame(width:g.size.width,height:g.size.height).clipped()}
                else if failed{Image(systemName:"photo").foregroundStyle(SkyColors.dim)}
                else{ProgressView().controlSize(.small)}
            }
        }.task(id:url){
            image=nil;failed=false
            let loaded=await SkyPhotoImages.shared.image(url)
            if !Task.isCancelled{image=loaded;failed=loaded==nil}
        }
    }
}
