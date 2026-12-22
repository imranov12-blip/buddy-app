# Buddy for iPhone (native app)

A Swift app that shows the live Buddy site (https://imranov12-blip.github.io/buddy-app/) full screen and connects it
to the iPhone, the same way the Android app (branch android-native) does. The web app itself needs no change:
`Buddy/Web/buddy-ios.js` gives the page the same `window.BuddyAndroid` bridge, and `Buddy/Web/buddy-native.js`
is a copy of the Android app's script (keep it in step with android-native's app/src/main/assets/buddy-native.js).

What it does now: full screen with the notch handled by the page, camera and microphone for calls, photo/file pickers,
videos play with sound without an extra tap, saving photos/videos to Photos and other files to Files, share sheet,
Face ID for the app lock and quick sign-in (Keychain), links to WhatsApp/Telegram/other sites open outside,
a "no connection" screen with retry, notifications through Firebase (once set up, see below), tapping a notification
opens the chat or the call.

Not yet: a phone-style call screen when Buddy is closed (needs CallKit + VoIP push, a later step), screen sharing,
contact picker, Share-to-Buddy from other apps.

## Build
GitHub Actions (.github/workflows/ios.yml) on every push to ios-native: `xcodegen generate`, a simulator build with no
signing, a screenshot of the app in the iPhone simulator, logs. Results go to branch ios-build (build.log, shot.png, sim.log).

## TestFlight (needs the paid Apple Developer Program, 99 USD a year)
1. Apple Developer account (individual), with two-factor sign-in on the Apple ID.
2. App Store Connect: create the app "Buddy" with bundle id om.buddy.chat (the bundle id can be registered first under
   Certificates, Identifiers & Profiles, with Push Notifications ticked).
3. App Store Connect > Users and Access > Integrations > App Store Connect API: create a key with the Admin role.
   Download the .p8 once; note Key ID and Issuer ID. Team ID is under Membership.
4. GitHub repo > Settings > Secrets and variables > Actions: APPLE_TEAM_ID, ASC_KEY_ID, ASC_ISSUER_ID,
   ASC_KEY_P8_BASE64 (the .p8 file in base64).
5. Actions > ios-build > Run workflow on ios-native with "testflight" ticked. Signing is automatic (cloud-managed).
6. TestFlight: add testers. Internal testers (people added to the team in App Store Connect) get it at once;
   external testers (by email or public link, up to 10,000) after Apple's beta review of the first build.

## Notifications
Firebase project buddy87: add iOS app om.buddy.chat, put GoogleService-Info.plist in Buddy/, upload the APNs key
(.p8, Keys > Apple Push Notifications service) under Cloud Messaging. Server change: server/ios-push.md.

## App icon
Assets.xcassets/AppIcon.appiconset/icon-1024.png is icon-512.png from the site, enlarged. A 1024x1024 original would be sharper.
