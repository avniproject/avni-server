package org.avni.server.service.consent;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.dao.consent.ConsentTemplateSetLanguageRepository;
import org.avni.server.dao.consent.ConsentTemplateSetRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Locale;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.consent.ConsentTemplateSetLanguage;
import org.avni.server.util.BadRequestError;
import org.avni.server.util.S;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Avni's notice wording. A set's structure holds the codes of each list; each language row maps a key to
 * the text in that language. Every code of a list needs a label in every language, under the key
 * {@code <list>.<CODE>} (for example {@code dataItems.NAME}), and every text a notice is written from
 * ({@link NoticeText}) must be there; any other key must be present in every language once it is present in one.
 */
@Service
public class ConsentTemplateSetService {
    public static final List<String> CODE_LISTS = List.of("categories", "conditions", "collectionMethods", "internalTags", "dataItems", "recipientTypes",
            "retentionTriggers", "retentionUnits", "withdrawalChannels", "withdrawalEffects", "rights", "domainSamples");
    public static final String DEPRECATED_IN = "deprecatedIn";
    public static final String REPLACED_BY = "replacedBy";
    private static final int MAX_GAPS_NAMED = 20;
    /**
     * Lists whose codes add a whole sentence, or a phrase inside one, with the prefix of its key.
     */
    private static final Map<String, String> SENTENCES = Map.of(
            ConsentNoticeCodeCatalogue.CATEGORIES, NoticeText.CATEGORY_SENTENCE.key(),
            ConsentNoticeCodeCatalogue.COLLECTION_METHODS, NoticeText.COLLECTION_METHOD_SENTENCE.key());
    private static final Map<String, String> PHRASES = Map.of(
            ConsentNoticeCodeCatalogue.WITHDRAWAL_CHANNELS, NoticeText.WITHDRAWAL_CHANNEL_PHRASE.key(),
            ConsentNoticeCodeCatalogue.WITHDRAWAL_EFFECTS, NoticeText.WITHDRAWAL_EFFECT_PHRASE.key());

    /**
     * The one list that conditions, collectionMethods and internalTags replaced, and its wording keys: refused rather
     * than ignored, so a file from before the change can't lose its codes in silence.
     */
    private static final String OLD_TAGS = "tags";
    private static final Map<String, String> OLD_KEYS = Map.of(
            "tags.", "conditions.%1$s, collectionMethods.%1$s or internalTags.%1$s",
            "tagGroup.", "collectionMethodGroup.%1$s or internalTagGroup.%1$s",
            "disclosureSentence.", "collectionMethodSentence.%1$s");

    private final ConsentTemplateSetRepository templateSetRepository;
    private final ConsentTemplateSetLanguageRepository languageRepository;

    public ConsentTemplateSetService(ConsentTemplateSetRepository templateSetRepository, ConsentTemplateSetLanguageRepository languageRepository) {
        this.templateSetRepository = templateSetRepository;
        this.languageRepository = languageRepository;
    }

    @Transactional(readOnly = true)
    public List<ConsentTemplateSet> getAll() {
        return templateSetRepository.findAllByIsVoidedFalseOrderByNameAsc();
    }

    @Transactional(readOnly = true)
    public ConsentTemplateSet get(String uuid) {
        ConsentTemplateSet templateSet = templateSetRepository.findByUuid(uuid);
        if (templateSet == null || templateSet.isVoided())
            throw new EntityNotFoundException(String.format("Consent template set %s not found", uuid));
        return templateSet;
    }

    @Transactional(readOnly = true)
    public ConsentTemplateSet getLatestReleased() {
        ConsentTemplateSet templateSet = templateSetRepository.findLatestReleased();
        if (templateSet == null)
            throw new EntityNotFoundException("Avni's notice wording isn't set up on this server yet");
        return templateSet;
    }

    @Transactional(readOnly = true)
    public List<ConsentTemplateSetLanguage> getLanguages(ConsentTemplateSet templateSet) {
        return languageRepository.findAllByTemplateSetAndIsVoidedFalseOrderByLocaleAsc(templateSet);
    }

    /**
     * The codes and English labels of a set, for checking a notice's parts against it (avniproject/avni-server#1140).
     */
    @Transactional(readOnly = true)
    public ConsentNoticeCodeCatalogue catalogue(ConsentTemplateSet templateSet) {
        ConsentTemplateSetLanguage english = languageRepository.findByTemplateSetAndLocale(templateSet, Locale.en);
        return ConsentNoticeCodeCatalogue.of(templateSet.getName(), templateSet.getStructure(),
                english == null || english.isVoided() ? null : english.getContent());
    }

