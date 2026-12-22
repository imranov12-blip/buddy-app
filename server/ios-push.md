# Server change needed for iPhone notifications (Buddy push edge function, fcm.ts)

The iPhone app registers exactly like the Android app (endpoint https://native.buddy.invalid/fcm3/<Firebase token>),
so nothing changes in the database or in index.ts. But Firebase only shows a notification on an iPhone that is closed
when the message carries an "apns" part; today sendFcm sends data only (Android shows it itself).
Android phones ignore the "apns" part, so it can be added to every message.

Replace the body of the fetch in sendFcm with:

```ts
  const k = data.kind || "message";
  const silentKinds = ["read", "call_end", "diag"];
  const apns = silentKinds.includes(k)
    ? { headers: { "apns-push-type": "background", "apns-priority": "5" }, payload: { aps: { "content-available": 1 } } }
    : {
        headers: { "apns-push-type": "alert", "apns-priority": "10", ...(urgent ? { "apns-expiration": String(Math.floor(Date.now() / 1000) + 120) } : {}) },
        payload: { aps: {
          alert: { title: data.title || "Buddy", body: data.body || "" },
          ...(data.silent === "true" ? {} : { sound: "default" }),
          ...(data.chat ? { "thread-id": data.chat } : {}),
          ...(k === "call" ? { "interruption-level": "time-sensitive" } : {}),
        } },
      };
  return fetch(`https://fcm.googleapis.com/v1/projects/${s.project_id}/messages:send`, {
    method: "POST",
    headers: { Authorization: "Bearer " + await accessToken(), "Content-Type": "application/json" },
    body: JSON.stringify({ validate_only: validateOnly, message: { token, data, apns,
      android: { priority: data.kind === "read" ? "NORMAL" : "HIGH", ttl: urgent ? "120s" : data.kind === "read" ? "86400s" : "3600s" } } }),
  });
```

Also needed once, in the Firebase console of project buddy87 (Imran's account): add an iOS app with bundle id om.buddy.chat
(gives GoogleService-Info.plist, which goes in Buddy/ on the ios-native branch) and upload an APNs key (.p8) from the
Apple Developer account under Project settings > Cloud Messaging.
