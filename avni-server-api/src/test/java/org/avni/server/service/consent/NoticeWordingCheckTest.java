package org.avni.server.service.consent;

import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Locale;
import org.avni.server.domain.consent.ConsentTemplateSetLanguage;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.avni.server.service.consent.ConsentNoticeCodeCatalogue.*;
import static org.junit.Assert.*;

/**
 * A set that releases can be published from: notice.v1, with one thing wrong at a time.
 */
public class NoticeWordingCheckTest {
    /**
     * What a notice can do without: an effect's own phrase falls back to its label, the law sentence is optional, and
     * nothing is written from withdrawalNotice.kept.
     */
    private static final List<String> OPTIONAL = List.of("withdrawalEffectPhrase.", "notice.law", "withdrawalNotice.kept", "heading.");

    private JsonObject structure;
    private JsonObject english;
    private JsonObject hindi;

    @Before
    @SuppressWarnings("unchecked")
    public void setUp() {
        JsonObject set = TestConsentNoticeService.noticeV1();
        structure = new JsonObject((Map<String, Object>) set.get("structure"));
        english = new JsonObject((Map<String, Object>) ((Map<?, ?>) set.get("languages")).get("en"));
        hindi = new JsonObject(english);
    }

    @Test
    public void noticeV1HasNoGaps() {
        assertEquals(List.of(), gaps());
    }

    /**
     * Not in English either, so the rule that a key in one language is needed in all of them can't be what finds it.
     */
    @Test
    public void everyTextANoticeOrItsPageReadsIsRequiredInEveryLanguage() {
        for (String key : List.copyOf(english.keySet())) {
            if (OPTIONAL.stream().anyMatch(key::startsWith)) continue;
            Object text = english.remove(key);
            hindi.remove(key);

            assertEquals(List.of("en has no wording for " + key, "hi_IN has no wording for " + key), gaps());

            english.put(key, text);
            hindi.put(key, text);
        }
    }

    @Test
    public void aTextMissingFromOneLanguageOnlyIsNamedForThatLanguage() {
        hindi.remove("retentionSentence.PROJECT_END.MONTHS");
        hindi.put("withdrawalChannelPhrase.EMAIL", " ");

        assertEquals(List.of("hi_IN has no wording for retentionSentence.PROJECT_END.MONTHS", "hi_IN has no wording for withdrawalChannelPhrase.EMAIL"), gaps());
    }

    @Test
    public void aRetiredCodeStillNeedsItsTexts() {
        list(COLLECTION_METHODS).put("FAX", Map.of("group", "OLD_WAYS", "deprecatedIn", "notice.v2"));

        assertEquals(List.of("en has no wording for collectionMethodGroup.OLD_WAYS", "en has no wording for collectionMethodSentence.FAX",
                "en has no wording for collectionMethods.FAX"), gaps().subList(0, 3));
    }

    @Test
    public void aBlankTheServerDoesNotKnowIsNamedWithItsKey() {
        hindi.put("notice.opening", "{{orgName}} is asking.");
        english.put("withdrawalNotice.kept", "Kept for {{years}} years.");

        assertEquals(List.of("en uses {{years}} in withdrawalNotice.kept, which the server doesn't know how to fill",
                "hi_IN uses {{orgName}} in notice.opening, which the server doesn't know how to fill"), gaps());
    }

    @Test
    public void aBlanksOldNameIsRefusedSayingItsNewOne() {
        english.put("notice.rights", "We will reply within {{days}} days.");
        english.put("recipientSentence.GOVERNMENT", "The government ({{names}}), for: {{purposes}}.");

        assertEquals(List.of("en uses {{days}} in notice.rights, which is now called {{replyDays}}",
                "en uses {{names}} in recipientSentence.GOVERNMENT, which is now called {{recipientNames}}",
                "en uses {{purposes}} in recipientSentence.GOVERNMENT, which is now called {{recipientPurposes}}"), gaps());
    }

