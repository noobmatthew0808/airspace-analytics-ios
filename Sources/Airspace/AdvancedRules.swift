import Foundation
import CoreFoundation

// Derived from upstream Sky App Rules.kt and Region.kt, GPL-3.0-or-later.
enum RuleError:LocalizedError {case invalid(String);var errorDescription:String?{if case .invalid(let s)=self{return s};return nil}}
struct RuleContext {
    let aircraft:Aircraft
    var route:[String:Any]?=nil
    var airports:[[String:Any]] {route?["airports"] as? [[String:Any]] ?? []}
    func texts(_ f:String)->[String] {
        let a=aircraft
        let first=airports.first,last=airports.count>=2 ? airports.last:nil
        func val(_ d:[String:Any]?,_ k:String)->String?{string(d?[k])}
        switch f {
        case "type":return [a.type].compactMap{$0}
        case "callsign":return [a.callsign].compactMap{$0}
        case "reg":return [a.registration].compactMap{$0}
        case "operator":
            if let cs=a.callsign,cs.range(of:"^[A-Za-z]{3}[0-9]",options:.regularExpression) != nil {return [String(cs.prefix(3)).uppercased()]};return []
        case "hex":return [a.id]
        case "desc","squawk","emergency","category":return [string(a.raw[f])].compactMap{$0}
        case "source":return [string(a.raw["type"])].compactMap{$0}
        case "origin":return [val(first,"icao"),val(first,"iata")].compactMap{$0}
        case "destination":return [val(last,"icao"),val(last,"iata")].compactMap{$0}
        case "origin_country":return [val(first,"countryiso2")].compactMap{$0}
        case "destination_country":return [val(last,"countryiso2")].compactMap{$0}
        case "route":
            guard !airports.isEmpty else {return []}
            let icao=airports.compactMap{string($0["icao"])}
            let alternate=airports.compactMap{string($0["iata"]) ?? string($0["icao"])}
            return [icao.count==airports.count ? icao.joined(separator:"-"):nil,alternate.count==airports.count ? alternate.joined(separator:"-"):nil].compactMap{$0}
        default:return []
        }
    }
    func numeric(_ f:String)->Double? {number(aircraft.raw[f=="alt" ? "alt_baro":"gs"])}
    func flag(_ f:String)->Bool {
        switch f {
        case "on_ground":return aircraft.ground
        case "military":return aircraft.flags & 1 != 0
        case "interesting":return aircraft.flags & 2 != 0
        case "pia":return aircraft.flags & 4 != 0
        case "ladd":return aircraft.flags & 8 != 0
        case "emergency_active":return string(aircraft.raw["emergency"]).map{$0 != "none"} ?? false
        case "route_plausible":return route?["plausible"] as? Bool == true
        default:return false
        }
    }
}
enum AdvancedRules {
    typealias Matcher=(RuleContext)->Bool
    static let textFields=["type","callsign","reg","operator","hex","desc","squawk","emergency","origin","destination","origin_country","destination_country","route","category","source"]
    static let numberFields=["alt","gs"]
    static let flagFields=["on_ground","military","interesting","pia","ladd","emergency_active","route_plausible"]
    static func boolean(_ v:Any?)throws->Bool {
        if v == nil || v is NSNull {return true}
        guard let n=v as? NSNumber,CFGetTypeID(n)==CFBooleanGetTypeID() else{throw RuleError.invalid("Expected true or false")}
        return n.boolValue
    }
    static func compile(_ root:[String:Any])throws->Matcher {
        guard root["op"] is String else{throw RuleError.invalid("Root must be an all/any group")}
        return try node(root,depth:1)
    }
    static func node(_ n:[String:Any],depth:Int)throws->Matcher {
        let negate=try boolean(n["not"] ?? false)
        let matcher:Matcher
        if let op=string(n["op"]) {
            guard depth<=4,["all","any"].contains(op),n["field"]==nil,n["cmp"]==nil,n["value"]==nil || n["value"] is NSNull,n["list"]==nil,let children=n["items"] as? [[String:Any]],!children.isEmpty,children.count<=100 else{throw RuleError.invalid("Invalid group (maximum four levels)")}
            let ms=try children.map{try node($0,depth:depth+1)}
            matcher={c in op=="all" ? ms.allSatisfy{$0(c)} : ms.contains{$0(c)}}
        }else{
            guard let field=string(n["field"]),let cmp=string(n["cmp"]),n["list"]==nil,(n["items"] as? [Any] ?? []).isEmpty else{throw RuleError.invalid("Invalid condition")}
            let v=n["value"]
            if textFields.contains(field) {
                if cmp=="exists" {let want=try boolean(v);matcher={c in c.texts(field).contains{!$0.isEmpty}==want}}
                else {
                    let raw=(v as? [String]) ?? (v as? String).map{[$0]} ?? []
                    let vals=raw.map{$0.trimmingCharacters(in:.whitespacesAndNewlines)}.filter{!$0.isEmpty}
                    guard !vals.isEmpty else{throw RuleError.invalid("Text comparison requires a value")}
                    let test:(String)->Bool
                    switch cmp {
                    case "eq","in":test={s in vals.contains{$0.caseInsensitiveCompare(s) == .orderedSame}}
                    case "contains":test={s in vals.contains{ s.lowercased().contains($0.lowercased())}}
                    case "glob","regex":
                        let pattern=vals.map{p in cmp=="glob" ? "^"+p.map{c in c=="*" ? ".*":c=="?" ? ".":NSRegularExpression.escapedPattern(for:String(c))}.joined()+"$":"(?:"+p+")"}.joined(separator:"|")
                        let regex=try NSRegularExpression(pattern:pattern,options:.caseInsensitive)
                        test={s in regex.firstMatch(in:s,range:NSRange(s.startIndex...,in:s)) != nil}
                    case "between":
                        guard vals.count==2 else{throw RuleError.invalid("Between requires two bounds")}
                        test={s in let l=s.lowercased();return l.count==vals[0].count && l.count==vals[1].count && l>=vals[0].lowercased() && l<=vals[1].lowercased()}
                    default:throw RuleError.invalid("Invalid text comparison")
                    }
                    matcher={c in c.texts(field).contains{!$0.isEmpty && test($0)}}
                }
            }else if numberFields.contains(field) {
                if cmp=="exists" {let want=try boolean(v);matcher={($0.numeric(field) != nil)==want}}
                else if cmp=="between" {
                    guard let a=v as? [Any],a.count==2,let x=number(a[0]),let y=number(a[1]) else{throw RuleError.invalid("Between requires two numbers")}
                    matcher={c in c.numeric(field).map{min(x,y)...max(x,y) ~= $0} ?? false}
                }else{
                    guard ["lt","lte","gt","gte","eq"].contains(cmp),let x=number(v) else{throw RuleError.invalid("Invalid number comparison")}
                    matcher={c in guard let y=c.numeric(field) else{return false};switch cmp{case "lt":return y<x;case "lte":return y<=x;case "gt":return y>x;case "gte":return y>=x;default:return y==x}}
                }
            }else if flagFields.contains(field) {
                guard cmp=="is" else{throw RuleError.invalid("Flag requires is")}
                let want=try boolean(v);matcher={$0.flag(field)==want}
            }else{throw RuleError.invalid("Unknown field: "+field)}
        }
        return {c in negate ? !matcher(c):matcher(c)}
    }
}
struct RuleRegion: Codable {
    let type:String
    var center:[Double]?
    var radius_km:Double?
    var points:[[Double]]?
    private func valid(_ p:[Double])->Bool {p.count==2 && (-90...90).contains(p[0]) && (-180...180).contains(p[1])}
    func check()throws {
        if type=="circle" {guard let c=center,valid(c),let r=radius_km,r>0,r<=2000 else{throw RuleError.invalid("Circle requires centre and radius 0–2000 km")}}
        else if type=="polygon" {guard let p=points,(3...500).contains(p.count),p.allSatisfy(valid) else{throw RuleError.invalid("Polygon requires 3–500 valid points")}}
        else{throw RuleError.invalid("Unknown region type")}
    }
    func contains(lat:Double,lon:Double)->Bool {
        guard (try? check()) != nil else{return false}
        if type=="circle",let c=center,let r=radius_km {
            let rad=Double.pi/180,dlat=(lat-c[0])*rad,dlon=(lon-c[1])*rad
            let h=pow(sin(dlat/2),2)+cos(lat*rad)*cos(c[0]*rad)*pow(sin(dlon/2),2)
            return 12742*asin(sqrt(max(0,min(1,h))))<=r
        }
        guard let p=points else{return false}
        var inside=false,j=p.count-1
        for i in p.indices {let yi=p[i][0],xi=p[i][1],yj=p[j][0],xj=p[j][1];if (yi>lat) != (yj>lat) && lon<(xj-xi)*(lat-yi)/(yj-yi)+xi {inside.toggle()};j=i}
        return inside
    }
}
struct SavedAdvancedFilter: Codable,Identifiable {
    var id=UUID()
    var name:String
    var enabled=true
    var ruleJSON:String
    var regionJSON:String=""
    func compiled()throws->AdvancedRules.Matcher {
        guard let object=try JSONSerialization.jsonObject(with:Data(ruleJSON.utf8)) as? [String:Any] else{throw RuleError.invalid("Expected a JSON rule")}
        let matcher=try AdvancedRules.compile(object)
        guard !regionJSON.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty else{return matcher}
        let r=try JSONDecoder().decode(RuleRegion.self,from:Data(regionJSON.utf8))
        try r.check()
        return {c in guard let lat=c.aircraft.lat,let lon=c.aircraft.lon else{return false};return r.contains(lat:lat,lon:lon)&&matcher(c)}
    }
}
