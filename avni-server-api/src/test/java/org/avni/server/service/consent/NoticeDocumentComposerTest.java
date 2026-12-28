package org.avni.server.service.consent;

import org.avni.server.dao.TranslationRepository;
import org.avni.server.dao.consent.ConsentTemplateSetLanguageRepository;
import org.avni.server.domain.*;
import org.avni.server.domain.Locale;
import org.avni.server.domain.consent.*;
import org.avni.server.service.OrganisationConfigService;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.util.BadRequestError;
import org.junit.Before;
import org.junit.Test;

import java.util.*;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The notice written from a draft like the Health sample, with notice.v1 as committed in avni-product-ops.
 */
public class NoticeDocumentComposerTest {
    private static final long ORG_ID = 1L;
    private static final String LABEL = "2026.1.0";

    private ConsentNoticeTreeService treeService;
    private ConsentTemplateSetLanguageRepository languageRepository;
    private OrganisationConfigService organisationConfigService;
    private TranslationRepository translationRepository;
    private NoticeDocumentComposer composer;
    private JsonObject english;
    private ConsentTemplateSet noticeV1;

    @Before
    public void setUp() {
        treeService = mock(ConsentNoticeTreeService.class);
        languageRepository = mock(ConsentTemplateSetLanguageRepository.class);
        organisationConfigService = mock(OrganisationConfigService.class);
        translationRepository = mock(TranslationRepository.class);
        composer = new NoticeDocumentComposer(treeService, languageRepository, organisationConfigService, translationRepository);

        JsonObject set = TestConsentNoticeService.noticeV1();
        noticeV1 = new ConsentTemplateSet();
        noticeV1.setName("notice.v1");
        noticeV1.setStructure(new JsonObject((Map<String, Object>) set.get("structure")));
        english = new JsonObject((Map<String, Object>) ((Map<?, ?>) set.get("languages")).get("en"));
        whenWording(Locale.en, english);
        when(organisationConfigService.getDataProtectionContact(any(Long.class))).thenReturn(contact());
    }

    @Test
    public void sectionsComeInTheCardsOrder() {
        NoticeDocument document = compose(tree());

        assertEquals(Arrays.asList("Before we register you", "What we collect and why", "Screening and early detection", "Referral and follow-up",
                        "Who we share it with", "How long we keep it", "Withdrawing consent", "Your rights", "Complaints", "Contact", null),
                document.sections().stream().map(NoticeSection::heading).toList());
        assertEquals(List.of("Asha Trust is asking for your permission to collect and use your personal information. Please listen carefully. You can say no."),
                document.sections().get(0).paragraphs());
        assertEquals(List.of(), document.sections().get(1).paragraphs());
    }

    @Test
    public void aDraftWithoutAHeadingOpensWithoutOne() {
        ConsentNoticeTree tree = tree();
        tree.version().setHeadingCode(null);

        assertNull(compose(tree).sections().get(0).heading());
    }

    @Test
    public void purposeSaysCategoryDetailFormsItemsThenCollectionMethods() {
        NoticeDocument document = compose(tree());

        assertEquals(List.of(
                "We check you for early signs of: Oral cancer or Breast cancer.",
                "Information: Full name, Age or date of birth, Phone number, Ration shop visits.",
                "We take photos as part of this."), section(document, "Screening and early detection").paragraphs());
        assertEquals(List.of(
                "If you need more care, we refer you to a doctor or hospital and stay in touch to see how you are.",
                "We may refer you to the district hospital.",
                "Information: Full name, Phone number.",
                "We may call you about this.",
                "We may visit your home about this."), section(document, "Referral and follow-up").paragraphs());
    }

    @Test
    public void conditionsComeFromTheConditionsListOnly() {
        ConsentNoticeTree tree = tree();
        tree.purposes().get(0).setConditionCodes(List.of("ORAL_CANCER"));
        tree.purposes().get(0).setInternalTagCodes(List.of("SCREENING"));

        assertEquals("We check you for early signs of: Oral cancer.", section(compose(tree), "Screening and early detection").paragraphs().get(0));
    }

    @Test
    public void aCategoryWhoseConditionsAllApplyJoinsThemWithAnd() {
        ConsentNoticeTree tree = tree();
        tree.purposes().get(0).setCategoryCode("CHRONIC_CARE");
        tree.purposes().get(0).setConditionCodes(List.of("HYPERTENSION", "DIABETES"));
        tree.purposes().get(1).setCategoryCode("COUNSELLING");
        tree.purposes().get(1).setConditionCodes(List.of("HYPERTENSION", "ORAL_CANCER", "DIABETES"));

        NoticeDocument document = compose(tree);

        assertEquals("We help you manage: Hypertension and Diabetes, and check on you regularly.",
                section(document, "Screening and early detection").paragraphs().get(0));
        assertEquals("We give you advice and information about: Hypertension, Oral cancer and Diabetes.",
                section(document, "Referral and follow-up").paragraphs().get(0));
    }

