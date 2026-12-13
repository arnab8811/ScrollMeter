# ScrollMeter (Android starter project)

ScrollMeter is a local-first Android app for tracking foreground usage of:
- Facebook (`com.facebook.katana`)
- Facebook Lite (`com.facebook.lite`)
- Instagram (`com.instagram.android`)
- YouTube (`com.google.android.youtube`)

It includes Today / 7-day / 30-day usage views and an Accessibility Service that counts Android `TYPE_VIEW_SCROLLED` events from those four packages.

## Important accuracy note
The scroll counter counts accessibility scroll events, **not unique posts, Reels, Shorts, or videos viewed**. A single long feed movement can generate an event, while some gestures/screens may not emit one. It therefore should be labelled “scroll events”, not “number of reels watched”. This starter deliberately does not claim exact reel counts.

## Build
1. Open this folder in Android Studio (Giraffe or newer; AGP 8.7.3).
2. Allow Gradle sync to finish (JDK 17).
3. Build > Build Bundle(s) / APK(s) > Build APK(s).
4. Install the generated debug APK on your Android phone.

## Enable tracking
1. Open ScrollMeter.
2. Tap **Grant usage access** and enable ScrollMeter.
3. Tap **Enable scroll tracking** and enable ScrollMeter under Accessibility > Downloaded apps / Installed services.
4. Return to ScrollMeter and tap Refresh.

## Privacy
- No network permission is declared.
- No server or account is used.
- Usage data and daily scroll-event aggregates remain in app-private local storage.
- The Accessibility Service does not request window-content retrieval and does not read text.

## Known MVP limitations
- App usage is sourced from Android UsageStatsManager; device vendors may report slightly different totals.
- Scroll-event totals are coarse estimates and may miss gestures.
- The current dashboard aggregates daily scroll events across the selected period; it does not yet show a day-by-day chart or export.
- If you uninstall the app or clear its data, locally stored scroll aggregates are removed.
