import MapKit

enum RangeRings {
    // Closed line only: never use a filled MapCircle for receiver coverage.
    static func outline(center:CLLocationCoordinate2D,km:Double)->[CLLocationCoordinate2D] {
        let rad=Double.pi/180
        let lat=center.latitude*rad,lon=center.longitude*rad,d=km/6371.0
        return (0...120).map { i in
            let b=Double(i % 120)*2*Double.pi/120
            let p=asin(sin(lat)*cos(d)+cos(lat)*sin(d)*cos(b))
            let l=lon+atan2(sin(b)*sin(d)*cos(lat),cos(d)-sin(lat)*sin(p))
            return .init(latitude:p/rad,longitude:(l/rad+540).truncatingRemainder(dividingBy:360)-180)
        }
    }
}