    @Test
    public void aCategoryWithoutConditionsJoinJoinsItsConditionsWithOr() {
        ConsentNoticeTree tree = tree();
        tree.purposes().get(0).setConditionCodes(List.of("ORAL_CANCER", "BREAST_CANCER", "CERVICAL_CANCER"));

        assertEquals("We check you for early signs of: Oral cancer, Breast cancer or Cervical cancer.",
                section(compose(tree), "Screening and early detection").paragraphs().get(0));
    }

    @Test
    public void conditionsFallBackWhenThePurposeNamesNone() {
        ConsentNoticeTree tree = tree();
        tree.purposes().get(0).setConditionCodes(List.of());

        assertEquals("We check you for early signs of: health problems.",
                section(compose(tree), "Screening and early detection").paragraphs().get(0));
    }

    @Test
    public void internalTagsNeverReachTheNotice() {
        ConsentNoticeTree tree = tree();
        tree.purposes().get(0).setCollectionMethodCodes(List.of());
        tree.purposes().get(0).setInternalTagCodes(List.of("HEALTH_DATA", "DOCUMENT_SCANNED"));

        assertEquals(2, section(compose(tree), "Screening and early detection").paragraphs().size());
    }

    @Test
    public void aCollectionMethodsSentenceCanNameTheStaff() {
        ConsentNoticeTree tree = tree();
        tree.purposes().get(0).setCollectionMethodCodes(List.of("AUTOMATIC_RISK_SCORE"));

        assertEquals("The app works out a risk score from your answers. Your ASHA checks it.",
                section(compose(tree), "Screening and early detection").paragraphs().get(2));
    }

    @Test
    public void formsAreNamedWithTheOrganisationsTranslations() {
        // notice.v1 names no forms since it dropped notice.covers; a set that fills {{forms}} still gets them translated
        english.put("notice.information", "Information from {{forms}}: {{dataItems}}.");
        Translation translation = new Translation();
        translation.setLanguage(Locale.en);
        translation.setTranslationJson(new JsonObject(Map.of("Pregnancy", "Pregnancy programme", "Person", " ")));
        when(translationRepository.findByOrganisationIdAndLanguage(ORG_ID, Locale.en)).thenReturn(translation);

        NoticeDocument document = compose(tree());

        assertEquals("Information from Pregnancy programme: Full name, Phone number.", section(document, "Referral and follow-up").paragraphs().get(2));
        assertEquals("a blank translation is no translation", "Information from Person, Screening: Full name, Age or date of birth, Phone number, Ration shop visits.",
                section(document, "Screening and early detection").paragraphs().get(1));
    }

    @Test
    public void noParagraphSaysWhichFormsAPurposeCovers() {
        for (NoticeSection section : compose(tree()).sections())
            for (String paragraph : section.paragraphs()) assertFalse(paragraph, paragraph.startsWith("This covers"));
    }

    @Test
    public void organisationDataItemsFollowAvnisItems() {
        assertTrue(section(compose(tree()), "Screening and early detection").paragraphs()
                .contains("Information: Full name, Age or date of birth, Phone number, Ration shop visits."));
    }

    @Test
    public void recipientSentencesFillNamesAndPurposes() {
        NoticeSection recipients = section(compose(tree()), "Who we share it with");

        assertEquals(List.of("We share your information only with:"), recipients.paragraphs());
        assertEquals(List.of(
                "Doctors, hospitals and clinics we refer you to, so they can treat you (District hospital).",
                "The government department (Health Department), for: Screening and early detection."), recipients.items());
    }

    @Test
    public void aRecipientServingTwoPurposesNamesThemInPurposeOrder() {
        ConsentNoticeTree tree = tree();
        ConsentNoticeRecipient government = tree.recipients().get(1);
        government.setPurposeUuids(List.of("purpose-2", "purpose-1"));

        assertEquals("The government department (Health Department), for: Screening and early detection, Referral and follow-up.",
                section(compose(tree), "Who we share it with").items().get(1));
    }

    @Test
    public void retentionUsesTheTriggerAndUnitSentenceAndEndsWithTheLawClause() {
        List<String> paragraphs = section(compose(tree()), "How long we keep it").paragraphs();

        assertEquals(List.of("We keep your information for 5 years after your last visit. After that we delete it, unless a law requires us to keep it longer."), paragraphs);
        assertTrue(paragraphs.get(paragraphs.size() - 1).endsWith("unless a law requires us to keep it longer."));
    }

