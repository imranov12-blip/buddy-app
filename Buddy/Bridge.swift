import UIKit

/// Answers the page's window.BuddyAndroid calls (see Web/buddy-ios.js). Each call arrives as {m: name, a: [arguments]}
/// and must answer at once; anything that shows something on screen runs right after the answer.
final class Bridge {
  static let key = "__buddy_bridge__"
  static var version: String { Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "1.0" }

  weak var owner: WebViewController?
  private var saves: [String: (url: URL, mime: String, handle: FileHandle)] = [:]

  init(owner: WebViewController) { self.owner = owner }

  func handle(_ json: String) -> String? {
    guard let o = Bridge.obj(json), let m = o["m"] as? String else { return nil }
    let a = o["a"] as? [Any] ?? []
    func s(_ i: Int) -> String {
      guard i < a.count else { return "" }
      if let x = a[i] as? String { return x }
      if a[i] is NSNull { return "" }
      return "\(a[i])"
    }
    func n(_ i: Int) -> Double { i < a.count ? ((a[i] as? NSNumber)?.doubleValue ?? Double(s(i)) ?? 0) : 0 }
    func b(_ i: Int) -> Bool { i < a.count ? ((a[i] as? NSNumber)?.boolValue ?? (s(i) == "true")) : false }
    let main = DispatchQueue.main

    switch m {
    case "info":
      return Bridge.jsonString(["native": true, "platform": "ios", "version": "iOS " + Bridge.version,
                                "os": UIDevice.current.systemVersion, "fcm": Push.shared.token ?? "",
                                "notifications": Push.shared.authorized])
    case "notify": Push.shared.showLocal(jsonText: s(0)); return nil
    case "incomingCall": Push.shared.showIncomingCall(jsonText: s(0)); return nil
    case "callState": return nil
    case "fcmToken": return Push.shared.token ?? ""
    case "fcmError": return Push.shared.lastError
    case "fcmRetry": main.async { Push.shared.retry() }; return nil
    case "notificationsOn": return Push.shared.authorized ? "true" : "false"
    case "askNotifications": main.async { Push.shared.ask() }; return nil
    case "shownSince": return Push.shared.shown(kind: s(0), since: n(1)) ? "true" : "false"
    case "explainNotifications":
      let r = s(0), d = s(1)
      main.async { self.owner?.explainNotifications(reason: r, detail: d) }
      return nil
    case "biometric":
      let r = s(0), t = s(1)
      main.async { BioLock.ask(reqId: r, title: t, owner: self.owner) }
      return nil
    case "biometricStatus", "bioSealStatus": return BioLock.status()
    case "bioSeal": return BioLock.seal(s(0))
    case "bioSealed": return BioLock.sealed()
    case "bioClear": BioLock.clear(); return nil
    case "bioUnseal":
      let r = s(0), t = s(1)
      main.async { BioLock.unseal(reqId: r, title: t, owner: self.owner) }
      return nil
    case "share":
      let t = s(0)
      main.async { self.owner?.share(items: [t]) }
      return nil
    case "setStatusBar":
      let c = s(0), dk = b(1)
      main.async { self.owner?.setBar(hex: c, dark: dk) }
      return nil
    case "openSettings":
      main.async { if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) } }
      return nil
    case "toast":
      let t = s(0)
      main.async { self.owner?.toast(t) }
      return nil
    case "saveStart": return saveStart(name: s(0), mime: s(1))
    case "saveChunk": return saveChunk(s(0), s(1))
    case "saveEnd": return saveEnd(s(0))
    default: return nil
    }
  }

  // ---------- saving a photo, video or file: the page sends it in pieces ----------
  private func saveStart(name: String, mime: String) -> String {
    let dir = FileManager.default.temporaryDirectory.appendingPathComponent("save-" + UUID().uuidString, isDirectory: true)
    do {
      try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
      let url = dir.appendingPathComponent(Bridge.cleanName(name))
      FileManager.default.createFile(atPath: url.path, contents: nil)
      let h = try FileHandle(forWritingTo: url)
      let t = UUID().uuidString
      saves[t] = (url, mime, h)
      return t
    } catch {
      return "err:" + error.localizedDescription
    }
  }

  private func saveChunk(_ t: String, _ b64: String) -> String {
    guard let s = saves[t] else { return "err:token" }
    guard let d = Data(base64Encoded: b64) else { return "err:data" }
    s.handle.write(d)
    return "ok"
  }

  private func saveEnd(_ t: String) -> String {
    guard let s = saves.removeValue(forKey: t) else { return "err:token" }
    s.handle.closeFile()
    let url = s.url, mime = s.mime.lowercased()
    DispatchQueue.main.async { self.owner?.deliver(file: url, mime: mime) }
    return "ok"
  }

  // ---------- helpers ----------
  static func cleanName(_ n: String) -> String {
    var x = n.components(separatedBy: CharacterSet(charactersIn: "/\\:\0")).joined(separator: "_")
    x = x.trimmingCharacters(in: .whitespacesAndNewlines)
    if x.isEmpty || x == "." || x == ".." { x = "buddy" }
    return String(x.prefix(120))
  }

  /// A JavaScript string literal for s
  static func quote(_ s: String) -> String {
    guard let d = try? JSONSerialization.data(withJSONObject: [s]), var t = String(data: d, encoding: .utf8), t.count >= 2 else { return "\"\"" }
    t.removeFirst()
    t.removeLast()
    return t.replacingOccurrences(of: "\u{2028}", with: "\\u2028").replacingOccurrences(of: "\u{2029}", with: "\\u2029")
  }

  static func obj(_ s: String) -> [String: Any]? {
    guard let d = s.data(using: .utf8) else { return nil }
    return (try? JSONSerialization.jsonObject(with: d)) as? [String: Any]
  }

  static func jsonString(_ o: [String: Any]) -> String {
    guard let d = try? JSONSerialization.data(withJSONObject: o), let s = String(data: d, encoding: .utf8) else { return "{}" }
    return s
  }
}
