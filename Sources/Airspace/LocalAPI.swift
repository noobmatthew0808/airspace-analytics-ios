import Foundation
final class NoRedirect: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}
final class LocalAPI {
    static let shared = LocalAPI()
    private let session: URLSession
    private init() {
        let c = URLSessionConfiguration.ephemeral
        c.timeoutIntervalForRequest = 20
        c.timeoutIntervalForResource = 30
        c.requestCachePolicy = .reloadIgnoringLocalCacheData
        c.httpCookieStorage = nil
        c.connectionProxyDictionary = [:]
        session = URLSession(configuration:c,delegate:NoRedirect(),delegateQueue:nil)
    }
    func data(_ base:String,_ path:String,_ query:[String:String]=[:]) async throws -> Data {
        let url = try LANAddress.url(base,path:path,query:query)
        let (data,response) = try await session.data(from:url)
        guard let http = response as? HTTPURLResponse else {throw LANError.invalidResponse}
        guard (200..<300).contains(http.statusCode) else {throw LANError.http(http.statusCode)}
        return data
    }
    func json(_ base:String,_ path:String,_ query:[String:String]=[:]) async throws -> [String:Any] {
        guard let obj = try JSONSerialization.jsonObject(with: await data(base,path,query)) as? [String:Any] else {throw LANError.badPayload}
        return obj
    }
    func post(_ base:String,_ path:String,_ payload:[String:Any]) async throws -> [String:Any] {
        // Only explicit user actions may call the existing alert rule endpoint.
        guard path=="/api/alerts/rule" else{throw LANError.invalidAddress}
        let url=try LANAddress.url(base,path:path)
        guard let parts=URLComponents(url:url,resolvingAgainstBaseURL:false),let scheme=parts.scheme,let host=parts.host else{throw LANError.invalidAddress}
        var req=URLRequest(url:url)
        req.httpMethod="POST";req.setValue("application/json",forHTTPHeaderField:"Content-Type")
        req.setValue(scheme+"://"+host+(parts.port.map{":\($0)"} ?? ""),forHTTPHeaderField:"Origin")
        req.httpBody=try JSONSerialization.data(withJSONObject:payload)
        let (bytes,response)=try await session.data(for:req)
        guard let http=response as? HTTPURLResponse else{throw LANError.invalidResponse}
        let obj=(try? JSONSerialization.jsonObject(with:bytes)) as? [String:Any] ?? [:]
        guard (200..<300).contains(http.statusCode) else{throw RuleError.invalid(string(obj["error"]) ?? "Server returned HTTP \(http.statusCode).")}
        return obj
    }
    func decoded<T:Decodable>(_ base:String,_ path:String,_ query:[String:String]=[:]) async throws -> T {
        try JSONDecoder().decode(T.self,from: await data(base,path,query))
    }
}
