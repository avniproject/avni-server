package org.avni.server.service.consent;

import org.avni.server.dao.TranslationRepository;
import org.avni.server.dao.consent.ConsentTemplateSetLanguageRepository;
import org.avni.server.domain.Locale;
import org.avni.server.domain.Translation;
import org.avni.server.domain.consent.*;
import org.avni.server.service.OrganisationConfigService;
import org.avni.server.util.BadRequestError;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Writes a notice version's text in one language, with its withdrawal notice, from the version's parts (read through
 * {@link ConsentNoticeTreeService#read(ConsentNoticeVersion)}), the version's Avni wording set in that language, the
 * organisation's data protection contact and the organisation's translations of form names. It only reads.
 * <p>
 * The text depends on nothing else: no dates or ids. The organisation appears only through its data protection contact
 * (its public name, in the opening and the version line, and the contact section), so two organisations with the same
 * contact publish the same notice as the same text with the same hash. Any wording the server can't fill refuses the
 * whole notice, naming the key.
 */
@Service
public class NoticeDocumentComposer {
    public static final String LAW_KEY = "notice.law";

    private final ConsentNoticeTreeService treeService;
    private final ConsentTemplateSetLanguageRepository languageRepository;
    private final OrganisationConfigService organisationConfigService;
    private final TranslationRepository translationRepository;

    public NoticeDocumentComposer(ConsentNoticeTreeService treeService, ConsentTemplateSetLanguageRepository languageRepository,
                                  OrganisationConfigService organisationConfigService, TranslationRepository translationRepository) {
        this.treeService = treeService;
        this.languageRepository = languageRepository;
        this.organisationConfigService = organisationConfigService;
        this.translationRepository = translationRepository;
    }

    /**
     * The version's text under its own label; a draft has none (a preview), and its text has no version line.
     */
    @Transactional(readOnly = true)
    public NoticeDocument compose(ConsentNoticeVersion version, Locale locale) {
        return compose(version, version.getVersionLabel(), locale);
    }

    /**
     * The version's text under the given label. Publishing calls this with the label being published, before the
     * version row is marked published: once stored as published the row can't change, so it is written last.
     */
    @Transactional(readOnly = true)
    public NoticeDocument compose(ConsentNoticeVersion version, String versionLabel, Locale locale) {
        ConsentNoticeTree tree = treeService.read(version);
        ConsentTemplateSet templateSet = version.getTemplateSet();
        ConsentTemplateSetLanguage language = languageRepository.findByTemplateSetAndLocale(templateSet, locale);
        if (language == null || language.isVoided())
            throw new BadRequestError("Avni's wording set %s has no %s wording", templateSet.getName(), locale);
        NoticeWording wording = NoticeWording.of(templateSet.getName(), templateSet.getStructure(), language.getContent(), locale);
        Long organisationId = version.getOrganisationId();
        Object contact = organisationConfigService.getDataProtectionContact(organisationId);
        Translation translation = translationRepository.findByOrganisationIdAndLanguage(organisationId, locale);
        Map<String, Object> formNames = translation == null || translation.getTranslationJson() == null ? Map.of() : translation.getTranslationJson();
        return new Writer(tree, wording, contact, formNames, versionLabel).document();
    }

    private static class Writer {
        private final ConsentNoticeTree tree;
        private final ConsentNoticeVersion version;
        private final NoticeWording wording;
        private final Locale locale;
        private final Map<?, ?> contact;
        private final Map<String, Object> formNames;
        private final Map<String, String> values = new HashMap<>();

        Writer(ConsentNoticeTree tree, NoticeWording wording, Object contact, Map<String, Object> formNames, String label) {
            this.tree = tree;
            this.version = tree.version();
            this.wording = wording;
            this.locale = wording.locale();
            if (!(contact instanceof Map<?, ?> map) || !DataProtectionContactValidator.missingRequiredFields(contact).isEmpty())
                throw new BadRequestError("The data protection contact is missing: %s",
                        String.join(", ", DataProtectionContactValidator.missingRequiredFields(contact)));
            this.contact = map;
            this.formNames = formNames;

            values.put("org", contactText("publicName"));
            values.put("staff", contactText("staffTerm"));
            values.put("label", label);
            values.put("count", version.getRetentionCount() == null ? null : String.valueOf(version.getRetentionCount()));
            values.put("days", version.getReplyDays() == null ? null : String.valueOf(version.getReplyDays()));
            values.put("channels", wording.joinOr(version.getWithdrawalChannels().stream()
                    .map(channel -> wording.render("withdrawalChannelPhrase." + channel, values)).toList()));
            values.put("effect", effect());
        }

        NoticeDocument document() {
            String retention = wording.render("retentionSentence." + version.getRetentionTrigger() + "." + version.getRetentionUnit(), values);
            NoticeSection contactSection = section(wording.text("notice.heading.contact"), List.of(),
                    List.of(contactText("publicName"), contactValue("name"), contactText("role"),
                            contactValue("phone"), contactValue("email"), contactValue("website")));

            List<NoticeSection> sections = new ArrayList<>();
            sections.add(section(version.getHeadingCode() == null ? null : wording.text("heading." + version.getHeadingCode()),
                    List.of(wording.render("notice.opening", values)), List.of()));
            sections.add(section(wording.text("notice.heading.purposes"), List.of(), List.of()));
            for (ConsentNoticePurpose purpose : tree.purposes()) sections.add(purposeSection(purpose));
            sections.add(section(wording.text("notice.heading.recipients"), List.of(wording.render("notice.recipients.intro", values)),
                    tree.recipients().stream().map(this::recipientSentence).toList()));
            sections.add(section(wording.text("notice.heading.retention"), List.of(retention), List.of()));
            sections.add(section(wording.text("notice.heading.withdrawal"), List.of(wording.render("notice.withdrawal", values)), List.of()));
            sections.add(section(wording.text("notice.heading.rights"), List.of(wording.render("notice.rights", values)), List.of()));
            sections.add(section(wording.text("notice.heading.complaints"), List.of(wording.render("notice.complaints", values)), List.of()));
            sections.add(contactSection);
            if (values.get("label") != null) sections.add(section(null, List.of(wording.render("notice.version", values)), List.of()));

            List<NoticeSection> withdrawalSections = List.of(
                    section(wording.text("withdrawalNotice.heading"), List.of(
                            wording.render("withdrawalNotice.stops", values),
                            retention,
                            wording.render("withdrawalNotice.notAffected", values),
                            wording.render("withdrawalNotice.consentAgain", values),
                            wording.render("withdrawalNotice.complaints", values)), List.of()),
                    contactSection);

            checkLawSentence(retention, sections, withdrawalSections);
            return NoticeDocument.of(sections, withdrawalSections);
        }

        /**
         * The notice and the withdrawal notice must each say that a law may require keeping information longer. A set
         * with a {@value #LAW_KEY} text (notice.v1 has one) must have that text inside the retention sentence, and the
         * retention sentence in both parts; a publish whose retention sentence lacks it is refused.
         * <p>
         * A set with no {@value #LAW_KEY} key keeps the behaviour from before the key existed: there is nothing to
         * compare against, so only the retention sentence itself is required in both parts, and its wording is trusted.
         */
        private void checkLawSentence(String retention, List<NoticeSection> sections, List<NoticeSection> withdrawalSections) {
            String law = wording.optionalText(LAW_KEY).map(text -> wording.render(LAW_KEY, values)).orElse(retention);
            if (law.isBlank() || !retention.contains(law) || !says(sections, law) || !says(withdrawalSections, law))
                throw new BadRequestError("Avni's wording set %s (%s) doesn't say that a law may require keeping information longer: " +
                        "its retention sentence for %s %s must include %s", wording.setName(), locale,
                        version.getRetentionTrigger(), version.getRetentionUnit(), wording.optionalText(LAW_KEY).isPresent() ? LAW_KEY : "it");
        }

        private static boolean says(List<NoticeSection> sections, String text) {
            return sections.stream().anyMatch(section -> section.paragraphs().stream().anyMatch(paragraph -> paragraph.contains(text)));
        }

        private String effect() {
            String code = version.getWithdrawalEffect();
            String phraseKey = "withdrawalEffectPhrase." + code;
            return wording.optionalText(phraseKey).isPresent()
                    ? wording.render(phraseKey, values)
                    : wording.render("withdrawalEffects." + code, values);
        }

        private NoticeSection purposeSection(ConsentNoticePurpose purpose) {
            Map<String, String> purposeValues = new HashMap<>(values);
            String categoryKey = "categorySentence." + purpose.getCategoryCode();
            if (wording.text(categoryKey).contains("{{conditions}}")) purposeValues.put("conditions", conditions(purpose));
            purposeValues.put("forms", wording.joinList(tree.linksOf(purpose).stream().map(this::formOf).toList()));
            purposeValues.put("items", wording.joinList(dataItems(purpose)));

            List<String> paragraphs = new ArrayList<>();
            paragraphs.add(wording.render(categoryKey, purposeValues));
            String detail = elementText(purpose.getDetail(), purpose.getTranslations(), "purpose", purpose.getName(), "detail");
            if (detail != null && !detail.isBlank()) paragraphs.add(detail);
            paragraphs.add(wording.render("notice.information", purposeValues));
            for (String tag : purpose.getTagCodes()) {
                if (Boolean.TRUE.equals(wording.tagAttribute(tag, "disclosure")))
                    paragraphs.add(wording.render("disclosureSentence." + tag, purposeValues));
            }
            return section(purposeName(purpose), paragraphs, List.of());
        }

        private String conditions(ConsentNoticePurpose purpose) {
            List<String> conditions = purpose.getTagCodes().stream()
                    .filter(tag -> "DOMAIN".equals(wording.tagAttribute(tag, "group")))
                    .map(tag -> wording.text("tags." + tag)).toList();
            if (conditions.isEmpty()) return wording.render("notice.conditionsFallback", values);
            // A category whose conditions all apply (managing hypertension and diabetes) says so with "and"; others offer them with "or"
            return "and".equals(wording.categoryAttribute(purpose.getCategoryCode(), "conditionsJoin"))
                    ? wording.joinAnd(conditions) : wording.joinOr(conditions);
        }

        private List<String> dataItems(ConsentNoticePurpose purpose) {
            List<String> items = new ArrayList<>();
            purpose.getDataItemCodes().forEach(code -> items.add(wording.text("dataItems." + code)));
            purpose.getOrgDataItemUuids().forEach(uuid -> {
                ConsentPersonalDataItem item = tree.orgDataItemsByUuid().get(uuid);
                if (item == null) throw new BadRequestError("Purpose \"%s\" uses \"%s\", which is not one of this organisation's data items", purpose.getName(), uuid);
                items.add(elementText(item.getName(), item.getTranslations(), "data item", item.getName(), "name"));
            });
            return items;
        }

        private String recipientSentence(ConsentNoticeRecipient recipient) {
            Map<String, String> recipientValues = new HashMap<>(values);
            recipientValues.put("names", elementText(recipient.getNames(), recipient.getTranslations(), "recipient", recipient.getNames(), "names"));
            Set<String> served = new HashSet<>(recipient.getPurposeUuids());
            recipientValues.put("purposes", wording.joinList(tree.purposes().stream()
                    .filter(purpose -> served.contains(purpose.getUuid())).map(this::purposeName).toList()));
            return wording.render("recipientSentence." + recipient.getTypeCode(), recipientValues);
        }

        private String purposeName(ConsentNoticePurpose purpose) {
            return elementText(purpose.getName(), purpose.getTranslations(), "purpose", purpose.getName(), "name");
        }

        private String formOf(ConsentNoticePurposeLink link) {
            if (link.getEncounterType() != null) return formName(link.getEncounterType().getName());
            if (link.getProgram() != null) return formName(link.getProgram().getName());
            return formName(link.getSubjectType() == null ? null : link.getSubjectType().getName());
        }

        /**
         * A subject type, programme or encounter type name through the organisation's own translations for the
         * language, else the name.
         */
        private String formName(String name) {
            if (name == null) return null;
            Object translated = formNames.get(name);
            return translated instanceof String text && !text.isBlank() ? text : name;
        }

        /**
         * An element's own text in English, or its translation in another language; a missing translation refuses.
         */
        private String elementText(String english, Map<String, Object> translations, String element, String elementName, String field) {
            if (locale == Locale.en || english == null || english.isBlank()) return english;
            Object text = translated(translations, field);
            if (text instanceof String s && !s.isBlank()) return s;
            throw new BadRequestError("The notice has no %s text for %s \"%s\" %s", locale, element, elementName, field);
        }

        private String contactText(String field) {
            if (locale == Locale.en) return contactValue(field);
            Object text = translated(contact.get("translations"), field);
            if (text instanceof String s && !s.isBlank()) return s;
            throw new BadRequestError("The notice has no %s text for the data protection contact %s", locale, field);
        }

        private String contactValue(String field) {
            return String.valueOf(contact.get(field)).trim();
        }

        private Object translated(Object translations, String field) {
            if (!(translations instanceof Map<?, ?> byLocale)) return null;
            if (!(byLocale.get(locale.name()) instanceof Map<?, ?> fields)) return null;
            if (!(fields.get(field) instanceof Map<?, ?> entry)) return null;
            return entry.get("text");
        }

        private static NoticeSection section(String heading, List<String> paragraphs, List<String> items) {
            return new NoticeSection(heading, paragraphs, items);
        }
    }
}
