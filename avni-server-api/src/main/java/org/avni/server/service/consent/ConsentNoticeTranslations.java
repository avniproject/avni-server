package org.avni.server.service.consent;

import java.util.Map;

/**
 * An element's translations: {@code { "<locale>": { "<field>": { "text": "…", "source": "<English it was made from>" } } }}.
 * The source lets a later change to the English show which translations are out of date.
 */
public final class ConsentNoticeTranslations {
    public static final String PROBLEM = "Translations must give, for each language, the text and the English it was made from";

    private ConsentNoticeTranslations() {
    }

    public static boolean valid(Map<String, Object> translations) {
        if (translations == null) return true;
        for (Object fields : translations.values()) {
            if (!(fields instanceof Map<?, ?> fieldMap)) return false;
            for (Object value : fieldMap.values()) {
                if (!(value instanceof Map<?, ?> entry) || !(entry.get("text") instanceof String) || !(entry.get("source") instanceof String))
                    return false;
            }
        }
        return true;
    }
}
