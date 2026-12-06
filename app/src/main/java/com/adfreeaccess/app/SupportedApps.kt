package com.adfreeaccess.app

/** A social media app whose ads can be removed. */
data class SupportedApp(
    val id: String,
    val name: String,
    val packages: List<String>
)

object SupportedApps {
    val ALL: List<SupportedApp> = listOf(
        SupportedApp("instagram", "Instagram", listOf("com.instagram.android", "com.instagram.lite")),
        SupportedApp("facebook", "Facebook", listOf("com.facebook.katana", "com.facebook.lite")),
        SupportedApp(
            "tiktok", "TikTok",
            listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go")
        ),
        SupportedApp(
            "youtube", "YouTube",
            listOf("com.google.android.youtube", "com.google.android.apps.youtube.music")
        ),
        SupportedApp("threads", "Threads", listOf("com.instagram.barcelona")),
        SupportedApp("x", "X (Twitter)", listOf("com.twitter.android")),
        SupportedApp("snapchat", "Snapchat", listOf("com.snapchat.android")),
        SupportedApp("reddit", "Reddit", listOf("com.reddit.frontpage")),
        SupportedApp("linkedin", "LinkedIn", listOf("com.linkedin.android")),
        SupportedApp("pinterest", "Pinterest", listOf("com.pinterest"))
    )

    val ALL_PACKAGES: Set<String> = ALL.flatMap { it.packages }.toSet()

    /** Apps that label ads with short words such as "Ad" (Instagram does so in Reels). */
    val WEAK_LABEL_PACKAGES: Set<String> = setOf(
        "com.google.android.youtube", "com.google.android.apps.youtube.music", "com.twitter.android",
        "com.zhiliaoapp.musically", "com.ss.android.ugc.trill", "com.zhiliaoapp.musically.go",
        "com.snapchat.android", "com.instagram.android", "com.instagram.lite", "com.instagram.barcelona"
    )

    /** Apps with video ads that have a "Skip ad" button. */
    val VIDEO_AD_PACKAGES: Set<String> = setOf(
        "com.google.android.youtube", "com.google.android.apps.youtube.music"
    )
}
