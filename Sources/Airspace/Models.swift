import Foundation
import CoreFoundation

enum LANError: LocalizedError {
    case invalidAddress, invalidResponse, http(Int), badPayload
    var errorDescription: String? {
        switch self {
        case .invalidAddress: return "Enter a private IPv4 HTTP(S) server address in Settings."
        case .invalidResponse: return "Invalid server response."
        case .http(let code): return "Server returned HTTP \(code)."
        case .badPayload: return "Unexpected server data."
        }
    }
}
enum LANAddress {
    static func isPrivate(_ host: String) -> Bool {
        let parts = host.split(separator: ".", omittingEmptySubsequences: false)
        guard parts.count == 4, parts.allSatisfy({ !$0.isEmpty && $0.allSatisfy(\.isASCII) && $0.allSatisfy(\.isNumber) && ($0.count == 1 || !$0.hasPrefix("0")) }),
              let a = Int(parts[0]), let b = Int(parts[1]), parts.allSatisfy({ Int($0).map { (0...255).contains($0) } ?? false }) else { return false }
        return a == 10 || (a == 172 && (16...31).contains(b)) || (a == 192 && b == 168)
    }
    static func url(_ base: String, path: String, query: [String:String] = [:]) throws -> URL {
        guard var c = URLComponents(string: base.trimmingCharacters(in: .whitespacesAndNewlines)),
              let scheme = c.scheme?.lowercased(), ["http","https"].contains(scheme),
              let host = c.host, isPrivate(host), c.user == nil, c.password == nil,
              c.query == nil, c.fragment == nil, path.hasPrefix("/"),
              !path.contains("..") else { throw LANError.invalidAddress }
        c.path = c.path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        c.path = (c.path.isEmpty ? "" : "/" + c.path) + path
        c.queryItems = query.isEmpty ? nil : query.sorted(by: {$0.key < $1.key}).map { URLQueryItem(name: $0.key, value: $0.value) }
        guard let url = c.url else { throw LANError.invalidAddress }
        return url
    }
}
func number(_ raw: Any?) -> Double? {
    guard let n = raw as? NSNumber, CFGetTypeID(n) != CFBooleanGetTypeID() else { return nil }
    let value = n.doubleValue
    return value.isFinite ? value : nil
}
func string(_ raw: Any?) -> String? {
    guard let s = raw as? String else { return nil }
    let trimmed = s.trimmingCharacters(in: .whitespacesAndNewlines)
    return trimmed.isEmpty ? nil : trimmed
}
struct Aircraft: Identifiable {
    let raw: [String:Any]
    let id: String
    init?(_ raw: [String:Any]) {
        guard let id = string(raw["hex"]), !id.isEmpty else {return nil}
        self.raw = raw; self.id = id.lowercased()
    }
    var registration: String? { string(raw["r"]) }
    var callsign: String? { string(string(raw["flight"])?.replacingOccurrences(of:"@",with:"")) }
    var type: String? { string(raw["t"]) }
    var title: String { callsign ?? registration ?? id.uppercased() }
    var lat: Double? { number(raw["lat"]).flatMap { (-90...90).contains($0) ? $0 : nil } }
    var lon: Double? { number(raw["lon"]).flatMap { (-180...180).contains($0) ? $0 : nil } }
    var heading: Double { number(raw["track"]) ?? number(raw["true_heading"]) ?? number(raw["mag_heading"]) ?? 0 }
    var ground: Bool { string(raw["alt_baro"]) == "ground" }
    var altitude: Double? { ground ? nil : number(raw["alt_baro"]) ?? number(raw["alt_geom"]) }
    var speed: Double? { number(raw["gs"]) }
    var flags: Int { Int(number(raw["dbFlags"]) ?? 0) }
    var military: Bool { flags & 1 != 0 }
    var emergency: Bool { ["7500","7600","7700"].contains(string(raw["squawk"]) ?? "") || (string(raw["emergency"]).map { $0 != "none" } ?? false) }
    var icon: String { AircraftIcons.classify(type, string(raw["category"])) }
    var nonAircraft: Bool { string(raw["category"])?.hasPrefix("C") == true || ["TWR","GND","GRND","SERV"].contains(type?.uppercased() ?? "") }
    var altitudeText: String { ground ? "Ground" : altitude.map { "\(Int($0)) ft" } ?? "—" }
    var validHex: Bool { id.range(of:"^[0-9a-f]{6}$",options:.regularExpression) != nil }
    func matches(_ query: String) -> Bool {
        let fields = [callsign,registration,type,id].compactMap{$0?.uppercased()}
        return query.uppercased().split(whereSeparator:\.isWhitespace).allSatisfy { word in fields.contains { $0.contains(word) } }
    }
}
struct TracePoint: Identifiable {
    let time: Double, lat: Double, lon: Double
    let altitude: Double?
    let ground: Bool, newLeg: Bool
    var id: Double { time }
    static func parse(_ object: [String:Any]) -> [TracePoint] {
        guard let base = number(object["timestamp"]), let rows = object["trace"] as? [[Any]] else {return []}
        return rows.compactMap { row in
            guard row.count >= 4, let t=number(row[0]), let lat=number(row[1]), let lon=number(row[2]), (-90...90).contains(lat), (-180...180).contains(lon) else {return nil}
            return TracePoint(time:base+t,lat:lat,lon:lon,altitude:number(row[3]),ground:string(row[3]) == "ground",newLeg:row.count > 6 && Int(number(row[6]) ?? 0) & 2 != 0)
        }.sorted { $0.time < $1.time }
    }
    static func merge(_ full: [TracePoint], _ recent: [TracePoint]) -> [TracePoint] {
        let start = recent.first?.time ?? .infinity
        return full.filter{$0.time < start} + recent
    }
}
enum AltitudePalette {
    // HSL stops from upstream Sky App Format.kt.
    static func rgb(_ altitude: Double?, ground: Bool) -> (Double,Double,Double) {
        if ground { return (140/255.0,140/255.0,140/255.0) }
        guard let a = altitude else {return (176/255.0,176/255.0,176/255.0)}
        let stops:[(Double,Double)] = [(0,20),(4000,50),(10000,120),(20000,185),(30000,225),(40000,285)]
        var h = stops.last!.1
        if a <= 0 { h = 20 } else {
            for i in 1..<stops.count where a <= stops[i].0 {
                let (x,y)=stops[i-1], (xx,yy)=stops[i]
                h=y+(yy-y)*(a-x)/(xx-x); break
            }
        }
        let c=(1-abs(2*0.55-1))*0.85, x=c*(1-abs((h/60).truncatingRemainder(dividingBy:2)-1)), m=0.55-c/2
        let v:(Double,Double,Double)
        switch h {case ..<60:v=(c,x,0);case ..<120:v=(x,c,0);case ..<180:v=(0,c,x);case ..<240:v=(0,x,c);case ..<300:v=(x,0,c);default:v=(c,0,x)}
        return(v.0+m,v.1+m,v.2+m)
    }
}
struct Analytics: Decodable {
    struct Point: Decodable, Identifiable { let key: String, label: String; let value: Double?; let has_data: Bool?; var id:String {key} }
    struct Breakdown: Decodable, Identifiable { let name:String, value:Double; var id:String{name} }
    struct Coverage: Decodable {let sample_ratio:Double}
    let total:Double, unique_aircraft:Int, estimated_flights:Int, observations:Int, series:[Point], breakdowns:[String:[Breakdown]], coverage:Coverage
}

