package com.adfreeaccess.app.core

/**
 * The words social media apps print on ads, in many languages.
 *
 * A word only counts when it is the WHOLE label (after normalising case, accents
 * and invisible characters), never when it merely appears inside a caption.
 * "Sponsored" matches; "This video is sponsored by my mum" does not.
 */
object AdLabels {

    /** Labels that mean "this is an ad" in every supported app. */
    val STRONG: List<String> = listOf(
        // English
        "Sponsored", "Promoted", "Advertisement", "Sponsored content", "Sponsored post",
        // French
        "Sponsorisé", "Sponsorisée", "Publicité", "Contenu sponsorisé", "Commandité", "Commanditée",
        // Arabic
        "مُموَّل", "ممول", "مموّل", "محتوى مموّل", "منشور مموّل", "إعلان مموّل", "إعلان ممول",
        // Spanish / Portuguese
        "Publicidad", "Patrocinado", "Patrocinada", "Promocionado", "Promocionada",
        "Contenido patrocinado", "Publicidade", "Promovido",
        // German
        "Gesponsert", "Werbung",
        // Italian
        "Sponsorizzato", "Sponsorizzata", "Pubblicità",
        // Dutch
        "Gesponsord", "Advertentie",
        // Turkish
        "Sponsorlu",
        // Russian / Ukrainian
        "Реклама", "Спонсорский контент", "Спонсировано", "Спонсоровано",
        // Polish / Czech / Romanian / Hungarian
        "Sponsorowane", "Sponzorováno", "Sponsorizat", "Szponzorált", "Hirdetés",
        // Nordic
        "Sponsrad", "Sponsoreret", "Sponset", "Sponsoroitu", "Mainos",
        // Greek / Hebrew
        "Χορηγούμενη", "Χορηγούμενο", "ממומן",
        // Persian / Urdu
        "اسپانسر شده", "سپانسر شدہ",
        // Indonesian / Malay
        "Bersponsor", "Disponsori", "Ditaja",
        // Hindi / Bengali
        "प्रायोजित", "স্পনসর করা",
        // Vietnamese / Thai
        "Được tài trợ", "ได้รับการสนับสนุน",
        // Japanese / Chinese / Korean
        "広告", "スポンサー", "赞助内容", "贊助", "贊助內容", "광고", "스폰서"
    )

    /**
     * Short or common words that some apps use as ad labels ("Ad" on YouTube and X).
     * They are only used for the apps listed in [com.adfreeaccess.app.SupportedApps.WEAK_LABEL_PACKAGES],
     * because in other places these words have ordinary meanings.
     */
    val WEAK: List<String> = listOf(
        "Ad", "Annonce", "Pub", "Anuncio", "Anúncio", "Annuncio", "Anzeige",
        "إعلان", "اعلان", "Reklam", "Reklama", "Iklan", "Quảng cáo", "โฆษณา",
        "विज्ञापन", "广告", "廣告", "Annons", "Annonse", "Reklame", "Διαφήμιση", "מודעה"
    )

    /** Labels that start an ad line, e.g. "Promoted by Nike". */
    val PREFIXES: List<String> = listOf(
        "Promoted by", "Sponsored by", "Sponsorisé par", "Sponsorisée par", "Promu par",
        "Patrocinado por", "Gesponsert von", "Sponsorizzato da", "برعاية"
    )

    /** "Paid partnership" posts (optional, off by default). */
    val PAID_PARTNERSHIP: List<String> = listOf(
        "Paid partnership", "Partenariat rémunéré", "شراكة مدفوعة", "Colaboración pagada",
        "Asociación pagada", "Bezahlte Partnerschaft", "Partnership retribuita", "Parceria paga",
        "Ücretli ortaklık", "Платное партнерство", "Kemitraan berbayar", "Betaald partnerschap",
        "Płatna współpraca"
    )

    /** Text of "Skip ad" buttons on video ads. A button whose text starts with one of these is pressed. */
    val SKIP_AD_PREFIXES: List<String> = listOf(
        "Skip ad", "Skip ads", "Ignorer l’annonce", "Ignorer l'annonce", "Ignorer les annonces",
        "Passer l’annonce", "Passer l'annonce", "تخطي الإعلان", "تخطي الإعلانات", "تخطي الاعلان",
        "Omitir anuncio", "Omitir anuncios", "Saltar anuncio", "Pular anúncio", "Anzeige überspringen",
        "Salta annuncio", "Reklamı atla", "Reklamları atla", "Пропустить рекламу", "Lewati iklan",
        "Advertentie overslaan", "Pomiń reklamę", "広告をスキップ", "跳过广告", "略過廣告",
        "광고 건너뛰기", "विज्ञापन छोड़ें", "Bỏ qua quảng cáo", "ข้ามโฆษณา"
    )

    /** A plain "Skip" word. Only pressed when the button's id also says it is a skip button. */
    val SKIP_WORDS: List<String> = listOf(
        "Skip", "Passer", "Ignorer", "تخطي", "Saltar", "Omitir", "Pular", "Überspringen",
        "Salta", "Atla", "Пропустить", "Lewati", "Overslaan", "Pomiń", "スキップ", "跳过",
        "略過", "건너뛰기", "छोड़ें", "Bỏ qua", "ข้าม"
    )
}
