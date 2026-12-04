import Foundation
import SwiftUI
import UIKit
import ImageIO

struct SkyPhotoInfo:Sendable {
    let thumbnail:String
    let large:String
    let link:String
    let photographer:String
    var source:String="planespotters.net"
    var fields:[String:Any]{["thumbnail_url":thumbnail,"large_url":large,"photo_link":link,"photographer":photographer]}
    static func https(_ s:Any?)->String?{
        guard let text=string(s),let u=URL(string:text),u.scheme=="https",u.host != nil,u.user==nil,u.password==nil else{return nil}
        return text
    }
    static func local(_ row:[String:Any])->SkyPhotoInfo? {
        guard let thumb=https(row["thumbnail_url"]),let link=https(row["photo_link"]),let credit=string(row["photographer"]) else{return nil}
        return .init(thumbnail:thumb,large:https(row["large_url"]) ?? https(row["thumbnail_large_url"]) ?? thumb,link:link,photographer:credit)
    }
    static func skylinkGallery(_ row:[String:Any])->[SkyPhotoInfo]{
        (row["skylink_photos"] as? [[String:Any]] ?? []).compactMap{item in
            guard let image=https(item["image"]),let link=https(item["link"]),let credit=string(item["photographer"]) else{return nil}
            return .init(thumbnail:image,large:image,link:link,photographer:credit,source:"airport-data.com")
        }
    }
    static func parse(_ json:[String:Any])->SkyPhotoInfo? {parseGallery(json).first}
    static func parseGallery(_ json:[String:Any])->[SkyPhotoInfo] {
        (json["photos"] as? [[String:Any]] ?? []).compactMap{p in
        guard
              let thumb=https((p["thumbnail"] as? [String:Any])?["src"]),
              let link=https(p["link"]),let credit=string(p["photographer"]) else{return nil}
        return .init(thumbnail:thumb,large:https((p["thumbnail_large"] as? [String:Any])?["src"]) ?? thumb,link:link,photographer:credit)
        }
    }
}
actor SkyPhotoLookup {
    static let shared=SkyPhotoLookup()
    private var cached:[String:SkyPhotoInfo]=[:]
    private var galleries:[String:[SkyPhotoInfo]]=[:]
    private var additional:[String:[SkyPhotoInfo]]=[:]
    private var additionalChecked:[String:Date]=[:]
    private var unavailable:[String:Date]=[:]
    private let session:URLSession={
        let c=URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest=7;c.timeoutIntervalForResource=12;c.httpCookieStorage=nil;c.httpMaximumConnectionsPerHost=2
        return URLSession(configuration:c)
    }()
    func gallery(_ hex:String,registration:String?=nil) async ->[SkyPhotoInfo] {
        let hex=hex.lowercased()
        _=await lookup(hex,registration:registration)
        var items=galleries[hex] ?? []
        let reg=registration?.uppercased().trimmingCharacters(in:.whitespacesAndNewlines) ?? ""
        if items.count<3,reg.range(of:"^[A-Z0-9-]{2,16}$",options:.regularExpression) != nil {
            // Planespotters normally supplies only the latest picture.
            // Commons exact registration category can provide additional licensed images.
            if Date().timeIntervalSince(additionalChecked[reg] ?? .distantPast)>600 {
                let photos=await commons(reg)
                if !Task.isCancelled{
                    if additional.count>=128{additional.removeAll();additionalChecked.removeAll()}
                    additional[reg]=photos;additionalChecked[reg]=Date()
                }
            }
            items += additional[reg] ?? []
        }
        var seen=Set<String>()
        return Array(items.filter{seen.insert($0.link).inserted}.prefix(3))
    }
    private func commons(_ reg:String) async ->[SkyPhotoInfo] {
        var c=URLComponents(string:"https://commons.wikimedia.org/w/api.php")!
        c.queryItems=["action":"query","format":"json","generator":"categorymembers","gcmtitle":"Category:"+reg+" (aircraft)","gcmtype":"file","gcmlimit":"12","prop":"imageinfo","iiprop":"url|mime|extmetadata","iiurlwidth":"1000","iiextmetadatafilter":"Artist|LicenseShortName|AttributionRequired|Restrictions"].map{URLQueryItem(name:$0.key,value:$0.value)}
        guard let url=c.url else{return []}
        do{
            var request=URLRequest(url:url)
            request.setValue("AirspaceAnalytics/0.3.11 (+https://github.com/noobmatthew0808/airspace-analytics-ios)",forHTTPHeaderField:"User-Agent")
            let (data,response)=try await session.data(for:request)
            guard (response as? HTTPURLResponse)?.statusCode==200,
                  let json=try JSONSerialization.jsonObject(with:data) as? [String:Any],
                  let query=json["query"] as? [String:Any],let pages=query["pages"] as? [String:[String:Any]] else{return []}
            return pages.values.sorted{(string($0["title"]) ?? "")<(string($1["title"]) ?? "")}.compactMap{page in
                // Require the exact registration in the filename as well as the category.
                guard let title=string(page["title"]),title.uppercased().contains(reg),
                      let info=(page["imageinfo"] as? [[String:Any]])?.first,
                      ["image/jpeg","image/png"].contains(string(info["mime"]) ?? ""),
                      let thumb=SkyPhotoInfo.https(info["thumburl"]),
                      let link=SkyPhotoInfo.https(info["descriptionurl"]),
                      let meta=info["extmetadata"] as? [String:[String:Any]],
                      let license=string(meta["LicenseShortName"]?["value"]),
                      ["CC BY 2.0","CC BY 2.5","CC BY 3.0","CC BY 4.0","CC BY-SA 2.0","CC BY-SA 2.5","CC BY-SA 3.0","CC BY-SA 4.0"].contains(license),
                      string(meta["Restrictions"]?["value"])==nil,
                      let artist=string(meta["Artist"]?["value"]) else{return nil}
                let credit=artist.replacingOccurrences(of:"<[^>]+>",with:"",options:.regularExpression).trimmingCharacters(in:.whitespacesAndNewlines)
                guard !credit.isEmpty else{return nil}
                return SkyPhotoInfo(thumbnail:thumb,large:thumb,link:link,photographer:credit+" · "+license,source:"Wikimedia Commons")
            }.prefix(3).map{$0}
        }catch{return []}

    }
    func lookup(_ hex:String,registration:String?=nil) async ->SkyPhotoInfo? {
        guard hex.range(of:"^[0-9a-f]{6}$",options:.regularExpression) != nil else{return nil}
        if let info=cached[hex]{return info}
        let reg=registration?.uppercased().trimmingCharacters(in:.whitespacesAndNewlines)
        let missKey=hex+"|"+(reg ?? "")
        if let time=unavailable[missKey],Date().timeIntervalSince(time)<60{return nil}
        var paths=["hex/"+hex]
        if let reg,reg.range(of:"^[A-Z0-9-]{2,16}$",options:.regularExpression) != nil{paths.append("reg/"+reg)}
        for path in paths {
        guard !Task.isCancelled,let url=URL(string:"https://api.planespotters.net/pub/photos/"+path) else{return nil}
        do{
            var request=URLRequest(url:url);request.setValue("AirspaceAnalytics/0.3.5 (+https://github.com/noobmatthew0808/airspace-analytics-ios)",forHTTPHeaderField:"User-Agent")
            let (bytes,response)=try await session.data(for:request)
            guard !Task.isCancelled,(response as? HTTPURLResponse)?.statusCode==200,
                  let json=try JSONSerialization.jsonObject(with:bytes) as? [String:Any] else{continue}
            let items=SkyPhotoInfo.parseGallery(json)
            if let info=items.first{if cached.count>=256{cached.removeAll();galleries.removeAll()};cached[hex]=info;galleries[hex]=Array(items.prefix(3));return info}
        }catch{if Task.isCancelled{return nil}}
        }
        if unavailable.count>=256{unavailable.removeAll()};unavailable[missKey]=Date()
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
    private init(){cache.countLimit=160;cache.totalCostLimit=48*1024*1024}
    func cachedImage(_ url:URL)->UIImage?{cache.object(forKey:url as NSURL)}
    func image(_ url:URL) async ->UIImage? {
        if let image=cache.object(forKey:url as NSURL){return image}
        do{
            let (data,response)=try await session.data(from:url)
            guard !Task.isCancelled,(response as? HTTPURLResponse)?.statusCode==200,data.count<10*1024*1024,
                  let source=CGImageSourceCreateWithData(data as CFData,nil),
                  let cg=CGImageSourceCreateThumbnailAtIndex(source,0,[kCGImageSourceCreateThumbnailFromImageAlways:true,kCGImageSourceThumbnailMaxPixelSize:1000,kCGImageSourceCreateThumbnailWithTransform:true,kCGImageSourceShouldCacheImmediately:true] as CFDictionary) else{return nil}
            let image=UIImage(cgImage:cg)
            cache.setObject(image,forKey:url as NSURL,cost:cg.bytesPerRow*cg.height)
            return image
        }catch{return nil}
    }
}
struct SkyPhotoView:View {
    let url:URL
    var fallback:URL?=nil
    var active=true
    @State private var image:UIImage?
    @State private var failed=false
    var body:some View{
        GeometryReader{g in
            ZStack{
                SkyColors.card
                if let image=image ?? SkyPhotoImages.shared.cachedImage(url) ?? fallback.flatMap({SkyPhotoImages.shared.cachedImage($0)}){Image(uiImage:image).resizable().scaledToFill().frame(width:g.size.width,height:g.size.height).clipped()}
                else if failed{Image(systemName:"photo").foregroundStyle(SkyColors.dim)}
                else{ProgressView().controlSize(.small)}
            }
        }.task(id:url.absoluteString+"|"+String(active)){
            guard active else{return}
            failed=false
            if let cached=SkyPhotoImages.shared.cachedImage(url){setImage(cached);return}
            if image==nil,let fallback,let cached=SkyPhotoImages.shared.cachedImage(fallback){setImage(cached)}
            let loaded=await SkyPhotoImages.shared.image(url)
            guard !Task.isCancelled else{return}
            if let loaded{setImage(loaded);return}
            if image==nil,let fallback,fallback != url{let loaded=await SkyPhotoImages.shared.image(fallback);if !Task.isCancelled{setImage(loaded)}}
            if !Task.isCancelled{failed=image==nil}
        }
    }
    private func setImage(_ value:UIImage?){var t=Transaction();t.disablesAnimations=true;withTransaction(t){image=value}}
}


// A short-lived metadata and decoded-thumbnail cache for the current map session.
// No downloaded photos are written to disk or added to the receiver database.
actor SkyVisiblePhotoStore {
    static let shared=SkyVisiblePhotoStore()
    private struct Entry {let info:SkyPhotoInfo?;let expiry:Date}
    private var entries:[String:Entry]=[:]
    private var inFlight:[String:Task<SkyPhotoInfo?,Never>]=[:]
    private func key(_ base:String,_ hex:String,_ registration:String?,_ external:Bool)->String {base+"|"+hex+"|"+(registration?.uppercased() ?? "")+"|"+String(external)}
    func prepare(base:String,hex:String,registration:String?,external:Bool) async ->SkyPhotoInfo? {
        let k=key(base,hex,registration,external)
        if let entry=entries[k],entry.expiry>Date(){return entry.info}
        if let task=inFlight[k]{return await task.value}
        let task=Task<SkyPhotoInfo?,Never>{
            if !base.isEmpty,let j=try? await LocalAPI.shared.json(base,"/api/database/rows",["table":"photo_cache","q":hex,"limit":"10"]),
                let rows=j["rows"] as? [[String:Any]],
                let row=rows.first(where:{string($0["icao"])?.lowercased()==hex && SkyPhotoInfo.local($0) != nil}),
                let info=SkyPhotoInfo.local(row){return info}
            if external{return await SkyPhotoLookup.shared.lookup(hex,registration:registration)}
            return nil
        }
        inFlight[k]=task
        let result=await task.value
        inFlight[k]=nil
        if entries.count>=512 {entries=entries.filter{$0.value.expiry>Date()};if entries.count>=512{entries.removeAll(keepingCapacity:true)}}
        entries[k]=Entry(info:result,expiry:Date().addingTimeInterval(result==nil ? 60:1800))
        return result
    }
    func needsWarmup(base:String,hex:String,registration:String?,external:Bool)->Bool {
        let k=key(base,hex,registration,external)
        if inFlight[k] != nil{return false}
        guard let entry=entries[k],entry.expiry>Date() else{return true}
        guard let info=entry.info,let url=URL(string:info.thumbnail) else{return false}
        return SkyPhotoImages.shared.cachedImage(url)==nil
    }
}


// Main-thread session cache of already prepared photo metadata. Selection can
// consume this synchronously rather than wait for an actor hop and new layout.
final class SkyPreparedPhotos {
    private struct Entry {let info:SkyPhotoInfo;let date:Date}
    private var entries:[String:Entry]=[:]
    private func key(_ base:String,_ hex:String,_ external:Bool)->String{base+"|"+hex+"|"+String(external)}
    func put(base:String,hex:String,external:Bool,info:SkyPhotoInfo,now:Date=Date()){
        if entries.count>=256 {entries=entries.filter{now.timeIntervalSince($0.value.date)<1800};if entries.count>=256{entries.removeAll(keepingCapacity:true)}}
        entries[key(base,hex,external)]=Entry(info:info,date:now)
    }
    func get(base:String,hex:String,external:Bool,now:Date=Date())->SkyPhotoInfo?{
        guard let e=entries[key(base,hex,external)],now.timeIntervalSince(e.date)<1800 else{return nil}
        return e.info
    }
}
