# AdFree Access

**Scroll social media without ads.** AdFree Access is a small Android app for people who find phones and
social media hard to use: people with motor, visual, cognitive or attention difficulties, older people,
and anyone who uses TalkBack or Switch Access. Ads in feeds jump around, look like real posts and are easy
to tap by mistake. AdFree Access removes them while you scroll, so everyone gets the same calm feed.

## Download

**[⬇ Download AdFreeAccess-1.0.0.apk](https://github.com/MohamedYassineBenomar/ACCESSIBILITY-USERS-0ADS-ON-ANDROID-PHONE/raw/ccr-e0cd5934-asrbsy/release/AdFreeAccess-1.0.0.apk)**
(92 KB, Android 8.0 or newer). Open the link on your phone, then open the downloaded file and tap **Install**.
You may need to allow "Install unknown apps" for your browser. Step-by-step help: [release/README.md](release/README.md).

## Screenshots

| Settings | Skip mode: the ad is skipped and the feed stops at the next post | Cover mode: the ad is hidden, tap to skip |
|---|---|---|
| <img src="docs/settings.png" width="220"> | <img src="docs/skip-mode.png" width="420"> | <img src="docs/cover-mode.png" width="420"> |

## What it does

* Finds posts labelled **Sponsored**, **Ad**, **Promoted**, **Sponsorisé**, **مُموَّل**, **Publicidad**,
  **Gesponsert** and the same label in more than 30 languages.
* **Skip mode** (default): the feed scrolls past the ad for you and stops neatly at the next real post.
  Works in feeds, Reels/Shorts/TikTok-style full-screen videos and stories.
* **Cover mode**: a grey "Ad hidden" box covers each ad instead and nothing moves by itself
  (better for people who are sensitive to motion). Tap the box to skip the ad.
* Presses **Skip ad** on YouTube video ads automatically.
* Works with **Instagram, Facebook, TikTok, YouTube, Threads, X (Twitter), Snapchat, Reddit, LinkedIn and
  Pinterest**. Each app can be switched on or off.
* **TalkBack friendly**: with TalkBack on, the app uses the same "scroll forward" action as TalkBack itself
  and says "Ad skipped".
* A **practice feed** inside the app shows ad removal working before you open a real app.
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
* Nothing is stored except your settings and the ad counter.

## How to turn it on (one time)

1. Open **AdFree Access** and tap **Turn on ad removal**, then **Continue**.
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
* waits until the ad moves into the upper part of the screen,
* drags the list up so the next real post is at the top, holding the finger still at the end so the list
  stops exactly there; or covers the ad with an overlay in cover mode.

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
language are not removed, add the word your app shows on ads under **Other ad words**. Cover mode boxes
follow the feed a moment behind while you scroll fast.