    @Test
    public void withdrawalAndRightsListTheChannelsWithTheStaffTerm() {
        NoticeDocument document = compose(tree());

        assertEquals("You can withdraw your consent at any time, and it is as easy as giving it: tell your ASHA or call us. " +
                        "If you withdraw, we will stop collecting new information and stop the services that need it. Care you have already received is not affected.",
                section(document, "Withdrawing consent").paragraphs().get(0));
        String rights = section(document, "Your rights").paragraphs().get(0);
        assertTrue(rights, rights.endsWith("To do this: tell your ASHA or call us. We will reply within 30 days."));
    }

    @Test
    public void threeChannelsAreJoinedWithCommasAndOr() {
        ConsentNoticeTree tree = tree();
        tree.version().setWithdrawalChannels(List.of("FIELD_WORKER", "PHONE", "EMAIL"));

        assertTrue(section(compose(tree), "Withdrawing consent").paragraphs().get(0).contains(": tell your ASHA, call us or email us."));
    }

    @Test
    public void theEffectUsesTheLowerCasePhraseWhenTheSetHasOne() {
        String withdrawal = section(compose(tree()), "Withdrawing consent").paragraphs().get(0);

        assertTrue(withdrawal, withdrawal.contains("we will stop collecting new information and stop the services that need it."));
    }

    @Test
    public void theEffectFallsBackToTheOptionLabelInAnOlderSet() {
        english.remove("withdrawalEffectPhrase.STOP_NEW_AND_SERVICES");
        english.remove("withdrawalEffectPhrase.STOP_NEW_ONLY");

        String withdrawal = section(compose(tree()), "Withdrawing consent").paragraphs().get(0);

        assertTrue(withdrawal, withdrawal.contains("we will Stop collecting new information and stop the services that need it."));
    }

    @Test
    public void complaintsSayHowToComplain() {
        assertEquals(List.of("If you have a complaint, contact us first. If you are not happy with our reply, you can complain to the Data Protection Board of India."),
                section(compose(tree()), "Complaints").paragraphs());
    }

    @Test
    public void contactSectionListsTheContact() {
        NoticeSection contact = section(compose(tree()), "Contact");

        assertEquals(List.of(), contact.paragraphs());
        assertEquals(List.of("Asha Trust", "Ravi Kumar", "Data Protection Officer", "+919876543210", "dpo@ashatrust.org", "https://ashatrust.org"), contact.items());
    }

    @Test
    public void versionLineNamesLabelAndOrganisation() {
        List<NoticeSection> sections = compose(tree()).sections();
        NoticeSection last = sections.get(sections.size() - 1);

        assertNull(last.heading());
        assertEquals(List.of("Notice version 2026.1.0 · Asha Trust"), last.paragraphs());
    }

    @Test
    public void aDraftWithoutALabelComposesForPreviewWithoutAVersionLine() {
        ConsentNoticeTree tree = tree();
        when(treeService.read(tree.version())).thenReturn(tree);

        NoticeDocument document = composer.compose(tree.version(), Locale.en);

        assertEquals("Contact", document.sections().get(document.sections().size() - 1).heading());
    }

    @Test
    public void noSectionHasNullLists() {
        for (NoticeSection section : compose(tree()).sections()) {
            assertNotNull(section.paragraphs());
            assertNotNull(section.items());
        }
    }

    @Test
    public void missingWordingKeyIsRefusedNamingIt() {
        english.remove("notice.rights");

        BadRequestError error = assertThrows(BadRequestError.class, () -> compose(tree()));

        assertEquals("Avni's wording set notice.v1 has no en text for notice.rights", error.getMessage());
    }

    @Test
    public void unknownPlaceholderInTheWordingIsRefused() {
        english.put("notice.opening", "{{orgName}} asks");

        BadRequestError error = assertThrows(BadRequestError.class, () -> compose(tree()));

        assertEquals("Avni's wording set notice.v1 (en) uses {{orgName}} in notice.opening, which the server doesn't know how to fill", error.getMessage());
    }

    @Test
    public void aKnownPlaceholderWhereItCantBeFilledIsRefused() {
        english.put("notice.opening", "{{org}} keeps it for {{unit}}");

        BadRequestError error = assertThrows(BadRequestError.class, () -> compose(tree()));

        assertEquals("Avni's wording set notice.v1 (en) uses {{unit}} in notice.opening, which can't be filled there", error.getMessage());
    }