    @Test
    public void aBlankThatCannotBeFilledInItsTextIsNamed() {
        english.put("notice.opening", "{{org}} asks {{recipientNames}}.");
        english.put("notice.heading.rights", "Your rights with {{org}}");
        english.put("conditions.DIABETES", "Diabetes {{org}}");
        english.put("categories.SCREENING", "Screening {{org}}");
        english.put("notice.complaints", "Notice {{label}}");

        assertEquals(List.of("en uses {{org}} in categories.SCREENING, which can't be filled there",
                "en uses {{org}} in conditions.DIABETES, which can't be filled there",
                "en uses {{label}} in notice.complaints, which can't be filled there",
                "en uses {{org}} in notice.heading.rights, which can't be filled there",
                "en uses {{recipientNames}} in notice.opening, which can't be filled there"), gaps());
    }

    @Test
    public void aBlankNotWrittenProperlyIsNamed() {
        english.put("notice.opening", "{{org is asking.");
        english.put("notice.rights", "Reply in replyDays}} days.");

        assertEquals(List.of("en has a blank in notice.opening that isn't written as {{name}}",
                "en has a blank in notice.rights that isn't written as {{name}}"), gaps());
    }

    @Test
    public void aCategoryAndItsSentenceMustAgreeAboutConditions() {
        hindi.put("categorySentence.SCREENING", "We check your health.");
        english.put("categorySentence.NUTRITION", "We check {{conditions}}.");

        assertEquals(List.of("en uses {{conditions}} in categorySentence.NUTRITION, but the structure's categories.NUTRITION doesn't have conditions in its placeholders",
                "hi_IN doesn't use {{conditions}} in categorySentence.SCREENING, but the structure's categories.SCREENING has conditions in its placeholders"), gaps());
    }

    @Test
    public void everyRetentionSentenceMustSayTheLawSentence() {
        hindi.put("retentionSentence.LAST_VISIT.YEARS", "We keep it {{retentionPeriod}} years.");

        assertEquals(List.of("hi_IN doesn't say its notice.law text in retentionSentence.LAST_VISIT.YEARS"), gaps());

        english.remove("notice.law");
        hindi.remove("notice.law");
        assertEquals("a set without a law sentence is trusted, as a publish does", List.of(), gaps());
    }

    @Test
    public void everyCodeADomainSampleHoldsMustBeInItsList() {
        list(DOMAIN_SAMPLES).put("HEALTH", Map.of(
                "purposes", List.of(Map.of("category", "SCREENINGS", "dataItems", List.of("FULL_NAME", "NICKNAME"), "conditions", List.of("DIABETES", "HOME_VISITS"),
                        "collectionMethods", List.of("HOME_VISITS", "FAX"), "internalTags", List.of("SURVEY", "DIABETES"))),
                "recipients", List.of("HEALTH_PROVIDER", "TECH_PROVIDER"),
                "retention", Map.of("count", 5, "unit", "WEEKS", "trigger", "SOMEDAY"),
                "withdrawalChannels", List.of("PHONE", "PIGEON"), "withdrawalEffect", "STOP_EVERYTHING", "replyDays", 30));

        assertEquals(List.of("domainSamples.HEALTH uses SCREENINGS, which is not in categories",
                "domainSamples.HEALTH uses NICKNAME, which is not in dataItems",
                "domainSamples.HEALTH uses HOME_VISITS, which is not in conditions",
                "domainSamples.HEALTH uses FAX, which is not in collectionMethods",
                "domainSamples.HEALTH uses DIABETES, which is not in internalTags",
                "domainSamples.HEALTH uses TECH_PROVIDER, which is not in recipientTypes",
                "domainSamples.HEALTH uses SOMEDAY, which is not in retentionTriggers",
                "domainSamples.HEALTH uses WEEKS, which is not in retentionUnits",
                "domainSamples.HEALTH uses PIGEON, which is not in withdrawalChannels",
                "domainSamples.HEALTH uses STOP_EVERYTHING, which is not in withdrawalEffects"), gaps());
    }

    private List<String> gaps() {
        return ConsentTemplateSetService.releaseGaps(structure, List.of(language(Locale.en, english), language(Locale.hi_IN, hindi)));
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> list(String name) {
        return (Map<String, Object>) structure.get(name);
    }

    private static ConsentTemplateSetLanguage language(Locale locale, JsonObject content) {
        ConsentTemplateSetLanguage language = new ConsentTemplateSetLanguage();
        language.setLocale(locale);
        language.setContent(content);
        return language;
    }
}