    @Transactional
    public ConsentTemplateSet createDraftFrom(String sourceUuid, String name) {
        ConsentTemplateSet source = get(sourceUuid);
        ConsentTemplateSet draft = newDraft(name, copy(source.getStructure()));
        for (ConsentTemplateSetLanguage language : getLanguages(source)) {
            saveLanguageRow(draft, language.getLocale(), copy(language.getContent()));
        }
        return draft;
    }

    @Transactional
    public ConsentTemplateSet saveStructure(String uuid, int version, JsonObject structure) {
        ConsentTemplateSet templateSet = getForUpdate(uuid);
        assertDraft(templateSet);
        assertVersion(templateSet, version);
        validateStructure(structure);
        templateSet.setStructure(structure);
        return markChanged(templateSet);
    }

    @Transactional
    public ConsentTemplateSetLanguage saveLanguage(String uuid, int version, Locale locale, JsonObject content) {
        ConsentTemplateSet templateSet = getForUpdate(uuid);
        assertDraft(templateSet);
        assertVersion(templateSet, version);
        validateContent(content);
        ConsentTemplateSetLanguage language = saveLanguageRow(templateSet, locale, content);
        markChanged(templateSet);
        return language;
    }

    @Transactional
    public ConsentTemplateSet release(String uuid, int version) {
        ConsentTemplateSet templateSet = getForUpdate(uuid);
        assertDraft(templateSet);
        assertVersion(templateSet, version);
        List<String> gaps = releaseGaps(templateSet.getStructure(), getLanguages(templateSet));
        if (!gaps.isEmpty())
            throw new BadRequestError("Consent template set %s can't be released: %s", templateSet.getName(), describe(gaps));
        templateSet.release();
        return markChanged(templateSet);
    }

    @Transactional(readOnly = true)
    public JsonObject exportSet(String uuid) {
        ConsentTemplateSet templateSet = get(uuid);
        JsonObject languages = new JsonObject();
        getLanguages(templateSet).forEach(language -> languages.put(language.getLocale().name(), language.getContent()));
        return new JsonObject()
                .with("name", templateSet.getName())
                .with("structure", templateSet.getStructure())
                .with("languages", languages);
    }

    @Transactional
    public ConsentTemplateSet importSet(JsonObject exported, Integer version) {
        String name = exported.get("name") instanceof String s ? s.trim() : null;
        if (S.isEmpty(name)) throw new BadRequestError("The file has no template set name");
        JsonObject structure = asJsonObject(exported.get("structure"), "structure");
        JsonObject languages = asJsonObject(exported.get("languages"), "languages");
        validateStructure(structure);
        Map<Locale, JsonObject> contents = new LinkedHashMap<>();
        languages.forEach((localeName, content) -> {
            JsonObject languageContent = asJsonObject(content, "language " + localeName);
            validateContent(languageContent);
            contents.put(parseLocale(localeName), languageContent);
        });

        ConsentTemplateSet existing = templateSetRepository.findByNameForUpdate(name);
        ConsentTemplateSet draft;
        if (existing == null) {
            draft = newDraft(name, structure);
        } else {
            if (existing.isReleased())
                throw new BadRequestError("Consent template set %s is already released on this server and can't be replaced", name);
            if (!existing.isVoided()) {
                if (version == null)
                    throw new BadRequestError("A draft named %s already exists on this server (version %d). Importing replaces its structure and wording: send the version you are replacing to go ahead",
                            name, existing.getVersion());
                assertVersion(existing, version);
            }
            draft = existing;
            draft.setStructure(structure);
            draft.setVoided(false);
            draft = markChanged(draft);
            for (ConsentTemplateSetLanguage language : getLanguages(draft)) {
                if (!contents.containsKey(language.getLocale())) {
                    language.setVoided(true);
                    language.updateAudit();
                    languageRepository.save(language);
                }
            }
        }
        for (Map.Entry<Locale, JsonObject> entry : contents.entrySet()) {
            saveLanguageRow(draft, entry.getKey(), entry.getValue());
        }
        return draft;
    }