    @Test
    public void aLanguageTheSetDoesNotHaveIsRefused() {
        ConsentNoticeTree tree = tree();
        when(treeService.read(tree.version())).thenReturn(tree);

        BadRequestError error = assertThrows(BadRequestError.class, () -> composer.compose(tree.version(), LABEL, Locale.ka_IN));

        assertEquals("Avni's wording set notice.v1 has no ka_IN wording", error.getMessage());
    }

    @Test
    public void anIncompleteContactIsRefused() {
        Map<String, Object> contact = contact();
        contact.remove("email");
        when(organisationConfigService.getDataProtectionContact(any(Long.class))).thenReturn(contact);

        BadRequestError error = assertThrows(BadRequestError.class, () -> compose(tree()));

        assertEquals("The data protection contact is missing: email", error.getMessage());
    }

    @Test
    public void withdrawalNoticeSaysWhatStopsWhatIsKeptWhatIsUnaffectedHowToConsentAgainAndHowToComplain() {
        NoticeDocument document = compose(tree());

        assertEquals(Arrays.asList("Withdrawing your consent", "Contact"), document.withdrawalSections().stream().map(NoticeSection::heading).toList());
        assertEquals(List.of(
                "If you withdraw, we will stop collecting new information and stop the services that need it.",
                "We keep your information for 5 years after your last visit. After that we delete it, unless a law requires us to keep it longer.",
                "Care you have already received, and anything we did with your information before you withdrew, is not affected.",
                "You can give your consent again at any time.",
                "If you have a complaint, contact us first. If you are not happy with our reply, you can complain to the Data Protection Board of India."),
                document.withdrawalSections().get(0).paragraphs());
        assertEquals("what is kept is the notice's own retention sentence",
                section(document, "How long we keep it").paragraphs().get(0), document.withdrawalSections().get(0).paragraphs().get(1));
        assertEquals(section(document, "Contact"), document.withdrawalSections().get(1));
    }

    @Test
    public void theWithdrawalNoticeUsesTheOptionLabelInAnOlderSet() {
        english.remove("withdrawalEffectPhrase.STOP_NEW_AND_SERVICES");
        ConsentNoticeTree tree = tree();

        assertEquals("If you withdraw, we will Stop collecting new information and stop the services that need it.",
                compose(tree).withdrawalSections().get(0).paragraphs().get(0));
    }

    @Test
    public void theLawSentenceAlwaysAppearsInBothParts() {
        for (String trigger : List.of("LAST_VISIT", "PROGRAMME_EXIT", "REGISTRATION", "PROJECT_END")) {
            for (String unit : List.of("MONTHS", "YEARS")) {
                ConsentNoticeTree tree = tree();
                tree.version().setRetentionTrigger(trigger);
                tree.version().setRetentionUnit(unit);
                tree.version().setRetentionCount(24);

                NoticeDocument document = compose(tree);

                String law = "unless a law requires us to keep it longer.";
                assertTrue(trigger + " " + unit, section(document, "How long we keep it").paragraphs().get(0).endsWith(law));
                assertTrue(trigger + " " + unit, document.withdrawalSections().get(0).paragraphs().get(1).endsWith(law));
            }
        }
    }

    @Test
    public void aRetentionSentenceWithoutTheSetsLawSentenceIsRefused() {
        assertEquals("unless a law requires us to keep it longer", english.get("notice.law"));
        compose(tree());

        english.put("retentionSentence.LAST_VISIT.YEARS", "We keep your information for {{retentionPeriod}} years after your last visit.");
        BadRequestError error = assertThrows(BadRequestError.class, () -> compose(tree()));

        assertEquals("Avni's wording set notice.v1 (en) doesn't say that a law may require keeping information longer: " +
                "its retention sentence for LAST_VISIT YEARS must include notice.law", error.getMessage());
    }

    @Test
    public void aSetWithoutALawSentenceIsPublishedAsItWasBeforeNoticeLaw() {
        english.remove("notice.law");
        english.put("retentionSentence.LAST_VISIT.YEARS", "We keep your information for {{retentionPeriod}} years after your last visit.");

        NoticeDocument document = compose(tree());

        assertEquals(List.of("We keep your information for 5 years after your last visit."), section(document, "How long we keep it").paragraphs());
        assertEquals("We keep your information for 5 years after your last visit.", document.withdrawalSections().get(0).paragraphs().get(1));
    }

    @Test
    public void aRetentionTheSetHasNoSentenceForIsRefusedNamingTheKey() {
        ConsentNoticeTree tree = tree();
        tree.version().setRetentionUnit("WEEKS");

        BadRequestError error = assertThrows(BadRequestError.class, () -> compose(tree));

        assertEquals("Avni's wording set notice.v1 has no en text for retentionSentence.LAST_VISIT.WEEKS", error.getMessage());
    }

