# Buddy native Android (test branch)

This branch holds the native Android version of Buddy. It is separate from the live web app on `main`,
and pushing here does not change the website. GitHub Actions builds it on each push and puts the unsigned
APK on the `android-build` branch; it is then signed with Buddy's own key outside GitHub.

- The app shows the same Buddy web app in its own WebView (not Chrome).
- Native: incoming-call screen over the lock screen, pop-up notifications, saving photos and videos to the gallery,
  keeping the microphone on during a call in the background.
- Package om.buddy.chat (replaces the Chrome-based Buddy 1.3 when installed over it; same signing key).
- Closed-app notifications need Firebase: add `app/google-services.json` from Buddy's Firebase project (Android app om.buddy.chat).
