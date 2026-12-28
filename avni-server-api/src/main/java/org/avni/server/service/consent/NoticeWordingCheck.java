package org.avni.server.service.consent;

import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Locale;
import org.avni.server.domain.consent.ConsentTemplateSetLanguage;

import java.util.*;

import static org.avni.server.service.consent.ConsentNoticeCodeCatalogue.*;

/**
 * What stops a wording set from being released: anything a notice built on it would then be refused for, or its page
 * would show without a name. The texts a notice needs, and the blanks each can hold, come from {@link NoticeText},
 * which the notice itself is written from. Each gap names its language and key, for the super admin to fix.
 */
final class NoticeWordingCheck {
    /**
     * Lists whose codes the page shows under group headings, with the prefix of the heading's key.
     */
    static final Map<String, String> GROUP_LABELS = Map.of(DATA_ITEMS, "dataItemGroup", COLLECTION_METHODS, "collectionMethodGroup", INTERNAL_TAGS, "internalTagGroup");

    private final ConsentNoticeCodeCatalogue set;
    private final Set<String> required = new TreeSet<>();
    private final Map<String, Set<String>> blanksByKey = new HashMap<>();
    private final List<String> gaps = new ArrayList<>();

    private NoticeWordingCheck(JsonObject structure, List<ConsentTemplateSetLanguage> languages) {
        JsonObject english = languages.stream().filter(language -> Locale.en.equals(language.getLocale())).findFirst()
                .map(ConsentTemplateSetLanguage::getContent).orElse(null);
        this.set = ConsentNoticeCodeCatalogue.of(null, structure, english);
        if (english == null) gaps.add("English is missing");

        for (String list : ConsentTemplateSetService.CODE_LISTS) set.codesOf(list).forEach(code -> label(list + "." + code));
        GROUP_LABELS.forEach((list, prefix) -> set.groups(list).forEach(group -> label(prefix + "." + group)));
        for (NoticeText text : NoticeText.values()) {
            for (String key : text.keys(set)) {
                if (text.isRequired()) required.add(key);
                blanksByKey.put(key, text.blanks());
            }
        }
        // Any other key must be in every language once it is in one
        languages.forEach(language -> required.addAll(language.getContent().keySet()));
        set.codesOf(DOMAIN_SAMPLES).forEach(this::checkSample);
        languages.forEach(this::check);
    }

    /**
     * A new draft is filled from a sample without a check of its own, so a code the set doesn't have would leave the
     * draft impossible to save.
     */
    private void checkSample(String domain) {
        Map<String, Object> sample = set.domainSample(domain).orElseThrow();
        if (sample.get("purposes") instanceof List<?> purposes) {
            for (Object item : purposes) {
                if (!(item instanceof Map<?, ?> purpose)) continue;
                checkSampleCodes(domain, CATEGORIES, purpose.get("category"));
                for (String list : List.of(DATA_ITEMS, CONDITIONS, COLLECTION_METHODS, INTERNAL_TAGS)) checkSampleCodes(domain, list, purpose.get(list));
            }
        }
        checkSampleCodes(domain, RECIPIENT_TYPES, sample.get("recipients"));
        if (sample.get("retention") instanceof Map<?, ?> retention) {
            checkSampleCodes(domain, RETENTION_TRIGGERS, retention.get("trigger"));
            checkSampleCodes(domain, RETENTION_UNITS, retention.get("unit"));
        }
        checkSampleCodes(domain, WITHDRAWAL_CHANNELS, sample.get("withdrawalChannels"));
        checkSampleCodes(domain, WITHDRAWAL_EFFECTS, sample.get("withdrawalEffect"));
    }

    private void checkSampleCodes(String domain, String list, Object codeOrCodes) {
        if (codeOrCodes == null) return;
        for (Object code : codeOrCodes instanceof List<?> codes ? codes : List.of(codeOrCodes)) {
            if (!set.has(list, String.valueOf(code))) gaps.add(String.format("domainSamples.%s uses %s, which is not in %s", domain, code, list));
        }
    }

    static List<String> gaps(JsonObject structure, List<ConsentTemplateSetLanguage> languages) {
        return new NoticeWordingCheck(structure, languages).gaps;
    }

    private void label(String key) {
        required.add(key);
        blanksByKey.put(key, Set.of());
    }

    private void check(ConsentTemplateSetLanguage language) {
        String locale = language.getLocale().name();
        JsonObject content = language.getContent();
        Map<String, String> texts = new TreeMap<>();
        for (String key : required) {
            Object text = content.get(key);
            if (NoticeTemplateRenderer.isPresent(key, text)) texts.put(key, (String) text);
            else gaps.add(String.format("%s has no wording for %s", locale, key));
        }
        // A key no notice is written from can hold any blank the server knows
        texts.forEach((key, text) -> NoticeTemplateRenderer.problems(key, text, blanksByKey.getOrDefault(key, NoticeTemplateRenderer.KNOWN))
                .forEach(problem -> gaps.add(locale + " " + problem)));

        for (String category : set.codesOf(CATEGORIES)) {
            String key = NoticeText.CATEGORY_SENTENCE.key(category);
            if (!texts.containsKey(key)) continue;
            boolean uses = texts.get(key).contains("{{conditions}}");
            boolean declares = set.placeholders(category).contains("conditions");
            if (uses && !declares)
                gaps.add(String.format("%s uses {{conditions}} in %s, but the structure's categories.%s doesn't have conditions in its placeholders", locale, key, category));
            if (!uses && declares)
                gaps.add(String.format("%s doesn't use {{conditions}} in %s, but the structure's categories.%s has conditions in its placeholders", locale, key, category));
        }

        String law = texts.get(NoticeText.LAW.key());
        if (law == null) return;
        for (String key : NoticeText.RETENTION_SENTENCE.keys(set)) {
            if (texts.containsKey(key) && !texts.get(key).contains(law))
                gaps.add(String.format("%s doesn't say its %s text in %s", locale, NoticeText.LAW.key(), key));
        }
    }
}