    /**
     * What NoticeText says can be filled in a text is what the notice fills there, so the release check, which reads the
     * same list, can't pass a set that a publish then refuses.
     */
    @Test
    public void everyBlankNoticeTextAllowsInATextIsFilledThere() {
        ConsentNoticeCodeCatalogue catalogue = ConsentNoticeCodeCatalogue.of("notice.v1", noticeV1.getStructure(), english);
        Set<String> read = new HashSet<>();
        for (NoticeText text : NoticeText.values()) {
            for (String key : text.keys(catalogue)) {
                assertTrue(key, english.containsKey(key));
                assertTrue("two texts share the key " + key, read.add(key));
                // The law sentence must stay as it is inside each retention sentence
                if (text != NoticeText.LAW)
                    english.put(key, english.get(key) + text.blanks().stream().map(blank -> " {{" + blank + "}}").collect(java.util.stream.Collectors.joining()));
            }
        }

        for (String category : catalogue.codesOf(ConsentNoticeCodeCatalogue.CATEGORIES)) {
            for (String recipientType : catalogue.codesOf(ConsentNoticeCodeCatalogue.RECIPIENT_TYPES)) {
                ConsentNoticeTree tree = tree();
                tree.version().setWithdrawalChannels(List.copyOf(catalogue.codesOf(ConsentNoticeCodeCatalogue.WITHDRAWAL_CHANNELS)));
                tree.purposes().get(0).setCategoryCode(category);
                tree.purposes().get(0).setCollectionMethodCodes(List.copyOf(catalogue.codesOf(ConsentNoticeCodeCatalogue.COLLECTION_METHODS)));
                tree.purposes().get(1).setCategoryCode(category);
                tree.recipients().get(0).setTypeCode(recipientType);

                String text = compose(tree).toJson().toString();

                assertFalse(text, text.contains("{{"));
            }
        }
    }

    @Test
    public void aBlankATextDoesNotAllowIsRefusedEvenWhenItsValueIsAtHand() {
        english.put("notice.information", "Information: {{dataItems}}, about {{conditions}}.");
        ConsentNoticeTree tree = tree();
        tree.purposes().get(1).setCategoryCode("SCREENING");

        BadRequestError error = assertThrows(BadRequestError.class, () -> compose(tree));

        assertEquals("Avni's wording set notice.v1 (en) uses {{conditions}} in notice.information, which can't be filled there", error.getMessage());
    }

    @Test
    public void everyDocumentIsPlainText() {
        NoticeDocument document = compose(tree());
        List<NoticeSection> all = new ArrayList<>(document.sections());
        all.addAll(document.withdrawalSections());
        for (NoticeSection section : all) {
            assertNotNull(section.paragraphs());
            assertNotNull(section.items());
            List<String> texts = new ArrayList<>(section.paragraphs());
            texts.addAll(section.items());
            if (section.heading() != null) texts.add(section.heading());
            for (String text : texts) {
                assertFalse(text, text.matches("(?s).*<[A-Za-z/].*"));
                assertFalse(text, text.contains("**"));
                assertFalse(text, text.startsWith("#"));
                assertFalse(text, text.matches("(?s).*\\[[^\\]]*\\]\\(.*"));
                assertFalse(text, text.contains("{{"));
                assertFalse(text, text.contains("}}"));
            }
        }
    }

    /**
     * The phone draws notice text as plain text (avni-client#2276), so what an implementer typed is shown as typed:
     * markup is neither stripped nor interpreted.
     */
    @Test
    public void whatTheImplementerTypedIsCopiedAsTyped() {
        ConsentNoticeTree tree = tree();
        tree.purposes().get(0).setName("<b>Screening</b>");
        tree.purposes().get(1).setName("**Referral**");
        tree.purposes().get(1).setDetail("<i>We may</i> refer you to **the district hospital**.");
        tree.recipients().get(1).setNames("<b>Health</b> **Department**");
        tree.orgDataItemsByUuid().get("item-1").setName("**Ration** <u>shop</u> visits");
        Map<String, Object> contact = contact();
        contact.put("name", "<b>Ravi</b> **Kumar**");
        when(organisationConfigService.getDataProtectionContact(any(Long.class))).thenReturn(contact);

        NoticeDocument document = compose(tree);

        assertEquals("<b>Screening</b>", document.sections().get(2).heading());
        assertEquals("**Referral**", document.sections().get(3).heading());
        assertEquals("<i>We may</i> refer you to **the district hospital**.", document.sections().get(3).paragraphs().get(1));
        assertEquals("Information: Full name, Age or date of birth, Phone number, **Ration** <u>shop</u> visits.", document.sections().get(2).paragraphs().get(1));
        assertEquals("The government department (<b>Health</b> **Department**), for: <b>Screening</b>.",
                section(document, "Who we share it with").items().get(1));
        assertEquals("<b>Ravi</b> **Kumar**", section(document, "Contact").items().get(1));
    }

