import UIKit
import UserNotifications
import FirebaseMessaging

/// Notifications: permission, the Firebase address the server sends to, and the app's own notifications.
final class Push {
  static let shared = Push()
  var firebase = false
  private(set) var token: String?
  var lastError = ""
  private(set) var authorized = false
  weak var web: WebViewController?
  private var shownLog: [(kind: String, at: Double)] = []

  func refresh() {
    UNUserNotificationCenter.current().getNotificationSettings { s in
      let ok = s.authorizationStatus == .authorized || s.authorizationStatus == .provisional || s.authorizationStatus == .ephemeral
      DispatchQueue.main.async {
        self.authorized = ok
        if ok { UIApplication.shared.registerForRemoteNotifications() }
      }
    }
  }

  /// The page's "enable notifications": asks iOS once; after a "no", iOS no longer asks, so Buddy's settings page opens instead.
  func ask() {
    UNUserNotificationCenter.current().getNotificationSettings { s in
      DispatchQueue.main.async {
        switch s.authorizationStatus {
        case .notDetermined:
          UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) { ok, err in
            DispatchQueue.main.async {
              self.authorized = ok
              if ok {
                UIApplication.shared.registerForRemoteNotifications()
                self.retry()
              } else if let e = err {
                self.lastError = "permission: " + e.localizedDescription
              }
            }
          }
        case .denied:
          if let u = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(u) }
        default:
          self.authorized = true
        }
      }
    }
  }

  func setToken(_ t: String?) {
    DispatchQueue.main.async {
      guard let t = t, !t.isEmpty else { return }
      let changed = t != self.token
      self.token = t
      self.lastError = ""
      if changed {
        self.web?.js("window.BuddyNativeFcm=\(Bridge.quote(t));dispatchEvent(new CustomEvent('buddy-native-fcm',{detail:window.BuddyNativeFcm}))")
      }
    }
  }

  func retry() {
    guard firebase else {
      if lastError.isEmpty { lastError = "Firebase is not set up in this build" }
      return
    }
    Messaging.messaging().token { t, e in
      if let e = e { DispatchQueue.main.async { self.lastError = e.localizedDescription } }
      self.setToken(t)
    }
  }

  // ---------- the app's own notifications (Ping, a test, a message while Buddy is in the background) ----------
  func showLocal(jsonText: String) {
    guard let o = Bridge.obj(jsonText) else { return }
    let c = UNMutableNotificationContent()
    c.title = (o["title"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "Buddy"
    c.body = o["body"] as? String ?? ""
    c.sound = .default
    let kind = o["kind"] as? String ?? "note"
    let chat = o["chat"] as? String ?? ""
    c.userInfo = ["kind": kind, "chat": chat]
    if !chat.isEmpty { c.threadIdentifier = chat }
    var id = UUID().uuidString
    if let m = o["id"] as? String, !m.isEmpty { id = "m-" + m } else if let t = o["tag"] as? String, !t.isEmpty { id = "t-" + t }
    UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: id, content: c, trigger: nil))
  }

  func showIncomingCall(jsonText: String) {
    // While Buddy is open the page rings itself. In the background iOS soon pauses the page, so calls then come
    // from the server's push (a phone-style call screen needs CallKit and VoIP push: a later step).
    guard UIApplication.shared.applicationState != .active, let o = Bridge.obj(jsonText) else { return }
    let c = UNMutableNotificationContent()
    c.title = (o["name"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? "Buddy"
    let video = (o["video"] as? Bool) ?? false
    c.body = video ? "🎥 مكالمة فيديو واردة" : "📞 مكالمة صوتية واردة"
    c.sound = .default
    let from = o["from"] as? String ?? ""
    let id = o["id"] as? String ?? ""
    c.userInfo = ["kind": "call", "sender": from, "call": id, "video": video ? "1" : "0"]
    UNUserNotificationCenter.current().add(UNNotificationRequest(identifier: "call-" + id, content: c, trigger: nil))
  }

  func markShown(_ info: [AnyHashable: Any]) {
    let kind = info["kind"] as? String ?? "message"
    shownLog.append((kind, Date().timeIntervalSince1970 * 1000))
    if shownLog.count > 50 { shownLog.removeFirst(shownLog.count - 50) }
  }

  func shown(kind: String, since: Double) -> Bool {
    shownLog.contains { $0.kind == kind && $0.at >= since }
  }

  func handleSilent(_ info: [AnyHashable: Any]) {
    let kind = info["kind"] as? String ?? ""
    if kind == "read", let chat = info["chat"] as? String, !chat.isEmpty {
      remove { ($0["chat"] as? String) == chat }
    } else if kind == "call_end" {
      let from = (info["sender"] as? String) ?? (info["from"] as? String) ?? ""
      remove { ($0["kind"] as? String) == "call" && (from.isEmpty || ($0["sender"] as? String) == from || ($0["from"] as? String) == from) }
      DispatchQueue.main.async { self.web?.js("window.__buddyNativeCallEnd&&__buddyNativeCallEnd(\(Bridge.quote(from)))") }
    }
  }

  private func remove(where match: @escaping ([AnyHashable: Any]) -> Bool) {
    UNUserNotificationCenter.current().getDeliveredNotifications { ns in
      let ids = ns.filter { match($0.request.content.userInfo) }.map { $0.request.identifier }
      if !ids.isEmpty { UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: ids) }
    }
  }

  /// Where a tapped notification opens Buddy: the chat, or the incoming call (same addresses as the Android app)
  static func hash(for info: [AnyHashable: Any]) -> String? {
    let kind = info["kind"] as? String ?? ""
    func safe(_ s: String, _ extra: String) -> Bool {
      !s.isEmpty && s.count <= 64 && s.unicodeScalars.allSatisfy { CharacterSet.alphanumerics.contains($0) || extra.unicodeScalars.contains($0) }
    }
    if kind == "call" {
      let from = (info["sender"] as? String) ?? (info["from"] as? String) ?? ""
      let id = (info["call"] as? String) ?? (info["id"] as? String) ?? ""
      if safe(from, "-") && safe(id, "-_") {
        let ts = (info["ts"] as? String) ?? String(Int(Date().timeIntervalSince1970 * 1000))
        let v = info["video"] as? String
        let body = info["body"] as? String ?? ""
        let video = v == "1" || v == "true" || body.contains("فيديو")
        return "#call=\(from)~\(id)~\(safe(ts, "") ? ts : "0")~\(video ? 1 : 0)"
      }
    }
    if let chat = info["chat"] as? String, safe(chat, "-_") { return "#chat=" + chat }
    return nil
  }
}
