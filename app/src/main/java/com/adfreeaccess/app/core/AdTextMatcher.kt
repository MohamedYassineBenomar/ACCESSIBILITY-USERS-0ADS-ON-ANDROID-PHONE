package com.adfreeaccess.app.core

import java.text.Normalizer
import java.util.Locale

/**
 * Decides whether a piece of on-screen text is an ad label such as "Sponsored".
 *
 * Pure Kotlin (no Android classes) so it can be unit tested on the JVM.
 */
class AdTextMatcher(
    includePaidPartnership: Boolean = false,
    customWords: Collection<String> = emptyList()
) {
    private val strong: Set<String> =
        (AdLabels.STRONG + customWords).map(::normalize).filter { it.isNotEmpty() }.toSet()
    private val weak: Set<String> = AdLabels.WEAK.map(::normalize).toSet()
    private val prefixes: List<String> =
        (AdLabels.PREFIXES + if (includePaidPartnership) AdLabels.PAID_PARTNERSHIP else emptyList())
            .map(::normalize)
    private val skipAdPrefixes: List<String> = AdLabels.SKIP_AD_PREFIXES.map(::normalize)
    private val skipWords: Set<String> = AdLabels.SKIP_WORDS.map(::normalize).toSet()
    private val videoNotices: List<String> = AdLabels.VIDEO_AD_NOTICES.map(::normalize)
    private val premiumPromos: List<String> = AdLabels.PREMIUM_PROMOS.map(::normalize)
    private val promoDismiss: Set<String> = AdLabels.PROMO_DISMISS.map(::normalize).toSet()
    private val countSuffix: Regex = Regex(
        "\\s*\\(?\\p{Nd}+\\s*(?:" + AdLabels.COUNT_WORDS.joinToString("|") { Regex.escape(normalize(it)) } +
            ")\\s*\\p{Nd}+\\)?$"
    )

    /** Text of a single view, e.g. the small "Sponsored" line under a user name. */
    fun isAdLabelText(text: CharSequence?, allowWeak: Boolean): Boolean {
        if (text == null || text.isEmpty() || text.length > MAX_LABEL_TEXT) return false
        val n = normalize(text)
        if (n.isEmpty()) return false
        if (isLabel(n, allowWeak)) return true
        // "Sponsored · Shop now", "Ad · nike.com", "Sponsored\nShop now"
        val head = normalize(LABEL_HEAD_SPLIT.split(text, 2)[0])
        if (head.isNotEmpty() && head.length < n.length && isLabel(head, allowWeak)) return true
        return prefixes.any { n.startsWith(it) }
    }

    /**
     * Content description, which is often a list such as "Nike, Sponsored, Shop now".
     * Any one item of that list being an ad label is enough.
     */
    fun isAdLabelDescription(description: CharSequence?, allowWeak: Boolean): Boolean {
        if (description == null || description.isEmpty() || description.length > MAX_DESCRIPTION) return false
        if (isAdLabelText(description, allowWeak)) return true
        // Split before normalising, because normalising turns line breaks into spaces.
        return DESCRIPTION_SPLIT.split(description).any { part ->
            val segment = normalize(part)
            segment.isNotEmpty() && (isLabel(segment, allowWeak) || prefixes.any { segment.startsWith(it) })
        }
    }

    /**
     * True for the "Skip ad" button of a video ad. A countdown such as "Skip ad in 5" is not
     * a button yet; see [isSkipCountdown].
     */
    fun isSkipAdButton(viewId: String?, text: CharSequence?, description: CharSequence?): Boolean {
        if (isSkipCountdown(text) || isSkipCountdown(description)) return false
        val tokens = idTokens(viewId)
        val idSaysSkip = tokens.any { it.startsWith("skip") }
        if (idSaysSkip && ("ad" in tokens || "ads" in tokens)) return true
        // "skipad_button", "skipads"
        if (tokens.any { it.startsWith("skip") && (it.endsWith("ad") || it.endsWith("ads")) }) return true
        for (value in arrayOf(text, description)) {
            if (value == null || value.length > MAX_LABEL_TEXT) continue
            val n = normalize(value)
            if (n.isEmpty()) continue
            if (skipAdPrefixes.any { n.startsWith(it) }) return true
            if (idSaysSkip && n in skipWords) return true
        }
        return false
    }

    /** A plain "Skip" button. Only pressed when a video ad is clearly playing next to it. */
    fun isPlainSkip(text: CharSequence?, description: CharSequence?): Boolean =
        arrayOf(text, description).any { it != null && it.length <= MAX_LABEL_TEXT && normalize(it) in skipWords }

    /** "Skip ad in 5", "Skip in 3s": the skip button is not ready yet, but an ad is playing. */
    fun isSkipCountdown(value: CharSequence?): Boolean {
        if (value == null || value.isEmpty() || value.length > MAX_LABEL_TEXT) return false
        val n = normalize(value)
        if (!TRAILING_NUMBER.containsMatchIn(n)) return false
        return skipAdPrefixes.any { n.startsWith(it) } || skipWords.any { n.startsWith("$it ") }
    }

    /**
     * Signs that a video ad is playing in a player: the ad badge with its timer
     * ("Ad · 0:15", "Sponsored · 1 of 2"), "Video will play after ad", a skip countdown,
     * or a view whose id says it belongs to an ad ("ad_progress_text", "skip_ad_button").
     */
    fun isVideoAdMarker(viewId: String?, text: CharSequence?, description: CharSequence?): Boolean {
        if (isAdMarkerId(viewId)) return true
        for (value in arrayOf(text, description)) {
            if (value == null || value.isEmpty() || value.length > MAX_LABEL_TEXT) continue
            if (isPlayerAdBadge(value) || isSkipCountdown(value)) return true
            val n = normalize(value)
            if (videoNotices.any { n.startsWith(it) }) return true
        }
        return false
    }

    /** "Ad · 0:15", "Ad 1 of 2 · 0:07", "Sponsored · 1 of 2", "إعلان · ٠:١٥". */
    fun isPlayerAdBadge(value: CharSequence?): Boolean {
        if (value == null || value.isEmpty() || value.length > MAX_LABEL_TEXT) return false
        val n = normalize(value)
        if (!TIME.containsMatchIn(n) && !countSuffixAnywhere(n)) return false
        var head = normalize(BADGE_SPLIT.split(value, 2)[0])
        // "ad 1 of 2", "ad 0:15" -> "ad"
        repeat(2) {
            head = TIME_SUFFIX.replace(head, "").trim()
            head = countSuffix.replace(head, "").trim()
        }
        return head.isNotEmpty() && isLabel(head, allowWeak = true)
    }

    private fun countSuffixAnywhere(n: String): Boolean =
        BADGE_SPLIT.split(n).any { countSuffix.containsMatchIn(it.trim()) }

    /** Ids of views that only exist while a video ad plays. */
    fun isAdMarkerId(viewId: String?): Boolean {
        val tokens = idTokens(viewId)
        if (tokens.isEmpty()) return false
        val joined = tokens.joinToString("_")
        if (AD_ID_PHRASES.any { it in joined }) return true
        if ("ad" !in tokens && "ads" !in tokens) return false
        return tokens.any { it in AD_ID_PARTS }
    }

    /** Text that advertises YouTube Premium. */
    fun isPremiumPromo(value: CharSequence?): Boolean {
        if (value == null || value.isEmpty() || value.length > MAX_DESCRIPTION) return false
        val n = normalize(value)
        return premiumPromos.any { it in n }
    }

    /** "No thanks", "Not now" and the same in other languages. */
    fun isPromoDismiss(text: CharSequence?, description: CharSequence?): Boolean =
        arrayOf(text, description).any { it != null && it.length <= MAX_LABEL_TEXT && normalize(it) in promoDismiss }

    private fun isLabel(n: String, allowWeak: Boolean) = n in strong || (allowWeak && n in weak)

    companion object {
        const val MAX_LABEL_TEXT = 60
        const val MAX_DESCRIPTION = 1000

        private val LABEL_HEAD_SPLIT = Regex("[·•∙⋅|\\n]|\\s-\\s")
        private val BADGE_SPLIT = Regex("[·•∙⋅|\\n]")
        private val TIME = Regex("(?<!\\p{Nd})\\p{Nd}{1,2}:\\p{Nd}{2}(?!\\p{Nd})")
        private val TIME_SUFFIX = Regex("\\s*\\p{Nd}{1,2}:\\p{Nd}{2}$")
        private val TRAILING_NUMBER = Regex(
            "\\p{Nd}+\\s*(?:s|sec|secs|second|seconds|seconde|secondes|segundo|segundos|sekunden|ثانية|ثوان|ثواني)?$"
        )
        private val ID_SPLIT = Regex("[^a-z0-9]+")

        /** Parts of view ids that, together with "ad", mean "this view belongs to a video ad". */
        private val AD_ID_PARTS = setOf(
            "progress", "countdown", "badge", "skip", "preview", "attribution", "cta", "overlay", "timer",
            "text", "title", "info", "label", "interrupt", "marker", "duration", "player", "video", "clickthrough"
        )
        private val AD_ID_PHRASES = listOf("visit_advertiser", "player_learn_more", "learn_more_ad")

        /** "com.app:id/skip_ad_button" -> [skip, ad, button]. Splitting avoids "download" matching "ad". */
        fun idTokens(viewId: String?): List<String> {
            val id = viewId?.substringAfter(":id/")?.lowercase(Locale.ROOT) ?: return emptyList()
            return ID_SPLIT.split(id).filter { it.isNotEmpty() }
        }

        fun hasIdToken(viewId: String?, vararg wanted: String): Boolean {
            val tokens = idTokens(viewId)
            return wanted.any { it in tokens }
        }
        private val DESCRIPTION_SPLIT = Regex("[,،;·•∙⋅|\\n]|\\s-\\s")
        private val COMBINING_MARKS = Regex("\\p{Mn}+")
        private val INVISIBLE = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u2064\\uFEFF\\u0640]")
        private val SPACES = Regex("\\s+")

        /**
         * Lower case, no accents or Arabic diacritics, no invisible characters, single spaces.
         * The same function is applied to the label lists and to screen text, so both sides match.
         */
        fun normalize(value: CharSequence): String {
            var t = Normalizer.normalize(value, Normalizer.Form.NFKD)
            t = COMBINING_MARKS.replace(t, "")
            t = INVISIBLE.replace(t, "")
            t = t.lowercase(Locale.ROOT)
            t = SPACES.replace(t, " ").trim()
            return t.trimEnd('.', ':', '…', ' ')
        }
    }
}
