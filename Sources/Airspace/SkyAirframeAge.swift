import Foundation

enum SkyAirframeAge {
    static func display(_ values:[String:Any],now:Date=Date())->String?{
        var cal=Calendar(identifier:.gregorian)
        cal.timeZone=TimeZone(secondsFromGMT:0)!
        let parser=DateFormatter();parser.locale=Locale(identifier:"en_US_POSIX");parser.timeZone=cal.timeZone
        parser.dateFormat="yyyy-MM-dd"
        parser.isLenient=false
        for key in ["first_flight_date","firstflightdate","built","manufacture_date","manufactured_date","year_manufactured","year_built","build_year","year"]{
            guard let raw=values[key],!(raw is NSNull) else{continue}
            let v=String(describing:raw).trimmingCharacters(in:.whitespacesAndNewlines)
            if v.count==4,let year=Int(v),(1900...cal.component(.year,from:now)).contains(year){
                let years=cal.component(.year,from:now)-year
                return years==0 ? "Built "+v:"~"+String(years)+(years==1 ? " year":" years")
            }
            guard v.count>=10,let date=parser.date(from:String(v.prefix(10))),date<=now,cal.component(.year,from:date)>=1900 else{continue}
            let months=cal.dateComponents([.month],from:date,to:now).month ?? 0
            if months>=12{let years=months/12;return String(years)+(years==1 ? " year":" years")}
            if months==0{return "<1 month"}
            return String(months)+(months==1 ? " month":" months")
        }
        return nil
    }
}
