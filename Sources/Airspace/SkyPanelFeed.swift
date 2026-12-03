import SwiftUI
import Foundation

struct SkyPanelSnapshot {
    let aircraft:Aircraft
    let metadata:[String:Any]
    let photo:[String:Any]?
}
final class SkyPanelFeed:ObservableObject {
    @Published private(set) var snapshot:SkyPanelSnapshot?
    private var pending:SkyPanelSnapshot?
    private var busy=false
    func reset(_ value:SkyPanelSnapshot){busy=false;pending=nil;snapshot=value}
    func clear(){busy=false;pending=nil;snapshot=nil}
    func submit(_ value:SkyPanelSnapshot){
        if busy{pending=value;return}
        publish(value)
    }
    func setBusy(_ value:Bool){
        guard busy != value else{return}
        busy=value
        if !value,let next=pending{pending=nil;publish(next)}
    }
    private func publish(_ value:SkyPanelSnapshot){
        if let current=snapshot,current.aircraft.id==value.aircraft.id,
           NSDictionary(dictionary:current.aircraft.raw).isEqual(NSDictionary(dictionary:value.aircraft.raw)),
           NSDictionary(dictionary:current.metadata).isEqual(NSDictionary(dictionary:value.metadata)),
           NSDictionary(dictionary:current.photo ?? [:]).isEqual(NSDictionary(dictionary:value.photo ?? [:])){return}
        var transaction=Transaction();transaction.disablesAnimations=true
        withTransaction(transaction){snapshot=value}
    }
}
