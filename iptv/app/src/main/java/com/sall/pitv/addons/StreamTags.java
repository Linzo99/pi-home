package com.sall.pitv.addons;

/** what a link's name and description say: its quality and its language */
public final class StreamTags {
    private static final java.util.regex.Pattern FOUR_K = java.util.regex.Pattern.compile("\\b(4k|uhd)\\b");

    public static int quality(String s) {
        String t = s == null ? "" : s.toLowerCase(java.util.Locale.ROOT);
        // the resolution written out wins over a "4K" that may be part of a site's name (4KHDHub)
        if (t.contains("2160")) return 5;
        if (t.contains("1080")) return 4;
        if (t.contains("720")) return 3;
        if (t.contains("480")) return 2;
        if (t.contains("360")) return 1;
        if (FOUR_K.matcher(t).find()) return 5;
        return 0;
    }

    private static final java.util.regex.Pattern SUBS = java.util.regex.Pattern.compile("\\b(subtitles?|subs?|sous-titres|st)\\s*:[^·•|\\n]*");
    private static final java.util.regex.Pattern VOST = java.util.regex.Pattern.compile("\\b(vostfr|vost|subfrench|sub ?fr|st ?fr|sous[- ]titr)"),
            MULTI = java.util.regex.Pattern.compile("\\b(multi|dual)\\b"),
            VF = java.util.regex.Pattern.compile("\\b(vff?|vfq|vfi|vf2|truefrench|french|fran[cç]ais|fr)\\b"),
            VO = java.util.regex.Pattern.compile("\\b(vo|eng|english|anglais)\\b"),
            ES = java.util.regex.Pattern.compile("\\b(esp|spanish|espa[nñ]ol|castellano|latino)\\b"),
            IT = java.util.regex.Pattern.compile("\\b(ita|italian|italiano)\\b"),
            DE = java.util.regex.Pattern.compile("\\b(ger|german|deutsch)\\b");

    /** the language a link's text shows, from its tags or flag emoji; "" when it doesn't say */
    public static String language(String s) {
        String t = s == null ? "" : s.toLowerCase(java.util.Locale.ROOT);
        // a list of subtitles says nothing of the audio ("Subtitles: English, French, …")
        t = SUBS.matcher(t).replaceAll(" ").replace('_', ' ').replace('.', ' ');
        if (VOST.matcher(t).find()) return "VOSTFR";
        boolean fr = VF.matcher(t).find() || t.contains("\uD83C\uDDEB\uD83C\uDDF7");
        boolean en = VO.matcher(t).find() || t.contains("\uD83C\uDDEC\uD83C\uDDE7") || t.contains("\uD83C\uDDFA\uD83C\uDDF8");
        if (MULTI.matcher(t).find() || (fr && en)) return "MULTI";
        if (fr) return "VF";
        if (en) return "VO";
        if (ES.matcher(t).find() || t.contains("\uD83C\uDDEA\uD83C\uDDF8") || t.contains("\uD83C\uDDF2\uD83C\uDDFD")) return "Espagnol";
        if (IT.matcher(t).find() || t.contains("\uD83C\uDDEE\uD83C\uDDF9")) return "Italien";
        if (DE.matcher(t).find() || t.contains("\uD83C\uDDE9\uD83C\uDDEA")) return "Allemand";
        return "";
    }

    private StreamTags() {
    }
}