    @Test
    public void documentJsonIsWhatThePhoneReads() {
        JsonObject json = compose(tree()).toJson();

        assertEquals(List.of("hash", "sections", "withdrawalSections"), json.keySet().stream().sorted().toList());
        Map<?, ?> first = (Map<?, ?>) ((List<?>) json.get("sections")).get(0);
        assertEquals(List.of("heading", "items", "paragraphs"), first.keySet().stream().map(String::valueOf).sorted().toList());
    }

    @Test
    public void sameInputGivesTheSameTextAndHash() {
        NoticeDocument first = compose(tree());
        NoticeDocument second = compose(tree());

        assertEquals(first, second);
        assertEquals(first.hash(), second.hash());
        assertTrue(first.hash(), first.hash().matches("^[0-9a-f]{64}$"));
    }

    @Test
    public void sameDraftInTwoOrganisationsGivesTheSameTextAndHash() {
        NoticeDocument ours = compose(tree(1L, 100L, "version-1"));
        NoticeDocument theirs = compose(tree(2L, 900L, "version-9"));

        assertEquals(ours.toJson(), theirs.toJson());
        assertEquals(ours.hash(), theirs.hash());
    }

    @Test
    public void hashChangesWhenOneWordChanges() {
        NoticeDocument before = compose(tree());
        ConsentNoticeTree tree = tree();
        tree.recipients().get(0).setNames("District hospitals");

        assertNotEquals(before.hash(), compose(tree).hash());
    }

    @Test
    public void otherLanguageUsesTheOrganisationsTranslations() {
        hindiWording();
        Translation translation = new Translation();
        translation.setLanguage(Locale.hi_IN);
        translation.setTranslationJson(new JsonObject(Map.of("Person", "व्यक्ति", "Pregnancy", "गर्भावस्था")));
        when(translationRepository.findByOrganisationIdAndLanguage(ORG_ID, Locale.hi_IN)).thenReturn(translation);
        ConsentNoticeTree tree = hindiTree();
        when(treeService.read(tree.version())).thenReturn(tree);

        NoticeDocument document = composer.compose(tree.version(), LABEL, Locale.hi_IN);

        assertEquals("हि Before we register you", document.sections().get(0).heading());
        assertEquals("हि आशा ट्रस्ट is asking for your permission to collect and use your personal information. Please listen carefully. You can say no.",
                document.sections().get(0).paragraphs().get(0));
        NoticeSection referral = section(document, "रेफ़रल");
        assertEquals("हम आपको ज़िला अस्पताल भेज सकते हैं।", referral.paragraphs().get(1));
        assertTrue(section(document, "जांच").paragraphs().contains("हि Information: हि Full name; हि Age or date of birth; हि Phone number; राशन की दुकान."));
        assertTrue(section(document, "हि Withdrawing consent").paragraphs().get(0).contains("हि tell your आशा"));
        assertEquals(List.of("हि Notice version 2026.1.0 · आशा ट्रस्ट"), document.sections().get(document.sections().size() - 1).paragraphs());
        assertEquals(List.of("आशा ट्रस्ट", "Ravi Kumar", "डेटा सुरक्षा अधिकारी", "+919876543210", "dpo@ashatrust.org", "https://ashatrust.org"),
                section(document, "हि Contact").items());
    }

    @Test
    public void otherLanguageWithoutATranslationIsRefusedNamingIt() {
        hindiWording();
        ConsentNoticeTree tree = hindiTree();
        tree.purposes().get(1).setTranslations(hindi("detail", "हम आपको ज़िला अस्पताल भेज सकते हैं।", "We may refer you to the district hospital."));
        when(treeService.read(tree.version())).thenReturn(tree);

        BadRequestError error = assertThrows(BadRequestError.class, () -> composer.compose(tree.version(), LABEL, Locale.hi_IN));

        assertEquals("The notice has no hi_IN text for purpose \"Referral and follow-up\" name", error.getMessage());
    }