enum AircraftKind: String, CaseIterable, Codable {
    case airliner="Airliners", regional="Regional jets", turboprop="Turboprops", bizjet="Business jets", light="Light aircraft", helicopter="Helicopters", fighter="Fighters", glider="Gliders & balloons", drone="Drones", other="Unknown type"
    var icons:Set<String> {
        switch self {
        case .airliner:return ["jet_narrow","jet_wide","jet_quad"]
        case .regional:return ["jet_regional"]
        case .turboprop:return ["turboprop"]
        case .bizjet:return ["bizjet"]
        case .light:return ["light"]
        case .helicopter:return ["helicopter"]
        case .fighter:return ["fighter"]
        case .glider:return ["glider","balloon"]
        case .drone:return ["drone"]
        case .other:return ["generic"]
        }
    }
}
enum AircraftFlag: String, CaseIterable, Codable {
    case military="Military", interesting="Interesting", emergency="Emergency"
    func matches(_ a:Aircraft)->Bool {switch self {case .military:return a.military;case .interesting:return a.flags & 2 != 0;case .emergency:return a.emergency}}
}
struct MapFilter: Codable, Equatable {
    var kinds:Set<AircraftKind>=[]
    var flags:Set<AircraftFlag>=[]
    var minFt:Double=0
    var maxFt:Double=45000
    var text=""
    var active:Bool {!kinds.isEmpty || !flags.isEmpty || minFt>0 || maxFt<45000 || !text.trimmingCharacters(in:.whitespacesAndNewlines).isEmpty}
    func matches(_ a:Aircraft)->Bool {
        if !kinds.isEmpty && !kinds.contains(where:{$0.icons.contains(a.icon)}) {return false}
        if !flags.isEmpty && !flags.contains(where:{$0.matches(a)}) {return false}
        if minFt>0 || maxFt<45000 {
            guard let alt=a.ground ? 0 : a.altitude,alt>=minFt,maxFt>=45000 || alt<=maxFt else {return false}
        }
        return a.matches(text)
    }
}
extension TracePoint {
    static func currentLeg(_ points:[TracePoint])->[TracePoint] {
        guard points.count>1 else{return points}
        for i in (1..<points.count).reversed() where points[i].newLeg || points[i].time-points[i-1].time>600 {return Array(points[i...])}
        return points
    }
}

