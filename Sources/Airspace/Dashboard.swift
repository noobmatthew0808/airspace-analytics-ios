import SwiftUI
import WebKit
import UIKit

enum DashboardPage: String, CaseIterable {
    case home, traffic="explore", live, alerts, flights, settings, database
    var title:String {switch self {case .home:return "Receiver & feeders";case .traffic:return "Traffic";case .live:return "Live ADS-B";case .alerts:return "Alerts";case .flights:return "Flights log";case .settings:return "Server settings";case .database:return "Database"}}
    var icon:String {switch self {case .home:return "server.rack";case .traffic:return "chart.bar";case .live:return "waveform";case .alerts:return "bell";case .flights:return "airplane";case .settings:return "gearshape";case .database:return "cylinder"}}
    func url(_ base:String)throws->URL {
        let url=try LANAddress.url(base,path:self == .home ? "/" : "/analytics")
        if self == .home {return url}
        var c=URLComponents(url:url,resolvingAgainstBaseURL:false)!
        c.fragment=rawValue
        return c.url!
    }
    static func allowed(_ url:URL)->Bool {
        guard ["/","/analytics","/analytics/"].contains(url.path.isEmpty ? "/" : url.path) else{return false}
        guard let fragment=url.fragment,!fragment.isEmpty else{return true}
        return allCases.contains(where:{$0.rawValue==String(fragment.split(separator:"?").first ?? "")})
    }
}
enum DashboardTheme {
    static let css="""
    :root,:root[data-theme="light"],:root[data-theme="dark"] {
      color-scheme:dark!important;
      --bg:#0F1117!important;--panel:#1A1D27!important;--panel2:#20232E!important;
      --panel3:#242836!important;--line:#2A2D3A!important;--line2:#4A4E5E!important;
      --text:#E4E6EB!important;--muted:#8B8FA3!important;--dim:#8B8FA3!important;
      --aqua:#4F8FF7!important;--blue:#4F8FF7!important;--orange:#F1B970!important;
      --pink:#CB8EFA!important;--red:#F87171!important;--shadow:none!important;
      --radius:16px!important;--font:-apple-system,BlinkMacSystemFont,sans-serif!important;
    }
    html,body {background:#0F1117!important;overscroll-behavior:none}
    .topbar,.sidebar,.overlay,[data-page="tracker"],[data-page="acars"],#settingsTrackerProviders,#settingsAcarsProviders {display:none!important}
    .layout {display:block!important;min-height:0!important}
    .workspace {width:100%!important;min-width:0!important}
    .content {padding:8px 14px 22px!important;margin:0 auto!important}
    .panel,.main-chart-panel,.control-card,.foldout,.launcher-card,.compact-stats {box-shadow:none!important}
    input,select,textarea {font-size:16px!important}
    button,a.btn {touch-action:manipulation}
    """
    static let startScript="""
    (() => {
      const excluded = value => {
        try {
          const u = new URL(value instanceof Request ? value.url : String(value),location.href);
          return u.origin===location.origin && /^\\/api\\/(tracker|acars)(\\/|$)/.test(u.pathname);
        } catch (_) { return false; }
      };
      // This is a new native client, not a migration of an old browser.
      try { if(!localStorage.getItem('airspace-shared-browser-v1')) localStorage.setItem('airspace-shared-browser-v1','native-ios'); }catch(_){}
      const nativeFetch=window.fetch.bind(window);
      window.fetch=(input,init)=>excluded(input) ? Promise.resolve(new Response('{"error":"Not included in iOS"}',{status:403,headers:{"Content-Type":"application/json"}})) : nativeFetch(input,init);
      const origOpen=XMLHttpRequest.prototype.open;
      XMLHttpRequest.prototype.open=function(method,url,...rest){if(excluded(url))throw new Error('Not included in iOS');return origOpen.call(this,method,url,...rest);};
      const guardHash=()=>{if (/^#(tracker|acars)(\\?|$)/.test(location.hash)) location.replace('/analytics#explore');};
      guardHash();addEventListener('hashchange',guardHash,true);
    })();
    """
    static var endScript:String {
        let data=(try? JSONEncoder().encode(css)).flatMap{String(data:$0,encoding:.utf8)} ?? "\"\""
        return """
        (() => {
          const style=document.createElement('style');style.id='airspace-ios-theme';style.textContent=\(data);
          (document.head||document.documentElement).appendChild(style);
          document.documentElement.setAttribute('data-theme','dark');
        })();
        """
    }
}
struct DashboardScreen:View {
    let base:String
    let page:DashboardPage
    var onBack:(()->Void)?=nil
    @State private var loadError:String?
    @State private var reload=UUID()
    var body:some View {
        VStack(spacing:0){
            HStack {
                if let onBack {Button(action:onBack){Image(systemName:"chevron.left").font(.title3)}.accessibilityLabel("Back")}
                Text(page.title).font(.title2.bold())
                Spacer()
                Button{loadError=nil;reload=UUID()}label:{Image(systemName:"arrow.clockwise").font(.title3)}.accessibilityLabel("Reload")
            }.padding(.horizontal,16).padding(.vertical,10)
            if let loadError {ErrorCard(message:loadError).padding(.horizontal)}
            if let url=try? page.url(base){
                DashboardWebView(url:url,onError:{loadError=$0}).id(reload)
            } else {
                ErrorCard(message:"Configure Airspace Analytics under More → Local servers.").padding()
                Spacer()
            }
        }
    }
}
struct DashboardWebView:UIViewRepresentable {
    @Environment(\.skyFloatingBottomPadding) private var floatingBottom
    let url:URL
    var onError:(String?)->Void
    func makeCoordinator()->Coordinator {Coordinator(url:url,onError:onError)}
    func makeUIView(context:Context)->WKWebView {
        let config=WKWebViewConfiguration()
        config.websiteDataStore = .default()
        let user=config.userContentController
        user.addUserScript(WKUserScript(source:DashboardTheme.startScript,injectionTime:.atDocumentStart,forMainFrameOnly:true))
        user.addUserScript(WKUserScript(source:DashboardTheme.endScript,injectionTime:.atDocumentEnd,forMainFrameOnly:true))
        let web=WKWebView(frame:.zero,configuration:config)
        web.navigationDelegate=context.coordinator;web.uiDelegate=context.coordinator
        web.isOpaque=false;web.backgroundColor=UIColor(red:15/255,green:17/255,blue:23/255,alpha:1)
        web.scrollView.backgroundColor=web.backgroundColor
        web.scrollView.contentInsetAdjustmentBehavior = .never
        web.scrollView.contentInset.bottom=floatingBottom
        web.scrollView.verticalScrollIndicatorInsets.bottom=floatingBottom
        web.allowsBackForwardNavigationGestures=true
        web.load(URLRequest(url:url,cachePolicy:.reloadIgnoringLocalCacheData))
        return web
    }
    func updateUIView(_ uiView:WKWebView,context:Context) {context.coordinator.onError=onError;uiView.scrollView.contentInset.bottom=floatingBottom;uiView.scrollView.verticalScrollIndicatorInsets.bottom=floatingBottom}
    static func dismantleUIView(_ uiView:WKWebView,coordinator:Coordinator) {
        uiView.stopLoading();uiView.navigationDelegate=nil;uiView.uiDelegate=nil
        uiView.loadHTMLString("",baseURL:nil)
    }
    final class Coordinator:NSObject,WKNavigationDelegate,WKUIDelegate,WKDownloadDelegate {
        let root:URL
        var onError:(String?)->Void
        private var downloadURL:URL?
        init(url:URL,onError:@escaping(String?)->Void){root=url;self.onError=onError}
        private func sameOrigin(_ u:URL)->Bool {
            u.scheme==root.scheme && u.host==root.host && (u.port ?? (u.scheme=="https" ? 443:80))==(root.port ?? (root.scheme=="https" ? 443:80))
        }
        private func external(_ u:URL) {guard ["http","https"].contains(u.scheme ?? ""),u.user==nil,u.password==nil else{return};UIApplication.shared.open(u)}
        func webView(_ webView:WKWebView,decidePolicyFor action:WKNavigationAction,decisionHandler:@escaping(WKNavigationActionPolicy)->Void){
            guard let u=action.request.url else {decisionHandler(.cancel);return}
            if sameOrigin(u) && (action.shouldPerformDownload || u.path=="/api/database/export") {decisionHandler(.download);return}
            if sameOrigin(u) && DashboardPage.allowed(u) {
                if action.targetFrame==nil {webView.load(action.request);decisionHandler(.cancel)} else {decisionHandler(.allow)}
                return
            }
            if action.navigationType == .linkActivated {external(u)}
            decisionHandler(.cancel)
        }
        func webView(_ webView:WKWebView,decidePolicyFor response:WKNavigationResponse,decisionHandler:@escaping(WKNavigationResponsePolicy)->Void) {
            guard let u=response.response.url,sameOrigin(u) else{decisionHandler(.cancel);return}
            if let http=response.response as? HTTPURLResponse,http.statusCode>=400 {onError("Local server returned HTTP \(http.statusCode).")}
            if u.path=="/api/database/export" || !response.canShowMIMEType {decisionHandler(.download)}else{decisionHandler(.allow)}
        }
        func webView(_ webView:WKWebView,didStartProvisionalNavigation navigation:WKNavigation!){onError(nil)}
        func webView(_ webView:WKWebView,didFinish navigation:WKNavigation!){}
        func webView(_ webView:WKWebView,didFail navigation:WKNavigation!,withError error:Error){if (error as NSError).code != NSURLErrorCancelled {onError(error.localizedDescription)}}
        func webView(_ webView:WKWebView,didFailProvisionalNavigation navigation:WKNavigation!,withError error:Error){if (error as NSError).code != NSURLErrorCancelled {onError(error.localizedDescription)}}
        func webViewWebContentProcessDidTerminate(_ webView:WKWebView){onError("Local page stopped. Tap Reload.")}
        private func presenter(_ web:WKWebView)->UIViewController? {
            var current=web.window?.rootViewController
            while let p=current?.presentedViewController {current=p}
            return current
        }
        func webView(_ webView:WKWebView,createWebViewWith configuration:WKWebViewConfiguration,for action:WKNavigationAction,windowFeatures:WKWindowFeatures)->WKWebView? {
            if action.targetFrame == nil,let u=action.request.url,action.navigationType == .linkActivated {
                if sameOrigin(u) && DashboardPage.allowed(u){webView.load(action.request)}else{external(u)}
            }
            return nil
        }
        func webView(_ webView:WKWebView,runJavaScriptAlertPanelWithMessage message:String,initiatedByFrame frame:WKFrameInfo,completionHandler:@escaping()->Void) {
            guard let p=presenter(webView) else{completionHandler();return}
            let a=UIAlertController(title:"Airspace",message:message,preferredStyle:.alert)
            a.addAction(UIAlertAction(title:"OK",style:.default){_ in completionHandler()});p.present(a,animated:true)
        }
        func webView(_ webView:WKWebView,runJavaScriptConfirmPanelWithMessage message:String,initiatedByFrame frame:WKFrameInfo,completionHandler:@escaping(Bool)->Void) {
            guard let p=presenter(webView) else{completionHandler(false);return}
            let a=UIAlertController(title:"Airspace",message:message,preferredStyle:.alert)
            a.addAction(UIAlertAction(title:"Cancel",style:.cancel){_ in completionHandler(false)})
            a.addAction(UIAlertAction(title:"Confirm",style:.default){_ in completionHandler(true)});p.present(a,animated:true)
        }
        func webView(_ webView:WKWebView,runJavaScriptTextInputPanelWithPrompt prompt:String,defaultText:String?,initiatedByFrame frame:WKFrameInfo,completionHandler:@escaping(String?)->Void) {
            guard let p=presenter(webView) else{completionHandler(nil);return}
            let a=UIAlertController(title:"Airspace",message:prompt,preferredStyle:.alert)
            a.addTextField{$0.text=defaultText}
            a.addAction(UIAlertAction(title:"Cancel",style:.cancel){_ in completionHandler(nil)})
            a.addAction(UIAlertAction(title:"OK",style:.default){[weak a] _ in completionHandler(a?.textFields?.first?.text)});p.present(a,animated:true)
        }
        func webView(_ webView:WKWebView,navigationAction:WKNavigationAction,didBecome download:WKDownload){download.delegate=self}
        func webView(_ webView:WKWebView,navigationResponse:WKNavigationResponse,didBecome download:WKDownload){download.delegate=self}
        func download(_ download:WKDownload,decideDestinationUsing response:URLResponse,suggestedFilename:String,completionHandler:@escaping(URL?)->Void){
            let dir=FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString,isDirectory:true)
            do {
                try FileManager.default.createDirectory(at:dir,withIntermediateDirectories:true)
                let name=URL(fileURLWithPath:suggestedFilename).lastPathComponent
                let u=dir.appendingPathComponent(name.isEmpty ? "airspace.csv":name)
                downloadURL=u;completionHandler(u)
            } catch {onError(error.localizedDescription);completionHandler(nil)}
        }
        func downloadDidFinish(_ download:WKDownload) {
            guard let u=downloadURL,let scene=UIApplication.shared.connectedScenes.compactMap({$0 as? UIWindowScene}).first(where:{$0.activationState == .foregroundActive}),var p=scene.windows.first(where:{$0.isKeyWindow})?.rootViewController else{return}
            while let next=p.presentedViewController{p=next}
            let share=UIActivityViewController(activityItems:[u],applicationActivities:nil)
            share.popoverPresentationController?.sourceView=p.view
            share.popoverPresentationController?.sourceRect=CGRect(x:p.view.bounds.midX,y:p.view.bounds.midY,width:1,height:1)
            share.completionWithItemsHandler={_,_,_,_ in try? FileManager.default.removeItem(at:u.deletingLastPathComponent())}
            p.present(share,animated:true)
        }
        func download(_ download:WKDownload,didFailWithError error:Error,resumeData:Data?){onError(error.localizedDescription)}
    }
}
