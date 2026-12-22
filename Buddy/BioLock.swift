import UIKit
import LocalAuthentication
import Security

/// Face ID / Touch ID for the page's app lock and quick sign-in, with the same answers as the Android app:
///  window.__buddyBio(reqId, ok, code)             code = ok | cancel | lockout | none | error
///  window.__buddyBioSecret(reqId, ok, code, secret) code = ok | cancel | lockout | none | invalidated | empty | error
/// The sign-in is kept in the iPhone's Keychain, readable only after Face ID, and stops working if the faces or
/// fingerprints saved on the phone change (like Android's key invalidation).
enum BioLock {
  private static let service = "om.buddy.chat.biologin"
  private static let account = "session"
  private static let flag = "bio_sealed"

  static func status() -> String {
    let c = LAContext()
    var e: NSError?
    if c.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: &e) { return "ok" }
    if let code = e?.code {
      if code == LAError.biometryLockout.rawValue { return "ok" }
      if code == LAError.biometryNotEnrolled.rawValue || code == LAError.passcodeNotSet.rawValue { return "not_enrolled" }
    }
    return "none"
  }

  private static func code(_ e: Error?) -> String {
    guard let e = e as? LAError else { return "error" }
    switch e.code {
    case .userCancel, .appCancel, .systemCancel, .userFallback: return "cancel"
    case .biometryLockout: return "lockout"
    case .biometryNotAvailable, .biometryNotEnrolled, .passcodeNotSet: return "none"
    default: return "error"
    }
  }

  static func ask(reqId: String, title: String, owner: WebViewController?) {
    let c = LAContext()
    c.localizedFallbackTitle = "استخدم كلمة المرور"
    c.evaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, localizedReason: title.isEmpty ? "تأكيد هويتك" : title) { ok, err in
      let cd = ok ? "ok" : code(err)
      DispatchQueue.main.async {
        owner?.js("window.__buddyBio&&__buddyBio(\(Bridge.quote(reqId)),\(ok),\(Bridge.quote(cd)))")
      }
    }
  }

  static func seal(_ secret: String) -> String {
    guard !secret.isEmpty, secret.count <= 4000, let data = secret.data(using: .utf8) else { return "error:size" }
    let st = status()
    if st != "ok" { return st == "not_enrolled" ? "not_enrolled" : "none" }
    var err: Unmanaged<CFError>?
    guard let ac = SecAccessControlCreateWithFlags(nil, kSecAttrAccessibleWhenPasscodeSetThisDeviceOnly, .biometryCurrentSet, &err) else {
      return "error:access"
    }
    deleteItem()
    let q: [String: Any] = [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: service,
      kSecAttrAccount as String: account,
      kSecValueData as String: data,
      kSecAttrAccessControl as String: ac,
    ]
    let r = SecItemAdd(q as CFDictionary, nil)
    if r == errSecSuccess {
      UserDefaults.standard.set(true, forKey: flag)
      return "ok"
    }
    return "error:\(r)"
  }

  /// yes | no: whether a locked sign-in is kept (an unusable one counts, so the page can explain it)
  static func sealed() -> String { UserDefaults.standard.bool(forKey: flag) ? "yes" : "no" }

  static func clear() {
    deleteItem()
    UserDefaults.standard.removeObject(forKey: flag)
  }

  private static func deleteItem() {
    let q: [String: Any] = [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: account]
    SecItemDelete(q as CFDictionary)
  }

  static func unseal(reqId: String, title: String, owner: WebViewController?) {
    guard UserDefaults.standard.bool(forKey: flag) else { done(owner, reqId, false, "empty", nil); return }
    let ctx = LAContext()
    ctx.localizedFallbackTitle = "استخدم كلمة المرور"
    ctx.localizedReason = title.isEmpty ? "الدخول إلى Buddy" : title
    let q: [String: Any] = [
      kSecClass as String: kSecClassGenericPassword,
      kSecAttrService as String: service,
      kSecAttrAccount as String: account,
      kSecReturnData as String: true,
      kSecMatchLimit as String: kSecMatchLimitOne,
      kSecUseAuthenticationContext as String: ctx,
    ]
    DispatchQueue.global(qos: .userInitiated).async {
      var out: CFTypeRef?
      let r = SecItemCopyMatching(q as CFDictionary, &out)
      var secret: String?
      var cd = "error"
      switch r {
      case errSecSuccess:
        if let d = out as? Data, let s = String(data: d, encoding: .utf8) { secret = s; cd = "ok" }
      case errSecUserCanceled: cd = "cancel"
      case errSecItemNotFound: cd = "invalidated" // the faces or fingerprints on the phone changed since it was saved
      case errSecAuthFailed: cd = "lockout"
      case errSecNotAvailable: cd = "none"
      default: cd = "error"
      }
      DispatchQueue.main.async { done(owner, reqId, secret != nil, cd, secret) }
    }
  }

  private static func done(_ owner: WebViewController?, _ reqId: String, _ ok0: Bool, _ code0: String, _ secret0: String?) {
    // the sign-in goes back only to Buddy's own page
    let ours = owner?.onOurPage ?? false
    let ok = ok0 && ours
    let cd = ok0 && !ours ? "error" : code0
    let secret = ok ? secret0 : nil
    owner?.js("window.__buddyBioSecret&&__buddyBioSecret(\(Bridge.quote(reqId)),\(ok),\(Bridge.quote(cd)),\(secret.map { Bridge.quote($0) } ?? "null"))")
  }
}
