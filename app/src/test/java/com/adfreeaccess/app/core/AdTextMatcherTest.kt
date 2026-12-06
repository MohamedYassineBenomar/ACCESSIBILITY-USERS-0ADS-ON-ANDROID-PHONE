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
}