    @Test
    public void otherLanguageWithoutTheContactsTranslationIsRefusedNamingIt() {
        hindiWording();
        ConsentNoticeTree tree = hindiTree();
        when(treeService.read(tree.version())).thenReturn(tree);
        when(organisationConfigService.getDataProtectionContact(any(Long.class))).thenReturn(contact());

        BadRequestError error = assertThrows(BadRequestError.class, () -> composer.compose(tree.version(), LABEL, Locale.hi_IN));

        assertEquals("The notice has no hi_IN text for the data protection contact publicName", error.getMessage());
    }

    /**
     * Hindi wording that is notice.v1's English marked "हि ", the blanks kept, with Hindi's own list words.
     */
    private void hindiWording() {
        JsonObject hindi = new JsonObject();
        english.forEach((key, value) -> hindi.put(key, value instanceof String text ? "हि " + text : value));
        hindi.put("list.separator", "; ");
        hindi.put("list.join.or", "{{first}} या {{last}}");
        hindi.put("notice.law", english.get("notice.law")); // marked only at the start, so it sits inside the marked retention sentence
        whenWording(Locale.hi_IN, hindi);
        Map<String, Object> contact = contact();
        contact.put("translations", Map.of("hi_IN", Map.of(
                "publicName", hindiText("आशा ट्रस्ट", "Asha Trust"),
                "role", hindiText("डेटा सुरक्षा अधिकारी", "Data Protection Officer"),
                "staffTerm", hindiText("आशा", "ASHA"))));
        when(organisationConfigService.getDataProtectionContact(any(Long.class))).thenReturn(contact);
    }

    private ConsentNoticeTree hindiTree() {
        ConsentNoticeTree tree = tree();
        tree.purposes().get(0).setTranslations(hindi("name", "जांच", "Screening and early detection"));
        JsonObject referral = hindi("name", "रेफ़रल", "Referral and follow-up");
        ((Map<String, Object>) referral.get("hi_IN")).put("detail", hindiText("हम आपको ज़िला अस्पताल भेज सकते हैं।", "We may refer you to the district hospital."));
        tree.purposes().get(1).setTranslations(referral);
        tree.recipients().get(0).setTranslations(hindi("names", "ज़िला अस्पताल", "District hospital"));
        tree.recipients().get(1).setTranslations(hindi("names", "स्वास्थ्य विभाग", "Health Department"));
        tree.orgDataItemsByUuid().get("item-1").setTranslations(hindi("name", "राशन की दुकान", "Ration shop visits"));
        return tree;
    }

