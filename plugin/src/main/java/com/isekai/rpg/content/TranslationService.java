package com.isekai.rpg.content;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Voice-only translation & raw-text preservation service per docs/RPG-세부-설계.md §5.4 and §9.
 * VOICE_CHAT / NPC_VOICE are translated across languages;
 * SIGN / BOOK / ANCIENT_DEVICE are strictly preserved verbatim.
 */
public final class TranslationService {

    private static final Map<String, String> EN_TO_KO = Map.of(
            "help us", "우리를 도와주세요",
            "go to the farm", "농장으로 가세요",
            "welcome to soleil", "솔레이유 촌에 오신 것을 환영합니다"
    );

    private static final Map<String, String> KO_TO_EN = Map.of(
            "도움이 필요합니다", "Help is needed",
            "마을 우물 앞에서 만나자", "Let's meet in front of the village well"
    );

    public String renderForPlayer(TranslationChannel channel, String rawText, String sourceLang, String targetLang) {
        Objects.requireNonNull(channel, "channel must not be null");
        return renderForPlayer(channel.toTextChannel(), rawText, sourceLang, targetLang);
    }

    public String renderForPlayer(TextChannel channel, String rawText, String sourceLang, String targetLang) {
        Objects.requireNonNull(channel, "channel must not be null");
        if (rawText == null) {
            return "";
        }
        if (channel == TextChannel.SIGN || channel == TextChannel.BOOK || channel == TextChannel.ANCIENT_DEVICE) {
            return rawText;
        }
        if (rawText.isBlank()) {
            return rawText;
        }
        String src = normalizeLang(sourceLang);
        String tgt = normalizeLang(targetLang);
        if (!src.isEmpty() && src.equals(tgt)) {
            return rawText;
        }
        String lookup = rawText.trim().toLowerCase(Locale.ROOT);
        if ("ko".equals(tgt) && EN_TO_KO.containsKey(lookup)) {
            return "[음성 통역] " + EN_TO_KO.get(lookup);
        }
        if ("en".equals(tgt) && KO_TO_EN.containsKey(rawText.trim())) {
            return "[Voice Translation] " + KO_TO_EN.get(rawText.trim());
        }
        String tag = "en".equals(tgt) ? "[Voice Translation:en] " : "[음성 통역:" + (tgt.isEmpty() ? "ko" : tgt) + "] ";
        return tag + rawText;
    }

    /**
     * Formats the 2nd-continent Ancient Device sentient-death display per docs/RPG-세부-설계.md §5.4.
     * Preserves glyphs verbatim, formats integer with >=6 zero-padded digits and thousands commas,
     * and NEVER exposes any denominator or human label.
     */
    public String formatAncientDeviceCounter(long count) {
        long safe = Math.max(0L, count);
        String padded = String.format(Locale.ROOT, "%06d", safe);
        StringBuilder grouped = new StringBuilder(padded.length() + 4);
        int len = padded.length();
        for (int i = 0; i < len; i++) {
            if (i > 0 && (len - i) % 3 == 0) {
                grouped.append(',');
            }
            grouped.append(padded.charAt(i));
        }
        return "◈ ⌬⍙⍜-Ⅶ  [ " + grouped + " ]  ⏣ ⎊⍧";
    }

    private static String normalizeLang(String lang) {
        return lang == null ? "" : lang.trim().toLowerCase(Locale.ROOT);
    }
}
