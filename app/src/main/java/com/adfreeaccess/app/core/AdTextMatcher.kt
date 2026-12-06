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

    /** True for the "Skip ad" button of a video ad. */
    fun isSkipAdButton(viewId: String?, text: CharSequence?, description: CharSequence?): Boolean {
        val id = viewId?.substringAfter(":id/")?.lowercase(Locale.ROOT)
        val idSaysSkip = id != null && "skip" in id
        if (idSaysSkip && ("_ad" in id!! || "ad_" in id)) return true
        for (value in arrayOf(text, description)) {
            if (value == null || value.length > MAX_LABEL_TEXT) continue
            val n = normalize(value)
            if (n.isEmpty()) continue
            if (skipAdPrefixes.any { n.startsWith(it) }) return true
            if (idSaysSkip && n in skipWords) return true
        }
        return false
    }

    private fun isLabel(n: String, allowWeak: Boolean) = n in strong || (allowWeak && n in weak)

    companion object {
        const val MAX_LABEL_TEXT = 60
        const val MAX_DESCRIPTION = 500

        private val LABEL_HEAD_SPLIT = Regex("[·•∙⋅|\\n]|\\s-\\s")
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