struct NamedQuickFilter: Codable, Identifiable {
    var id=UUID()
    var name:String
    var filter:MapFilter
}
enum Geo {
    static func destination(lat:Double,lon:Double,bearing:Double,km:Double)->(Double,Double) {
        let rad=Double.pi/180, d=km/6371, b=bearing*rad, p=lat*rad, l=lon*rad
        let q=asin(sin(p)*cos(d)+cos(p)*sin(d)*cos(b))
        let t=l+atan2(sin(b)*sin(d)*cos(p),cos(d)-sin(p)*sin(q))
        return (q/rad,(t/rad+540).truncatingRemainder(dividingBy:360)-180)
    }
}

struct SkyTrailRun:Identifiable {
    var id:Int
    var points:[TracePoint]
    var altitude:Double?
    var ground:Bool
    var gap:Bool
    static func runs(_ points:[TracePoint])->[SkyTrailRun] {
        let leg=TracePoint.currentLeg(points)
        guard leg.count>1 else{return []}
        func band(_ p:TracePoint)->Double?{p.altitude.map{Double(Int($0)/500*500)}}
        var out:[SkyTrailRun]=[],current=[leg[0]],alt=band(leg[0]),ground=leg[0].ground
        func emit(_ p:[TracePoint],_ gap:Bool=false){if p.count>1{out.append(SkyTrailRun(id:out.count,points:p,altitude:alt,ground:ground,gap:gap))}}
        for i in 1..<leg.count{
            let p=leg[i],previous=leg[i-1]
            if p.time-previous.time>60 {emit(current);emit([previous,p],true);current=[p];alt=band(p);ground=p.ground;continue}
            current.append(p)
            if band(p) != alt || p.ground != ground{emit(current);current=[p];alt=band(p);ground=p.ground}
        }
        emit(current)
        return out
    }
}
enum SkyChunkHistory{
    static func candidates(_ object:[String:Any],from:Double)->[String]{
        (object["chunks"] as? [String] ?? []).filter{name in
            if ["current_large.gz","current_small.gz"].contains(name){return true}
            guard name.range(of:"^chunk_[0-9]+\\.gz$",options:.regularExpression) != nil,let ms=Double(name.dropFirst(6).dropLast(3))else{return false}
            return ms/1000>=from
        }
    }
    static func points(_ object:[String:Any],from:Double,to:Double,allowed:Set<String>)->[String:[TracePoint]]{
        var result:[String:[TracePoint]]=[:]
        for snapshot in object["files"] as? [[String:Any]] ?? []{
            guard let now=number(snapshot["now"])else{continue}
            for row in snapshot["aircraft"] as? [[Any]] ?? []{
                guard row.count>=7,let hex=string(row[0])?.lowercased(),allowed.contains(hex),let lat=number(row[4]),let lon=number(row[5]),(-90...90).contains(lat),(-180...180).contains(lon)else{continue}
                let t=now-(number(row[6]) ?? 0)
                guard t>=from,t<to else{continue}
                result[hex,default:[]].append(TracePoint(time:t,lat:lat,lon:lon,altitude:number(row[1]),ground:string(row[1])=="ground",newLeg:false))
            }
        }
        return result
    }
    static func merge(_ old:[TracePoint],_ new:[TracePoint],cutoff:Double)->[TracePoint]{
        var out:[TracePoint]=[]
        for p in (old+new).sorted(by:{$0.time<$1.time}) where p.time>=cutoff{
            if let last=out.last,p.time-last.time<0.5 || (last.lat==p.lat && last.lon==p.lon){continue}
            out.append(p)
        }
        return Array(out.suffix(300))
    }
}
