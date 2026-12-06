# AdFree Access

**Scroll social media and watch YouTube without ads.** AdFree Access is a small Android app for people who
find phones and social media hard to use: people with motor, visual, cognitive or attention difficulties,
older people, and anyone who uses TalkBack or Switch Access. Ads in feeds jump around, look like real posts
and are easy to tap by mistake; video ads are loud and need a quick tap on a small "Skip ad" button.
AdFree Access removes every ad by itself, without asking, so everyone gets the same calm feed.

## Download

**[⬇ Download AdFreeAccess-1.2.0.apk](https://github.com/MohamedYassineBenomar/ACCESSIBILITY-USERS-0ADS-ON-ANDROID-PHONE/raw/ccr-e0cd5934-asrbsy/release/AdFreeAccess-1.2.0.apk)**
(121 KB, Android 8.0 or newer). Open the link on your phone, then open the downloaded file and tap **Install**
(or **Update** over an older version). You may need to allow "Install unknown apps" for your browser.
Step-by-step help and what is new: [release/README.md](release/README.md).

## Screenshots

| Settings | Feed ad: covered at once, then skipped to the next post | Reels / Shorts ad: covered, then passed to the next video |
|---|---|---|
| <img src="docs/settings.png" width="200"> | <img src="docs/skip-mode.png" width="380"> | <img src="docs/short-videos.png" width="380"> |

YouTube video ad: hidden and muted, then "Skip" is pressed.

<img src="docs/youtube-video-ad.png" width="560">

## What it does

* Finds posts labelled **Sponsored**, **Ad**, **Promoted**, **Sponsorisé**, **مُموَّل**, **Publicidad**,
  **Gesponsert** and the same label in more than 30 languages.
* **Every ad is removed by itself, without asking**: a grey "Ad removed" box covers it the moment it
  appears, and the box moves with the feed.
* **Skip mode** (default): once the ad reaches the upper half of the screen, the feed scrolls past it and
  stops neatly at the next real post. Small ads stay covered until they reach the top.
* **Reels, Shorts and TikTok-style short videos**: a video marked "Ad" or "Sponsored" is covered and passed
  with one quick flick to the next video. Story ads are swiped away.
* **Cover mode**: the boxes only cover the ads and nothing moves by itself (better for people who are
  sensitive to motion). Tapping or swiping up on a box skips the ad.
* **YouTube**:
  * **video ads** in the player are hidden behind a grey box and their **sound is turned off** until they
    end (the sound comes back on by itself, and sound you turned off yourself stays off);
  * **Skip** is pressed the moment it appears (the screen is checked 4 times a second during an ad), in
    two different ways if the first one does not end the ad;
  * **Shorts ads** are flicked away to the next Short; **sponsored videos** in the feed and under the
    player are covered and skipped;
  * **YouTube Premium pop-ups** are closed with their own "No thanks" / "Not now" button.
* Works with **Instagram, Facebook, TikTok, YouTube, Threads, X (Twitter), Snapchat, Reddit, LinkedIn and
  Pinterest**. Each app can be switched on or off.
* **TalkBack friendly**: with TalkBack on, the app uses the same "scroll forward" action as TalkBack itself
  and says "Ad skipped".
* Two **practice screens** inside the app (a feed with a pretend YouTube video ad, and short videos like
  Reels) show ad removal working before you open a real app.
* **Tells you when it is working, and when it is not**: a short "✓ AdFree Access is removing ads here"
  message when you open a chosen app, and a clear "Stopped by your phone" warning with a one-tap fix when
  the phone has shut it down to save battery.
* **Problem report**: if an ad gets through, the app can record for 3 minutes how the screen of your chosen
  apps is built, so the ad can be recognised in the next version. You decide whether to share it.
* A **quick settings tile** to pause or resume with one tap.
* Optional: remove "Paid partnership" posts, vibrate on each removed ad, add your own ad words.

## Made to be easy

* Big text (follows the phone's text size, plus an "Extra large text" switch), big buttons
  (at least 64 dp tall), high-contrast colours in light and dark mode.
* Plain words and numbered steps for the one-time setup.
* English, French and Arabic (with right-to-left layout).

## Privacy

* **No internet permission.** The app cannot send anything anywhere.
* It only receives screen information from the apps you switch on, only to find ad labels.
* Nothing is stored except your settings, the ad counter and whether it turned the sound off for an ad.
* The optional **problem report** is made only when you tap "Start recording". For 3 minutes it lists the
  parts of the screen of your chosen apps (names, positions, words cut to 32 characters; never what you
  type). It is kept in memory, written to a file only when you tap "Share the report", and goes only to
  the app you pick in Android's share menu.

## How to turn it on (one time)

1. Open **AdFree Access** and tap **Turn on ad removal**. Android's Accessibility settings open directly.
2. Tap **AdFree Access** in the list (it may be under "Downloaded apps" or "Installed apps").
3. Turn the switch on and tap **Allow**.

On Android 13 and newer, apps installed from outside the Play Store must be allowed first. If the switch is
grey or you see "Restricted setting": open **App info** (there is a button in the app), tap the **⋮** menu at
the top right, choose **Allow restricted settings**, then try step 2 again.

### Keep it running

Many phones (Xiaomi, Redmi, POCO, Huawei, Honor, Oppo, Realme, Vivo, OnePlus and others) stop background
apps to save battery, and ad removal stops with them. After the setup the app shows a **Keep ad removal
running** button: tap it and choose **Allow**. On those phones, also tap **Open app info** and switch on
**Autostart**. If the app ever says **Stopped by your phone**, tap **Start it again** and switch
"AdFree Access" off, then on.

## How it works

AdFree Access is an Android
[accessibility service](https://developer.android.com/guide/topics/ui/accessibility/service). Social media
apps describe their screen to accessibility services (that is how TalkBack can read them aloud). When the
screen changes, AdFree Access reads that description, looks for an ad label, and then:

* finds the list the ad is in and the rows that make up the ad (some apps build one post from several
  rows; the ad runs until the next post's header),
* covers the ad at once with an overlay, which follows the list's scroll events,
* in skip mode, waits until the ad moves into the upper part of the screen, then drags the list up so the
  next real post is at the top, holding the finger still at the end so the list stops exactly there (the
  overlay lets that finger through, so the ad stays covered while it moves away).

A list that shows one full-screen video per page (Reels, Shorts, TikTok) is recognised by its shape: every
row is as tall as the list. There the ad is passed with a quick flick, like a finger would do.

For YouTube video ads it looks for the signs a player shows only during an ad ("Sponsored" or "Ad" drawn
over the video, "Ad · 0:15", "Visit advertiser", "Video will play after ad", a "Skip" button or countdown,
ad-only view ids). The player is found by the names of its views or, without names, by its shape (as wide
as the screen, at the top). The app covers it, mutes the media sound and presses "Skip" as soon as it is
enabled: first with the accessibility click action, then with a tap if the ad is still there.

To save battery the screen is read less often while nothing but a playing video changes, and at once
again when you scroll or a new screen opens.

Safety limits: it never acts outside the chosen apps, waits when you scroll back up, stops after too many
skips in a row, and never treats a caption that merely mentions "sponsored" as an ad (labels must match
exactly).

The ad-label matching (`core/AdTextMatcher.kt`) and the scroll planning (`core/FeedPlanner.kt`) are plain
Kotlin with unit tests.

## Build it yourself

Requirements: JDK 17+ and the Android SDK (platform 36).

```bash
./gradlew testReleaseUnitTest assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

Without a signing key the release APK is signed with the debug key. To sign with your own key, create
`keystore.properties` in the project folder (it is git-ignored):

```properties
storeFile=/path/to/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

GitHub Actions (`.github/workflows/build-apk.yml`) builds and tests every push and attaches the APK to a
release for tags starting with `v`. To sign those builds with your own key, add the repository secrets
`SIGNING_KEYSTORE_BASE64` (the keystore file, base64 encoded), `SIGNING_STORE_PASSWORD`,
`SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`.

## Limits

This is not a network ad blocker. A browser extension stops ads from being downloaded; an Android app is
not allowed to do that inside YouTube or Instagram. AdFree Access works on the screen instead: it hides
each ad the moment the app shows it and moves on. So:

* A YouTube video ad cannot be skipped before YouTube offers "Skip", and an unskippable one cannot be
  shortened: it stays hidden and silent until it ends.
* An ad may be visible for a fraction of a second before it is covered.
* Social media apps change their screens often and do not label every ad the same way. If an ad gets
  through, use **An ad was not removed?** in the app to make a report, or add the word your app shows on
  ads under **Other ad words**.
* In lists that do not report how far they scrolled, the boxes follow the feed a moment behind while you
  scroll fast.
* The real apps cannot be run in the project's test environment; the automatic tests use the practice
  screens and the unit tests.
