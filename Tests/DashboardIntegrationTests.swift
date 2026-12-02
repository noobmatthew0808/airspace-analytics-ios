import XCTest
import WebKit
@testable import AirspaceAnalytics

final class DashboardIntegrationTests:XCTestCase {
    func testRoutes() throws {
        let base="http://192.168.1.2:8088"
        for p in DashboardPage.allCases {
            let url=try p.url(base)
            XCTAssertTrue(DashboardPage.allowed(url),p.rawValue)
        }
        for p in ["tracker","acars","tracker?anything","unknown"] {
            XCTAssertFalse(DashboardPage.allowed(URL(string:base+"/analytics#"+p)!))
        }
        XCTAssertFalse(DashboardPage.allowed(URL(string:base+"/api/alerts")!))
    }
    @MainActor func testOriginalPagesInWebKit() async throws {
        let configuration=WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        configuration.userContentController.addUserScript(WKUserScript(source:DashboardTheme.startScript,injectionTime:.atDocumentStart,forMainFrameOnly:true))
        configuration.userContentController.addUserScript(WKUserScript(source:DashboardTheme.endScript,injectionTime:.atDocumentEnd,forMainFrameOnly:true))
        let web=WKWebView(frame:CGRect(x:0,y:0,width:390,height:780),configuration:configuration)
        let base="http://127.0.0.1:18088"
        let pages:[(String,String)]=[("/analytics#explore","#exploreChart"),("/analytics#live","#live-root"),("/analytics#alerts","#alertAdd"),("/analytics#flights","#flightsAdd"),("/analytics#settings","#settingsAdsbProviders"),("/analytics#database","#dbExport"),("/","#launcherStatus")]
        for (path,selector) in pages {
            web.load(URLRequest(url:URL(string:base+path)!,cachePolicy:.reloadIgnoringLocalCacheData))
            var ready=false
            for _ in 0..<100 {
                try await Task.sleep(for:.milliseconds(200))
                let js="Boolean(document.querySelector('"+selector+"') && document.querySelector('#airspace-ios-theme'))"
                if (try? await web.evaluateJavaScript(js)) as? Bool == true {ready=true;break}
            }
            XCTAssertTrue(ready,"Original page did not render: "+path)
            let palette=try await web.evaluateJavaScript("getComputedStyle(document.documentElement).getPropertyValue('--bg').trim()") as? String
            XCTAssertEqual(palette?.lowercased(),"#0f1117")
            let nav=try await web.evaluateJavaScript("getComputedStyle(document.querySelector('.topbar')).display") as? String
            XCTAssertEqual(nav,"none")
            let blocked=try await web.callAsyncJavaScript("const r=await fetch('/api/tracker');return r.status",arguments:[:],in:nil,contentWorld:.page) as? Int
            XCTAssertEqual(blocked,403)
        }
        web.stopLoading()
    }
}
