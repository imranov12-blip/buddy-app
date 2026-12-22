import UIKit
import WebKit
import Photos

/// The live Buddy site, full screen, with the phone features the page asks for through Bridge.
final class WebViewController: UIViewController, WKNavigationDelegate, WKUIDelegate {
  static let host = "imranov12-blip.github.io"
  static let base = "https://imranov12-blip.github.io/buddy-app/"

  private(set) var web: WKWebView!
  private lazy var bridge = Bridge(owner: self)
  var pendingHash: String?
  private var loaded = false
  private var barStyle: UIStatusBarStyle = .darkContent
  private var offline: UIView?

  override var preferredStatusBarStyle: UIStatusBarStyle { barStyle }

  var onOurPage: Bool { web?.url?.host == Self.host && web?.url?.scheme == "https" }

  override func viewDidLoad() {
    super.viewDidLoad()
    let d = UserDefaults.standard
    view.backgroundColor = UIColor(hex: d.string(forKey: "bar") ?? "") ?? UIColor(red: 0xF5 / 255.0, green: 0xF8 / 255.0, blue: 0xFC / 255.0, alpha: 1)
    if d.object(forKey: "bar_dark") != nil { barStyle = d.bool(forKey: "bar_dark") ? .lightContent : .darkContent }

    let cfg = WKWebViewConfiguration()
    cfg.allowsInlineMediaPlayback = true
    cfg.mediaTypesRequiringUserActionForPlayback = [] // Buds play with sound without an extra tap
    cfg.allowsPictureInPictureMediaPlayback = true
    cfg.applicationNameForUserAgent = "Mobile/15E148 BuddyIOS/\(Bridge.version)"
    let uc = WKUserContentController()
    if let s = Self.script("buddy-ios") { uc.addUserScript(WKUserScript(source: s, injectionTime: .atDocumentStart, forMainFrameOnly: true)) }
    if let s = Self.script("buddy-native") { uc.addUserScript(WKUserScript(source: s, injectionTime: .atDocumentEnd, forMainFrameOnly: true)) }
    cfg.userContentController = uc

    web = WKWebView(frame: view.bounds, configuration: cfg)
    web.autoresizingMask = [.flexibleWidth, .flexibleHeight]
    web.navigationDelegate = self
    web.uiDelegate = self
    web.isOpaque = false
    web.backgroundColor = view.backgroundColor
    web.scrollView.backgroundColor = view.backgroundColor
    web.scrollView.contentInsetAdjustmentBehavior = .never // the page places itself around the notch (viewport-fit=cover)
    web.scrollView.bounces = false
    web.allowsLinkPreview = false
    if #available(iOS 16.4, *) { web.isInspectable = true }
    view.addSubview(web)
    load(hash: pendingHash)
    pendingHash = nil
  }

  private static func script(_ name: String) -> String? {
    guard let u = Bundle.main.url(forResource: name, withExtension: "js") else { return nil }
    return try? String(contentsOf: u, encoding: .utf8)
  }

  private func load(hash: String?) {
    guard let u = URL(string: Self.base + (hash ?? "")) else { return }
    web.load(URLRequest(url: u))
  }

  func js(_ code: String) {
    web?.evaluateJavaScript(code, completionHandler: nil)
  }

  func openHash(_ h: String) {
    if loaded { js("location.hash=\(Bridge.quote(h))") } else if web == nil { pendingHash = h } else { load(hash: h) }
  }

