package com.adfreeaccess.app.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdTextMatcherTest {
    private val matcher = AdTextMatcher()

    @Test
    fun exactLabelsInManyLanguages() {
        for (label in listOf(
            "Sponsored", "sponsored", "  SPONSORED  ", "Sponsored.", "Promoted",
            "Sponsorisé", "Sponsorise", "Publicité", "مُموَّل", "ممول", "مموّل",
            "Patrocinado", "Gesponsert", "Реклама", "広告", "광고", "Sponsorlu"
        )) {
            assertTrue(label, matcher.isAdLabelText(label, allowWeak = false))
        }
    }

    @Test
    fun invisibleCharactersAreIgnored() {
        assertTrue(matcher.isAdLabelText("Spon​sored", allowWeak = false))
        assertTrue(matcher.isAdLabelText("‏Sponsored‎", allowWeak = false))
        assertTrue(matcher.isAdLabelText("Sponsored ", allowWeak = false))
    }

    @Test
    fun labelFollowedBySeparator() {
        assertTrue(matcher.isAdLabelText("Sponsored · Shop now", allowWeak = false))
        assertTrue(matcher.isAdLabelText("Ad · nike.com", allowWeak = true))
        assertTrue(matcher.isAdLabelText("Promoted by Nike", allowWeak = false))
    }

    @Test
    fun captionsThatMentionTheWordAreNotAds() {
        assertFalse(matcher.isAdLabelText("This video is sponsored by my mum", allowWeak = true))
        assertFalse(matcher.isAdLabelText("Not sponsored, I just love it", allowWeak = true))
        assertFalse(matcher.isAdLabelText("#ad", allowWeak = true))
        assertFalse(matcher.isAdLabelText("Ad-free with Premium", allowWeak = true))
        assertFalse(matcher.isAdLabelText("Adam", allowWeak = true))
        assertFalse(matcher.isAdLabelText("Ads", allowWeak = true))
        assertFalse(matcher.isAdLabelText("", allowWeak = true))
        assertFalse(matcher.isAdLabelText(null, allowWeak = true))
    }

    @Test
    fun weakLabelsOnlyWhenAllowed() {
        assertTrue(matcher.isAdLabelText("Ad", allowWeak = true))
        assertFalse(matcher.isAdLabelText("Ad", allowWeak = false))
        assertTrue(matcher.isAdLabelText("إعلان", allowWeak = true))
        assertFalse(matcher.isAdLabelText("إعلان", allowWeak = false))
    }

    @Test
    fun descriptionsAreSplitIntoParts() {
        assertTrue(matcher.isAdLabelDescription("Nike, Sponsored, Shop now", allowWeak = false))
        assertTrue(matcher.isAdLabelDescription("Nike\nSponsored", allowWeak = false))
        assertTrue(matcher.isAdLabelDescription("متجر، مُموَّل", allowWeak = false))
        assertFalse(matcher.isAdLabelDescription("I love sponsored content, really", allowWeak = false))
        assertFalse(matcher.isAdLabelDescription("Photo by Sara, 3 likes", allowWeak = true))
    }

    @Test
    fun labelAmongOtherWordsInOneView() {
        // The label is not always the first part.
        assertTrue(matcher.isAdLabelText("Roche Bobois España · Sponsored", allowWeak = false))
        assertTrue(matcher.isAdLabelText("nike · Ad", allowWeak = true))
        assertFalse(matcher.isAdLabelText("nike · Ad", allowWeak = false))
        // A few short lines in one view, as some apps draw a whole ad card.
        assertTrue(matcher.isAdLabelText("Lumon Cristales España SL\nSponsored\nMás información", allowWeak = false))
        assertTrue(
            matcher.isAdLabelText(
                "A very long advertiser headline that goes on and on for more than sixty characters\nSponsored\nVisit site",
                allowWeak = false
            )
        )
        // Long text without a line of its own for the label is a caption, not a label.
        assertFalse(
            matcher.isAdLabelText(
                "A very long caption that goes on and on for more than sixty characters, it was sponsored by nobody",
                allowWeak = true
            )
        )
    }

    @Test
    fun descriptionsWithOtherSeparators() {
        assertTrue(matcher.isAdLabelDescription("Sponsored - Pandora - Discover the new collection - play video", allowWeak = false))
        assertTrue(matcher.isAdLabelDescription("Pandora – Sponsored – 0:20", allowWeak = false))
        assertTrue(matcher.isAdLabelDescription("Reel by superstore. Sponsored. Learn more", allowWeak = false))
        assertTrue(matcher.isAdLabelDescription("Ad: Nike Air, the new shoe", allowWeak = true))
        assertFalse(matcher.isAdLabelDescription("Ad: Nike Air, the new shoe", allowWeak = false))
        // No separator at all, the label comes first.
        assertTrue(matcher.isAdLabelDescription("Sponsored Pandora Discover the new collection", allowWeak = false))
        // Ordinary titles.
        assertFalse(matcher.isAdLabelDescription("My trip to Spain - 12 minutes - Go to channel - 3 days ago - play video", allowWeak = true))
        assertFalse(matcher.isAdLabelDescription("Advertising in the 1960s - 9 minutes - play video", allowWeak = true))
        assertFalse(matcher.isAdLabelDescription("Adding sponsored segments to my videos: a guide", allowWeak = true))
        // Asked twice: the remembered answer is the same.
        assertTrue(matcher.isAdLabelDescription("Pandora – Sponsored – 0:20", allowWeak = false))
        assertFalse(matcher.isAdLabelDescription("Ad: Nike Air, the new shoe", allowWeak = false))
        assertTrue(matcher.isAdLabelDescription("Ad: Nike Air, the new shoe", allowWeak = true))
    }

    @Test
    fun shortAdWordsNeedTheirCapitalLetter() {
        // Instagram Reels and YouTube print "Ad". A person typing "ad" in a comment is not an ad.
        assertTrue(matcher.isAdLabelText("Ad", allowWeak = true))
        assertTrue(matcher.isAdLabelText("AD", allowWeak = true))
        assertFalse(matcher.isAdLabelText("ad", allowWeak = true))
        assertFalse(matcher.isAdLabelText("pub", allowWeak = true))
        assertTrue(matcher.isAdLabelText("Pub", allowWeak = true))
        assertFalse(matcher.isAdLabelDescription("lol, ad, again", allowWeak = true))
        // Strong words are unmistakable in any case.
        assertTrue(matcher.isAdLabelText("sponsored", allowWeak = false))
        // Languages without capital letters are not affected.
        assertTrue(matcher.isAdLabelText("إعلان", allowWeak = true))
        assertTrue(matcher.isAdLabelText("广告", allowWeak = true))
    }

    @Test
    fun paidPartnershipIsOptional() {
        assertFalse(matcher.isAdLabelText("Paid partnership with nike", allowWeak = false))
        val withPaid = AdTextMatcher(includePaidPartnership = true)
        assertTrue(withPaid.isAdLabelText("Paid partnership with nike", allowWeak = false))
        assertTrue(withPaid.isAdLabelText("Partenariat rémunéré avec nike", allowWeak = false))
    }

    @Test
    fun customWords() {
        val custom = AdTextMatcher(customWords = listOf("Gesponsorde post", " Reklamë "))
        assertTrue(custom.isAdLabelText("Gesponsorde Post", allowWeak = false))
        assertTrue(custom.isAdLabelText("reklamë", allowWeak = false))
        assertFalse(matcher.isAdLabelText("Reklamë", allowWeak = false))
    }

    @Test
    fun skipAdButtons() {
        assertTrue(matcher.isSkipAdButton("com.google.android.youtube:id/skip_ad_button", null, null))
        assertTrue(matcher.isSkipAdButton(null, "Skip ad", null))
        assertTrue(matcher.isSkipAdButton(null, null, "Skip ads"))
        assertTrue(matcher.isSkipAdButton(null, "Ignorer l'annonce", null))
        assertTrue(matcher.isSkipAdButton(null, "تخطي الإعلان", null))
        assertTrue(matcher.isSkipAdButton("com.google.android.youtube:id/skip_button", "Skip", null))
        assertFalse(matcher.isSkipAdButton(null, "Skip", null))
        assertFalse(matcher.isSkipAdButton("com.google.android.youtube:id/subscribe", "Subscribe", null))
    }

    @Test
    fun skipCountdownIsNotPressed() {
        assertTrue(matcher.isSkipCountdown("Skip ad in 5"))
        assertTrue(matcher.isSkipCountdown("Skip in 3s"))
        assertFalse(matcher.isSkipCountdown("Skip ad"))
        assertFalse(matcher.isSkipCountdown("Skip 2 ads"))
        assertFalse(matcher.isSkipAdButton(null, "Skip ad in 5", null))
        assertTrue(matcher.isSkipAdButton(null, "Skip ads", null))
        assertTrue(matcher.isSkipAdButton("com.google.android.youtube:id/skipad_button", null, null))
        assertTrue(matcher.isSkipAdButton("com.google.android.youtube:id/modern_skip_ad_text", "Skip", null))
    }

    @Test
    fun plainSkip() {
        assertTrue(matcher.isPlainSkip("Skip", null))
        assertTrue(matcher.isPlainSkip(null, "تخطي"))
        assertFalse(matcher.isPlainSkip("Skip intro", null))
    }

    @Test
    fun playerAdBadges() {
        for (badge in listOf(
            "Ad · 0:15", "Ad 1 of 2 · 0:07", "Sponsored · 1 of 2", "Sponsored · 0:30", "Ad 0:12",
            "Annonce · 0:15", "Annonce 1 sur 2 · 0:05", "إعلان · ٠:١٥", "إعلان · 0:15", "Anuncio · 0:09"
        )) {
            assertTrue(badge, matcher.isPlayerAdBadge(badge))
            assertTrue(badge, matcher.isVideoAdMarker(null, badge, null))
        }
        for (other in listOf("Ad · nike.com", "Sponsored", "0:15 / 3:45", "Video · 10:32", "Adam · 0:15", "12:30")) {
            assertFalse(other, matcher.isPlayerAdBadge(other))
        }
    }

    @Test
    fun videoAdNotices() {
        assertTrue(matcher.isVideoAdMarker(null, "Video will play after ad", null))
        assertTrue(matcher.isVideoAdMarker(null, "La vidéo sera lue après l’annonce", null))
        assertTrue(matcher.isVideoAdMarker(null, null, "سيتم تشغيل الفيديو بعد الإعلان"))
        assertTrue(matcher.isVideoAdMarker(null, "Skip ad in 4", null))
        assertFalse(matcher.isVideoAdMarker(null, "Video will play in HD", null))
        assertFalse(matcher.isVideoAdMarker(null, "Subscribe", null))
    }

    @Test
    fun adMarkerIds() {
        assertTrue(matcher.isAdMarkerId("com.google.android.youtube:id/ad_progress_text"))
        assertTrue(matcher.isAdMarkerId("com.google.android.youtube:id/skip_ad_button"))
        assertTrue(matcher.isAdMarkerId("com.google.android.youtube:id/ad_countdown"))
        assertTrue(matcher.isAdMarkerId("com.google.android.youtube:id/player_learn_more_button"))
        // "download" and "thread" contain the letters "ad" but are not ads.
        assertFalse(matcher.isAdMarkerId("com.google.android.youtube:id/download_button_text"))
        assertFalse(matcher.isAdMarkerId("com.google.android.youtube:id/thread_title"))
        assertFalse(matcher.isAdMarkerId("com.google.android.youtube:id/player_view"))
        assertFalse(matcher.isAdMarkerId(null))
    }

    @Test
    fun idTokens() {
        assertTrue(AdTextMatcher.hasIdToken("com.google.android.youtube:id/reel_player_page_container", "reel"))
        assertTrue(AdTextMatcher.hasIdToken("com.google.android.youtube:id/watch_player", "player"))
        assertFalse(AdTextMatcher.hasIdToken("com.google.android.youtube:id/players_list", "player"))
    }

    @Test
    fun premiumPopups() {
        assertTrue(matcher.isPremiumPromo("Try YouTube Premium free for 1 month"))
        assertTrue(matcher.isPremiumPromo("Get YouTube Premium"))
        assertTrue(matcher.isPremiumPromo("Essayer YouTube Premium"))
        assertFalse(matcher.isPremiumPromo("My premium cat food review"))
        assertTrue(matcher.isPromoDismiss("No thanks", null))
        assertTrue(matcher.isPromoDismiss("NO THANKS", null))
        assertTrue(matcher.isPromoDismiss(null, "Not now"))
        assertTrue(matcher.isPromoDismiss("Non merci", null))
        assertTrue(matcher.isPromoDismiss("لا، شكرًا", null))
        assertFalse(matcher.isPromoDismiss("Close", null))
        assertFalse(matcher.isPromoDismiss("Subscribe", null))
    }
}