    /**
     * A set's codes for the Consent Notices page, by list, with their texts in the language: labels, the headings they
     * are grouped under, and the sentence or phrase each adds to the notice. {@code wording} has the other texts the
     * page needs to show what the notice will say. All are as stored, their blanks not filled.
     */
    @Transactional(readOnly = true)
    public JsonObject options(String uuidOrLatest, Locale locale) {
        ConsentTemplateSet templateSet = "latest".equals(uuidOrLatest) ? getLatestReleased() : get(uuidOrLatest);
        // A draft is answered like an unknown set, so organisation users learn neither that it exists nor its name
        if (!templateSet.isReleased())
            throw new EntityNotFoundException(String.format("Consent template set %s not found", uuidOrLatest));
        ConsentTemplateSetLanguage language = languageRepository.findByTemplateSetAndLocale(templateSet, locale);
        if (language == null || language.isVoided()) {
            String available = getLanguages(templateSet).stream().map(l -> l.getLocale().name()).collect(Collectors.joining(", "));
            throw new BadRequestError("Consent template set %s has no %s wording. It has: %s", templateSet.getName(), locale.name(), available);
        }
        JsonObject content = language.getContent();
        JsonObject structure = templateSet.getStructure();
        JsonObject lists = new JsonObject();
        for (String list : CODE_LISTS) {
            Map<String, Map<String, Object>> codes = codesOf(structure, list);
            if (codes.isEmpty()) continue;
            List<JsonObject> options = new ArrayList<>();
            codes.forEach((code, attributes) -> {
                JsonObject option = new JsonObject();
                if (!"domainSamples".equals(list)) option.putAll(attributes);
                option.put("code", code);
                option.put("label", content.get(list + "." + code));
                putIfThere(option, "groupLabel", content, NoticeWordingCheck.GROUP_LABELS.get(list), attributes.get("group"));
                putIfThere(option, "sentence", content, SENTENCES.get(list), code);
                putIfThere(option, "phrase", content, PHRASES.get(list), code);
                option.put(DEPRECATED_IN, attributes.get(DEPRECATED_IN));
                option.put(REPLACED_BY, attributes.get(REPLACED_BY));
                option.put("retired", attributes.get(DEPRECATED_IN) != null);
                options.add(option);
            });
            lists.put(list, options);
        }
        return new JsonObject()
                .with("templateSet", new JsonObject().with("uuid", templateSet.getUuid()).with("name", templateSet.getName()).with("status", templateSet.getStatus().name()))
                .with("locale", locale.name())
                .with("lists", lists)
                .with("wording", new JsonObject()
                        .with("conditionsFallback", content.get(NoticeText.CONDITIONS_FALLBACK.key()))
                        .with("joinOr", content.get(NoticeText.JOIN_OR.key()))
                        .with("joinAnd", content.get(NoticeText.JOIN_AND.key()))
                        .with("separator", content.get(NoticeText.SEPARATOR.key()))
                        .with("withdrawal", content.get(NoticeText.WITHDRAWAL.key())));
    }

    /**
     * The text under {@code <prefix>.<code>}, unfilled, when the list has such texts and the set has this one.
     */
    private static void putIfThere(JsonObject option, String field, JsonObject content, String prefix, Object code) {
        Object text = prefix == null || code == null ? null : content.get(prefix + "." + code);
        if (text != null) option.put(field, text);
    }

    /**
     * Everything missing or wrong in the set's wording, by language and key; none when it can be released.
     */
    public static List<String> releaseGaps(JsonObject structure, List<ConsentTemplateSetLanguage> languages) {
        return NoticeWordingCheck.gaps(structure, languages);
    }

    public static void validateStructure(JsonObject structure) {
        if (structure == null) throw new BadRequestError("The structure is missing");
        List<String> problems = new ArrayList<>();
        if (structure.containsKey(OLD_TAGS)) problems.add("tags is now three lists: put each code in conditions, collectionMethods or internalTags");
        for (String key : structure.keySet()) {
            if (!OLD_TAGS.equals(key) && !CODE_LISTS.contains(key))
                problems.add(String.format("%s is not one of %s", key, String.join(", ", CODE_LISTS)));
        }
        for (String list : CODE_LISTS) {
            Object value = structure.get(list);
            if (value == null) continue;
            if (!(value instanceof Map)) {
                problems.add(String.format("%s must map each code to its details", list));
                continue;
            }
            Map<String, Map<String, Object>> codes = codesOf(structure, list);
            ((Map<?, ?>) value).forEach((code, attributes) -> {
                if (!(attributes instanceof Map))
                    problems.add(String.format("%s.%s must be an object", list, code));
            });
            codes.forEach((code, attributes) -> {
                if (attributes.containsKey("disclosure"))
                    problems.add(String.format("%s.%s has disclosure, which is no longer read: a code that adds a sentence goes in collectionMethods", list, code));
                if (attributes.get("purposes") instanceof List<?> purposes && purposes.stream().anyMatch(purpose -> purpose instanceof Map<?, ?> map && map.containsKey(OLD_TAGS)))
                    problems.add(String.format("%s.%s has a purpose with tags: put each code in its conditions, collectionMethods or internalTags", list, code));
                Object replacedBy = attributes.get(REPLACED_BY);
                if (replacedBy != null && attributes.get(DEPRECATED_IN) == null)
                    problems.add(String.format("%s.%s names a replacement but is not retired", list, code));
                if (replacedBy != null && !codes.containsKey(String.valueOf(replacedBy)))
                    problems.add(String.format("%s.%s is replaced by %s, which is not in %s", list, code, replacedBy, list));
            });
        }
        if (!problems.isEmpty()) throw new BadRequestError("The structure can't be saved: %s", String.join("; ", problems));
    }