    private static JsonObject hindi(String field, String text, String source) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put(field, hindiText(text, source));
        return new JsonObject().with("hi_IN", fields);
    }

    private static Map<String, Object> hindiText(String text, String source) {
        return Map.of("text", text, "source", source);
    }

    NoticeDocument compose(ConsentNoticeTree tree) {
        when(treeService.read(tree.version())).thenReturn(tree);
        return composer.compose(tree.version(), LABEL, Locale.en);
    }

    void whenWording(Locale locale, JsonObject content) {
        ConsentTemplateSetLanguage language = new ConsentTemplateSetLanguage();
        language.setTemplateSet(noticeV1);
        language.setLocale(locale);
        language.setContent(content);
        when(languageRepository.findByTemplateSetAndLocale(eq(noticeV1), eq(locale))).thenReturn(language);
    }

    static NoticeSection section(NoticeDocument document, String heading) {
        return document.sections().stream().filter(section -> heading.equals(section.heading())).findFirst()
                .orElseThrow(() -> new AssertionError("No section " + heading));
    }

    static Map<String, Object> contact() {
        Map<String, Object> contact = new LinkedHashMap<>();
        contact.put("publicName", "Asha Trust");
        contact.put("role", "Data Protection Officer");
        contact.put("name", "Ravi Kumar");
        contact.put("phone", "+919876543210");
        contact.put("email", "dpo@ashatrust.org");
        contact.put("staffTerm", "ASHA");
        contact.put("website", "https://ashatrust.org");
        return contact;
    }

    /**
     * Like the Health sample, plus one organisation data item, a detail, a programme link and a GOVERNMENT recipient
     * serving one purpose. Ids and uuids are given so a second tree can differ only in them.
     */
    ConsentNoticeTree tree() {
        return tree(ORG_ID, 100L, "version-1");
    }

    ConsentNoticeTree tree(long organisationId, long idBase, String versionUuid) {
        SubjectType person = new SubjectType();
        person.setId(idBase + 1);
        person.setName("Person");
        EncounterType screening = new EncounterType();
        screening.setId(idBase + 2);
        screening.setName("Screening");
        Program pregnancy = new Program();
        pregnancy.setId(idBase + 3);
        pregnancy.setName("Pregnancy");

        ConsentNoticeVersion version = new ConsentNoticeVersion();
        version.setId(idBase);
        version.setUuid(versionUuid);
        version.setOrganisationId(organisationId);
        version.setSubjectType(person);
        version.setTemplateSet(noticeV1);
        version.setVersionOrder(1);
        version.setDomain("HEALTH");
        version.setHeadingCode("BEFORE_WE_REGISTER_YOU");
        version.setRetentionCount(5);
        version.setRetentionUnit("YEARS");
        version.setRetentionTrigger("LAST_VISIT");
        version.setWithdrawalChannels(List.of("FIELD_WORKER", "PHONE"));
        version.setWithdrawalEffect("STOP_NEW_AND_SERVICES");
        version.setReplyDays(30);

        ConsentPersonalDataItem rationShop = new ConsentPersonalDataItem();
        rationShop.setId(idBase + 4);
        rationShop.setUuid("item-1");
        rationShop.setName("Ration shop visits");

        ConsentNoticePurpose screeningPurpose = purpose(version, idBase + 5, "purpose-1", "Screening and early detection", "SCREENING", null, 1,
                List.of("FULL_NAME", "AGE_OR_DATE_OF_BIRTH", "PHONE_NUMBER"), List.of("item-1"),
                List.of("ORAL_CANCER", "BREAST_CANCER"), List.of("PHOTOS_TAKEN"), List.of("SCREENING", "HEALTH_DATA"));
        ConsentNoticePurpose referral = purpose(version, idBase + 6, "purpose-2", "Referral and follow-up", "REFERRAL_FOLLOWUP",
                "We may refer you to the district hospital.", 2, List.of("FULL_NAME", "PHONE_NUMBER"), List.of(),
                List.of(), List.of("PHONE_CALLS", "HOME_VISITS"), List.of("REFERRAL"));

        Map<String, List<ConsentNoticePurposeLink>> links = new LinkedHashMap<>();
        links.put("purpose-1", List.of(link(screeningPurpose, idBase + 7, person, null, null, 1), link(screeningPurpose, idBase + 8, null, null, screening, 2)));
        links.put("purpose-2", List.of(link(referral, idBase + 9, null, pregnancy, null, 1)));

        List<ConsentNoticeRecipient> recipients = List.of(
                recipient(version, idBase + 10, "HEALTH_PROVIDER", "District hospital", List.of("purpose-2"), 1),
                recipient(version, idBase + 11, "GOVERNMENT", "Health Department", List.of("purpose-1"), 2));
        return new ConsentNoticeTree(version, List.of(screeningPurpose, referral), links, recipients, Map.of("item-1", rationShop));
    }

    private static ConsentNoticePurpose purpose(ConsentNoticeVersion version, long id, String uuid, String name, String category, String detail,
                                                int displayOrder, List<String> items, List<String> orgItems,
                                                List<String> conditions, List<String> collectionMethods, List<String> internalTags) {
        ConsentNoticePurpose purpose = new ConsentNoticePurpose();
        purpose.setId(id);
        purpose.setUuid(uuid);
        purpose.setConsentNoticeVersion(version);
        purpose.setName(name);
        purpose.setCategoryCode(category);
        purpose.setDetail(detail);
        purpose.setDisplayOrder(displayOrder);
        purpose.setDataItemCodes(items);
        purpose.setOrgDataItemUuids(orgItems);
        purpose.setConditionCodes(conditions);
        purpose.setCollectionMethodCodes(collectionMethods);
        purpose.setInternalTagCodes(internalTags);
        return purpose;
    }

    private static ConsentNoticePurposeLink link(ConsentNoticePurpose purpose, long id, SubjectType subjectType, Program program,
                                                 EncounterType encounterType, int displayOrder) {
        ConsentNoticePurposeLink link = new ConsentNoticePurposeLink();
        link.setId(id);
        link.setPurpose(purpose);
        link.setSubjectType(subjectType);
        link.setProgram(program);
        link.setEncounterType(encounterType);
        link.setDisplayOrder(displayOrder);
        return link;
    }

    private static ConsentNoticeRecipient recipient(ConsentNoticeVersion version, long id, String type, String names, List<String> purposeUuids,
                                                    int displayOrder) {
        ConsentNoticeRecipient recipient = new ConsentNoticeRecipient();
        recipient.setId(id);
        recipient.setConsentNoticeVersion(version);
        recipient.setTypeCode(type);
        recipient.setNames(names);
        recipient.setPurposeUuids(purposeUuids);
        recipient.setDisplayOrder(displayOrder);
        return recipient;
    }
}
