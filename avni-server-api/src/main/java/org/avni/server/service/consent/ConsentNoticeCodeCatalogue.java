package org.avni.server.service.consent;

import org.avni.server.domain.JsonObject;

import java.util.*;

/**
 * The codes one wording set allows, with their English labels: what every check on a notice's parts reads. Built
 * from the set's structure and its English wording, so it reads nothing else and is the same in a test.
 */
public class ConsentNoticeCodeCatalogue {
    public static final String CATEGORIES = "categories";
    /**
     * What a purpose's category sentence names in {{conditions}}.
     */
    public static final String CONDITIONS = "conditions";
    /**
     * How information is collected or people are contacted: each one adds its own sentence to the notice.
     */
    public static final String COLLECTION_METHODS = "collectionMethods";
    /**
     * Labels for the organisation's own use: never printed in the notice.
     */
    public static final String INTERNAL_TAGS = "internalTags";
    public static final String DATA_ITEMS = "dataItems";
    public static final String RECIPIENT_TYPES = "recipientTypes";
    public static final String RETENTION_TRIGGERS = "retentionTriggers";
    public static final String RETENTION_UNITS = "retentionUnits";
    public static final String WITHDRAWAL_CHANNELS = "withdrawalChannels";
    public static final String WITHDRAWAL_EFFECTS = "withdrawalEffects";
    public static final String DOMAIN_SAMPLES = "domainSamples";
    public static final String HEADING = "heading";

    private final String setName;
    private final Map<String, Object> structure;
    private final Map<String, Object> english;

    private ConsentNoticeCodeCatalogue(String setName, Map<String, Object> structure, Map<String, Object> english) {
        this.setName = setName;
        this.structure = structure == null ? new JsonObject() : structure;
        this.english = english == null ? new JsonObject() : english;
    }

    public static ConsentNoticeCodeCatalogue of(String setName, Map<String, Object> structure, Map<String, Object> englishContent) {
        return new ConsentNoticeCodeCatalogue(setName, structure, englishContent);
    }

    public String setName() {
        return setName;
    }

    /**
     * Headings are not a code list: a heading code is any {@code heading.<code>} key in the English wording.
     */
    public boolean has(String list, String code) {
        if (code == null) return false;
        if (HEADING.equals(list)) return english.containsKey(HEADING + "." + code);
        return codes(list).containsKey(code);
    }

    public boolean retired(String list, String code) {
        return attributes(list, code).get(ConsentTemplateSetService.DEPRECATED_IN) != null;
    }

    public Optional<String> replacedBy(String list, String code) {
        Object replacement = attributes(list, code).get(ConsentTemplateSetService.REPLACED_BY);
        return replacement == null ? Optional.empty() : Optional.of(String.valueOf(replacement));
    }

    /**
     * The English label, or the code itself when the set has none.
     */
    public String label(String list, String code) {
        Object text = english.get(list + "." + code);
        return text instanceof String s && !s.isBlank() ? s : code;
    }

    public Optional<String> englishText(String key) {
        Object text = english.get(key);
        return text instanceof String s ? Optional.of(s) : Optional.empty();
    }

    /**
     * Channels the notice must always offer (in notice.v1, telling the field worker), in the set's order.
     */
    public Set<String> alwaysOnChannels() {
        Set<String> channels = new LinkedHashSet<>();
        codes(WITHDRAWAL_CHANNELS).forEach((code, attributes) -> {
            if (Boolean.TRUE.equals(attributes.get("alwaysOn"))) channels.add(code);
        });
        return channels;
    }

    public Set<String> dataItemGroups() {
        return groups(DATA_ITEMS);
    }

    /**
     * The groups in use in a list, retired codes' included.
     */
    public Set<String> groups(String list) {
        Set<String> groups = new TreeSet<>();
        codes(list).values().forEach(attributes -> {
            if (attributes.get("group") != null) groups.add(String.valueOf(attributes.get("group")));
        });
        return groups;
    }

    /**
     * The codes of the headings a notice can open with: every {@code heading.<code>} key in the English wording.
     */
    public List<String> headings() {
        String prefix = HEADING + ".";
        return english.keySet().stream().filter(key -> key.startsWith(prefix)).map(key -> key.substring(prefix.length())).toList();
    }

    public List<String> placeholders(String category) {
        Object placeholders = attributes(CATEGORIES, category).get("placeholders");
        if (!(placeholders instanceof List<?> list)) return List.of();
        return list.stream().map(String::valueOf).toList();
    }

    public Set<String> codesOf(String list) {
        return codes(list).keySet();
    }

    public Optional<Map<String, Object>> domainSample(String domain) {
        Map<String, Map<String, Object>> samples = codes(DOMAIN_SAMPLES);
        return samples.containsKey(domain) ? Optional.of(samples.get(domain)) : Optional.empty();
    }

    private Map<String, Object> attributes(String list, String code) {
        Map<String, Object> attributes = codes(list).get(code);
        return attributes == null ? Map.of() : attributes;
    }

    private Map<String, Map<String, Object>> codes(String list) {
        Map<String, Map<String, Object>> codes = new LinkedHashMap<>();
        if (!(structure.get(list) instanceof Map<?, ?> listValue)) return codes;
        listValue.forEach((code, attributes) -> {
            Map<String, Object> details = new LinkedHashMap<>();
            if (attributes instanceof Map<?, ?> map) map.forEach((k, v) -> details.put(String.valueOf(k), v));
            codes.put(String.valueOf(code), details);
        });
        return codes;
    }
}