    public static void validateContent(JsonObject content) {
        if (content == null) throw new BadRequestError("The wording is missing");
        List<String> notText = content.entrySet().stream()
                .filter(entry -> !(entry.getValue() instanceof String))
                .map(Map.Entry::getKey)
                .sorted()
                .collect(Collectors.toList());
        if (!notText.isEmpty())
            throw new BadRequestError("The wording can't be saved: %s must be text", describe(notText));
        List<String> oldKeys = new ArrayList<>();
        new TreeSet<>(content.keySet()).forEach(key -> OLD_KEYS.forEach((old, now) -> {
            if (key.startsWith(old)) oldKeys.add(String.format("%s is now %s", key, String.format(now, key.substring(old.length()))));
        }));
        if (!oldKeys.isEmpty()) throw new BadRequestError("The wording can't be saved: %s", describe(oldKeys));
    }

    public static Locale parseLocale(String locale) {
        try {
            return Locale.valueOf(locale);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BadRequestError("%s is not a language Avni knows. Use one of: %s", locale,
                    Arrays.stream(Locale.values()).map(Enum::name).collect(Collectors.joining(", ")));
        }
    }

    private static Map<String, Map<String, Object>> codesOf(JsonObject structure, String list) {
        Map<String, Map<String, Object>> codes = new LinkedHashMap<>();
        if (structure == null || !(structure.get(list) instanceof Map<?, ?> listValue)) return codes;
        listValue.forEach((code, attributes) -> {
            Map<String, Object> details = new LinkedHashMap<>();
            if (attributes instanceof Map<?, ?> map) map.forEach((k, v) -> details.put(String.valueOf(k), v));
            codes.put(String.valueOf(code), details);
        });
        return codes;
    }

    private static String describe(List<String> items) {
        String named = items.stream().limit(MAX_GAPS_NAMED).collect(Collectors.joining("; "));
        return items.size() > MAX_GAPS_NAMED ? String.format("%s; and %d more", named, items.size() - MAX_GAPS_NAMED) : named;
    }

    private void assertDraft(ConsentTemplateSet templateSet) {
        if (templateSet.isReleased())
            throw new BadRequestError("Consent template set %s is released and can't be changed. Start a new draft from it instead", templateSet.getName());
    }

    private ConsentTemplateSet newDraft(String name, JsonObject structure) {
        String trimmedName = name == null ? null : name.trim();
        if (S.isEmpty(trimmedName)) throw new BadRequestError("A template set needs a name");
        if (templateSetRepository.findByName(trimmedName) != null)
            throw new BadRequestError("A template set named %s already exists", trimmedName);
        ConsentTemplateSet draft = new ConsentTemplateSet();
        draft.assignUUID();
        draft.setName(trimmedName);
        draft.setStructure(structure);
        return templateSetRepository.save(draft);
    }

    private ConsentTemplateSetLanguage saveLanguageRow(ConsentTemplateSet templateSet, Locale locale, JsonObject content) {
        ConsentTemplateSetLanguage language = languageRepository.findByTemplateSetAndLocale(templateSet, locale);
        if (language == null) {
            language = new ConsentTemplateSetLanguage();
            language.assignUUID();
            language.setTemplateSet(templateSet);
            language.setLocale(locale);
        }
        language.setContent(content);
        language.setVoided(false);
        language.updateAudit();
        return languageRepository.save(language);
    }

    private static JsonObject asJsonObject(Object value, String what) {
        if (!(value instanceof Map<?, ?> map)) throw new BadRequestError("The file's %s is missing or not an object", what);
        JsonObject jsonObject = new JsonObject();
        map.forEach((k, v) -> jsonObject.put(String.valueOf(k), v));
        return jsonObject;
    }

    private static JsonObject copy(JsonObject source) {
        return source == null ? new JsonObject() : new JsonObject(source);
    }

    private ConsentTemplateSet getForUpdate(String uuid) {
        ConsentTemplateSet templateSet = templateSetRepository.findByUuidForUpdate(uuid);
        if (templateSet == null || templateSet.isVoided())
            throw new EntityNotFoundException(String.format("Consent template set %s not found", uuid));
        return templateSet;
    }

    private void assertVersion(ConsentTemplateSet templateSet, int version) {
        if (templateSet.getVersion() != version)
            throw new BadRequestError("Consent template set %s was changed by someone else since you opened it (your copy is version %d, it is now version %d). Reload it and make your change again",
                    templateSet.getName(), version, templateSet.getVersion());
    }

    private ConsentTemplateSet markChanged(ConsentTemplateSet templateSet) {
        templateSet.setVersion(templateSet.getVersion() + 1);
        templateSet.updateAudit();
        return templateSetRepository.save(templateSet);
    }
}
