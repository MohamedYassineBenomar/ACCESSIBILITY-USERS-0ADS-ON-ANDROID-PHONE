# AdFree Access

**Scroll social media and watch YouTube without ads.** AdFree Access is a small Android app for people who
find phones and social media hard to use: people with motor, visual, cognitive or attention difficulties,
older people, and anyone who uses TalkBack or Switch Access. Ads in feeds jump around, look like real posts
and are easy to tap by mistake; video ads are loud and need a quick tap on a small "Skip ad" button.
AdFree Access removes every ad by itself, without asking, so everyone gets the same calm feed.

## Download

**[⬇ Download AdFreeAccess-1.1.0.apk](https://github.com/MohamedYassineBenomar/ACCESSIBILITY-USERS-0ADS-ON-ANDROID-PHONE/raw/ccr-e0cd5934-asrbsy/release/AdFreeAccess-1.1.0.apk)**
(100 KB, Android 8.0 or newer). Open the link on your phone, then open the downloaded file and tap **Install**
(or **Update** over version 1.0.0). You may need to allow "Install unknown apps" for your browser.
Step-by-step help and what is new: [release/README.md](release/README.md).

## Screenshots

| Settings | Feed ad: covered at once, then skipped to the next post | YouTube video ad: hidden and muted, then "Skip ad" is pressed |
|---|---|---|
| <img src="docs/settings.png" width="220"> | <img src="docs/skip-mode.png" width="300"> | <img src="docs/youtube-video-ad.png" width="440"> |

## What it does

* Finds posts labelled **Sponsored**, **Ad**, **Promoted**, **Sponsorisé**, **مُموَّل**, **Publicidad**,
  **Gesponsert** and the same label in more than 30 languages.
* **Every ad is removed by itself, without asking**: a grey "Ad removed" box covers it the moment it
  appears, and the box moves with the feed.
* **Skip mode** (default): once the ad reaches the upper half of the screen, the feed scrolls past it and
  stops neatly at the next real post. Works in feeds, Reels/Shorts/TikTok-style full-screen videos and
  stories. Small ads stay covered until they reach the top.
* **Cover mode**: the boxes only cover the ads and nothing moves by itself (better for people who are
  sensitive to motion). Tapping or swiping up on a box skips the ad.
* **YouTube** (the focus of version 1.1.0):
  * **video ads** in the player are hidden behind a grey box and their **sound is turned off** until they
    end (the sound comes back on by itself, and sound you turned off yourself stays off);
  * **Skip ad** is pressed the moment it appears (the screen is checked 4 times a second during an ad);
  * **Shorts ads** are flicked away to the next Short; **sponsored videos** in the feed are covered and
    skipped;
  * **YouTube Premium pop-ups** are closed with their own "No thanks" / "Not now" button.
* Works with **Instagram, Facebook, TikTok, YouTube, Threads, X (Twitter), Snapchat, Reddit, LinkedIn and
  Pinterest**. Each app can be switched on or off.
* **TalkBack friendly**: with TalkBack on, the app uses the same "scroll forward" action as TalkBack itself
  and says "Ad skipped".
* A **practice feed** inside the app, with a pretend YouTube video ad, shows ad removal working before you
  open a real app.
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

## How to turn it on (one time)

1. Open **AdFree Access** and tap **Turn on ad removal**. Android's Accessibility settings open directly.
2. Tap **AdFree Access** in the list (it may be under "Downloaded apps" or "Installed apps").
3. Turn the switch on and tap **Allow**.

On Android 13 and newer, apps installed from outside the Play Store must be allowed first. If the switch is
grey or you see "Restricted setting": open **App info** (there is a button in the app), tap the **⋮** menu at
the top right, choose **Allow restricted settings**, then try step 2 again.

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

For YouTube video ads it looks for the signs a player shows only during an ad ("Ad · 0:15",
"Sponsored · 1 of 2", "Video will play after ad", a "Skip ad" countdown, ad-only view ids), covers the
player, mutes the media sound and presses "Skip ad" with the accessibility click action as soon as it is
enabled.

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

Social media apps change their screens often and do not label every ad the same way. If ads in your
language are not removed, add the word your app shows on ads under **Other ad words**. An unskippable
YouTube ad cannot be shortened: it stays hidden and silent until it ends. In lists that do not report how
far they scrolled, the boxes follow the feed a moment behind while you scroll fast.
