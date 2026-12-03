import Foundation

// Positive routes are stable for a callsign. Unknown routes get a shorter retry,
// and a failed request never triggers a new request on every receiver tick.
enum SkyRouteWarmup {
    static func due(updated:Date?,hasRoute:Bool,attempted:Date?,now:Date)->Bool {
        if let attempted,now.timeIntervalSince(attempted)<20{return false}
        guard let updated else{return true}
        return now.timeIntervalSince(updated)>=(hasRoute ? 180:30)
    }
}