  // ---------- navigation: Buddy stays inside, everything else opens outside ----------
  func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction, decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
    guard let url = action.request.url else { decisionHandler(.cancel); return }
    let scheme = url.scheme?.lowercased() ?? ""
    if scheme == "about" || scheme == "blob" || scheme == "data" { decisionHandler(.allow); return }
    if scheme == "http" || scheme == "https" {
      if let f = action.targetFrame, !f.isMainFrame { decisionHandler(.allow); return } // maps and other embedded frames
      if url.host == Self.host { decisionHandler(.allow); return }
      decisionHandler(.cancel)
      UIApplication.shared.open(url)
      return
    }
    decisionHandler(.cancel)
    UIApplication.shared.open(url) // WhatsApp, Telegram, phone, mail
  }

  func webView(_ webView: WKWebView, decidePolicyFor response: WKNavigationResponse, decisionHandler: @escaping (WKNavigationResponsePolicy) -> Void) {
    if response.isForMainFrame, !response.canShowMIMEType, let u = response.response.url, u.scheme?.hasPrefix("http") == true {
      decisionHandler(.cancel)
      UIApplication.shared.open(u)
      return
    }
    decisionHandler(.allow)
  }

  func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration, for action: WKNavigationAction,
               windowFeatures: WKWindowFeatures) -> WKWebView? {
    if let url = action.request.url {
      let scheme = url.scheme?.lowercased() ?? ""
      if url.host == Self.host && scheme == "https" {
        webView.load(action.request)
      } else if scheme != "about" && scheme != "blob" && scheme != "data" && scheme != "javascript" {
        UIApplication.shared.open(url)
      }
    }
    return nil
  }

  func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
    loaded = true
    hideOffline()
  }

  func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
    let e = error as NSError
    if e.domain == NSURLErrorDomain && e.code == NSURLErrorCancelled { return }
    if e.domain == "WebKitErrorDomain" && e.code == 102 { return } // frame load interrupted (a link opened outside)
    if !loaded { showOffline() }
  }

  func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
    loaded = false
    load(hash: nil)
  }

  // ---------- camera and microphone for calls: allowed for Buddy's own page (iOS still asks once) ----------
  func webView(_ webView: WKWebView, requestMediaCapturePermissionFor origin: WKSecurityOrigin, initiatedByFrame frame: WKFrameInfo,
               type: WKMediaCaptureType, decisionHandler: @escaping (WKPermissionDecision) -> Void) {
    decisionHandler(origin.host == Self.host ? .grant : .prompt)
  }

  // ---------- the page's alert / confirm / prompt (and the bridge, which uses a special prompt) ----------
  func webView(_ webView: WKWebView, runJavaScriptAlertPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo,
               completionHandler: @escaping () -> Void) {
    let a = UIAlertController(title: nil, message: message, preferredStyle: .alert)
    a.addAction(UIAlertAction(title: "حسناً", style: .default) { _ in completionHandler() })
    if !presentOnTop(a) { completionHandler() }
  }

  func webView(_ webView: WKWebView, runJavaScriptConfirmPanelWithMessage message: String, initiatedByFrame frame: WKFrameInfo,
               completionHandler: @escaping (Bool) -> Void) {
    let a = UIAlertController(title: nil, message: message, preferredStyle: .alert)
    a.addAction(UIAlertAction(title: "إلغاء", style: .cancel) { _ in completionHandler(false) })
    a.addAction(UIAlertAction(title: "موافق", style: .default) { _ in completionHandler(true) })
    if !presentOnTop(a) { completionHandler(false) }
  }

  func webView(_ webView: WKWebView, runJavaScriptTextInputPanelWithPrompt prompt: String, defaultText: String?,
               initiatedByFrame frame: WKFrameInfo, completionHandler: @escaping (String?) -> Void) {
    if prompt == Bridge.key {
      // only Buddy's own page may use the bridge
      guard frame.isMainFrame, frame.securityOrigin.host == Self.host, frame.securityOrigin.protocol == "https" else {
        completionHandler(nil)
        return
      }
      completionHandler(bridge.handle(defaultText ?? ""))
      return
    }
    let a = UIAlertController(title: nil, message: prompt, preferredStyle: .alert)
    a.addTextField { $0.text = defaultText }
    a.addAction(UIAlertAction(title: "إلغاء", style: .cancel) { _ in completionHandler(nil) })
    a.addAction(UIAlertAction(title: "موافق", style: .default) { [weak a] _ in completionHandler(a?.textFields?.first?.text ?? "") })
    if !presentOnTop(a) { completionHandler(nil) }
  }

  // ---------- things the bridge asks for ----------
  func setBar(hex: String, dark: Bool) {
    guard let c = UIColor(hex: hex) else { return }
    UserDefaults.standard.set(hex, forKey: "bar")
    UserDefaults.standard.set(dark, forKey: "bar_dark")
    view.backgroundColor = c
    web.backgroundColor = c
    web.scrollView.backgroundColor = c
    barStyle = dark ? .lightContent : .darkContent
    setNeedsStatusBarAppearanceUpdate()
  }

  func share(items: [Any]) {
    let a = UIActivityViewController(activityItems: items, applicationActivities: nil)
    a.popoverPresentationController?.sourceView = view
    a.popoverPresentationController?.sourceRect = CGRect(x: view.bounds.midX, y: view.bounds.maxY - 40, width: 1, height: 1)
    _ = presentOnTop(a)
  }

  /// A saved photo or video goes to the Photos album; any other file to the Files app (the user picks the folder).
  func deliver(file: URL, mime: String) {
    let ext = file.pathExtension.lowercased()
    let isVideo = mime.hasPrefix("video/") || ["mp4", "mov", "m4v"].contains(ext)
    let isImage = !isVideo && (mime.hasPrefix("image/") || ["jpg", "jpeg", "png", "gif", "heic", "webp"].contains(ext))
    guard isImage || isVideo else {
      let p = UIDocumentPickerViewController(forExporting: [file], asCopy: true)
      _ = presentOnTop(p)
      return
    }
    PHPhotoLibrary.requestAuthorization(for: .addOnly) { st in
      guard st == .authorized || st == .limited else {
        DispatchQueue.main.async { self.share(items: [file]) }
        return
      }
      PHPhotoLibrary.shared().performChanges({
        if isVideo {
          _ = PHAssetChangeRequest.creationRequestForAssetFromVideo(atFileURL: file)
        } else {
          _ = PHAssetChangeRequest.creationRequestForAssetFromImage(atFileURL: file)
        }
      }) { ok, _ in
        DispatchQueue.main.async {
          if ok { self.toast("تم الحفظ في الصور ✓") } else { self.share(items: [file]) }
        }
      }
    }
  }

  func explainNotifications(reason: String, detail: String) {
    let title: String
    var msg: String
    var settings = false
    switch reason {
    case "perm":
      title = "الإشعارات متوقفة"
      msg = "اسمح لـ Buddy بالإشعارات من إعدادات iPhone حتى تصلك الرسائل والمكالمات وهو مغلق."
      settings = true
    case "token":
      title = "تعذّر تسجيل هذا الهاتف للإشعارات"
      msg = "تأكد من الاتصال بالإنترنت ثم حاول مرة أخرى."
    default:
      title = "تعذّر حفظ هذا الهاتف للإشعارات"
      msg = "حاول مرة أخرى بعد قليل."
    }
    if !detail.isEmpty { msg += "\n\n(" + detail + ")" }
    let a = UIAlertController(title: title, message: msg, preferredStyle: .alert)
    if settings {
      a.addAction(UIAlertAction(title: "فتح الإعدادات", style: .default) { _ in
        if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) }
      })
    }
    a.addAction(UIAlertAction(title: settings ? "لاحقاً" : "حسناً", style: .cancel))
    _ = presentOnTop(a)
  }

  func toast(_ text: String) {
    let pad = UIView()
    pad.backgroundColor = UIColor.black.withAlphaComponent(0.82)
    pad.layer.cornerRadius = 14
    let l = UILabel()
    l.text = text
    l.textColor = .white
    l.font = .systemFont(ofSize: 15, weight: .medium)
    l.numberOfLines = 3
    l.textAlignment = .center
    l.translatesAutoresizingMaskIntoConstraints = false
    pad.translatesAutoresizingMaskIntoConstraints = false
    pad.addSubview(l)
    view.addSubview(pad)
    NSLayoutConstraint.activate([
      l.leadingAnchor.constraint(equalTo: pad.leadingAnchor, constant: 16),
      l.trailingAnchor.constraint(equalTo: pad.trailingAnchor, constant: -16),
      l.topAnchor.constraint(equalTo: pad.topAnchor, constant: 10),
      l.bottomAnchor.constraint(equalTo: pad.bottomAnchor, constant: -10),
      pad.centerXAnchor.constraint(equalTo: view.centerXAnchor),
      pad.widthAnchor.constraint(lessThanOrEqualTo: view.widthAnchor, constant: -48),
      pad.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor, constant: -90),
    ])
    pad.alpha = 0
    UIView.animate(withDuration: 0.2) { pad.alpha = 1 }
    UIView.animate(withDuration: 0.3, delay: 2.4, options: []) { pad.alpha = 0 } completion: { _ in pad.removeFromSuperview() }
  }

  // ---------- no connection ----------
  private func showOffline() {
    guard offline == nil else { return }
    let v = UIView(frame: view.bounds)
    v.autoresizingMask = [.flexibleWidth, .flexibleHeight]
    v.backgroundColor = view.backgroundColor
    let l = UILabel()
    l.text = "لا يوجد اتصال بالإنترنت"
    l.font = .systemFont(ofSize: 18, weight: .semibold)
    l.textColor = barStyle == .lightContent ? .white : .darkGray
    let b = UIButton(type: .system)
    b.setTitle("إعادة المحاولة", for: .normal)
    b.titleLabel?.font = .systemFont(ofSize: 17, weight: .semibold)
    b.addTarget(self, action: #selector(retryLoad), for: .touchUpInside)
    let st = UIStackView(arrangedSubviews: [l, b])
    st.axis = .vertical
    st.spacing = 16
    st.alignment = .center
    st.translatesAutoresizingMaskIntoConstraints = false
    v.addSubview(st)
    NSLayoutConstraint.activate([st.centerXAnchor.constraint(equalTo: v.centerXAnchor), st.centerYAnchor.constraint(equalTo: v.centerYAnchor)])
    view.addSubview(v)
    offline = v
  }

  private func hideOffline() {
    offline?.removeFromSuperview()
    offline = nil
  }

  @objc private func retryLoad() {
    hideOffline()
    load(hash: nil)
  }

  /// Shows a controller on top of whatever is showing; false when nothing can show it now.
  @discardableResult
  private func presentOnTop(_ vc: UIViewController) -> Bool {
    guard view.window != nil else { return false }
    var top: UIViewController = self
    while let p = top.presentedViewController { top = p }
    if top.isBeingDismissed || top is UIAlertController && vc is UIAlertController { return false }
    top.present(vc, animated: true)
    return true
  }
}

extension UIColor {
  convenience init?(hex: String) {
    var s = hex.trimmingCharacters(in: .whitespaces)
    if s.hasPrefix("#") { s.removeFirst() }
    guard s.count == 6 || s.count == 8, let v = UInt64(s, radix: 16) else { return nil }
    let r, g, b, a: CGFloat
    if s.count == 8 {
      a = CGFloat((v >> 24) & 0xFF) / 255; r = CGFloat((v >> 16) & 0xFF) / 255; g = CGFloat((v >> 8) & 0xFF) / 255; b = CGFloat(v & 0xFF) / 255
    } else {
      a = 1; r = CGFloat((v >> 16) & 0xFF) / 255; g = CGFloat((v >> 8) & 0xFF) / 255; b = CGFloat(v & 0xFF) / 255
    }
    self.init(red: r, green: g, blue: b, alpha: a)
  }
}
