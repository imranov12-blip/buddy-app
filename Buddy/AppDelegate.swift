import UIKit
import UserNotifications
import FirebaseCore
import FirebaseMessaging

/// Buddy for iPhone: opens the live Buddy site in a full-screen web view and connects it to the phone
/// (notifications through Firebase, Face ID, saving to Photos, sharing).
@main
final class AppDelegate: UIResponder, UIApplicationDelegate, UNUserNotificationCenterDelegate, MessagingDelegate {
  var window: UIWindow?
  private var main: WebViewController?

  func application(_ application: UIApplication,
                   didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil) -> Bool {
    // Firebase runs only when GoogleService-Info.plist (from Buddy's Firebase project) is in the app
    if Bundle.main.path(forResource: "GoogleService-Info", ofType: "plist") != nil {
      FirebaseApp.configure()
      Messaging.messaging().delegate = self
      Push.shared.firebase = true
    } else {
      Push.shared.lastError = "Firebase is not set up in this build (GoogleService-Info.plist missing)"
    }
    UNUserNotificationCenter.current().delegate = self

    let vc = WebViewController()
    if let info = launchOptions?[.remoteNotification] as? [AnyHashable: Any] { vc.pendingHash = Push.hash(for: info) }
    Push.shared.web = vc
    main = vc
    let w = UIWindow(frame: UIScreen.main.bounds)
    w.rootViewController = vc
    w.makeKeyAndVisible()
    window = w
    Push.shared.refresh()
    return true
  }

  func applicationDidBecomeActive(_ application: UIApplication) {
    Push.shared.refresh()
    if #available(iOS 16.0, *) {
      UNUserNotificationCenter.current().setBadgeCount(0)
    } else {
      application.applicationIconBadgeNumber = 0
    }
  }

  // ---------- Apple push address -> Firebase address ----------
  func application(_ application: UIApplication, didRegisterForRemoteNotificationsWithDeviceToken deviceToken: Data) {
    guard Push.shared.firebase else { return }
    Messaging.messaging().apnsToken = deviceToken
    Push.shared.retry()
  }

  func application(_ application: UIApplication, didFailToRegisterForRemoteNotificationsWithError error: Error) {
    Push.shared.lastError = "APNs: " + error.localizedDescription
  }

  func messaging(_ messaging: Messaging, didReceiveRegistrationToken fcmToken: String?) {
    Push.shared.setToken(fcmToken)
  }

  // silent messages: "read" (the chat was read on another device) and "call_end" (the caller hung up)
  func application(_ application: UIApplication, didReceiveRemoteNotification userInfo: [AnyHashable: Any],
                   fetchCompletionHandler completionHandler: @escaping (UIBackgroundFetchResult) -> Void) {
    Push.shared.handleSilent(userInfo)
    completionHandler(.newData)
  }

  // ---------- notifications while Buddy is open, and taps on them ----------
  func userNotificationCenter(_ center: UNUserNotificationCenter, willPresent notification: UNNotification,
                              withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void) {
    let info = notification.request.content.userInfo
    Push.shared.markShown(info)
    let remote = notification.request.trigger is UNPushNotificationTrigger
    let kind = info["kind"] as? String ?? ""
    // the open page shows new messages itself; the app's own notifications (Ping) and the test notification still show
    if !remote || kind == "test" {
      completionHandler([.banner, .list, .sound])
    } else {
      completionHandler([])
    }
  }

  func userNotificationCenter(_ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
                              withCompletionHandler completionHandler: @escaping () -> Void) {
    if let h = Push.hash(for: response.notification.request.content.userInfo) { main?.openHash(h) }
    completionHandler()
  }
}
