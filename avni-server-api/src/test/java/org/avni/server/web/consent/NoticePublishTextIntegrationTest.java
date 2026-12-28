package org.avni.server.web.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.dao.consent.ConsentNoticeVersionRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.factory.access.TestGroupBuilder;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.OrganisationConfigService;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.avni.server.service.consent.ConsentNoticeTreeService;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.RecipientContract;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.util.*;

import static org.junit.Assert.*;

/**
 * Publishing writes the notice's real text, from a draft started from the Health sample and notice.v1 as committed in
 * avni-product-ops (src/test/resources/consent/notice-v1-test.json).
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class NoticePublishTextIntegrationTest extends AbstractControllerIntegrationTest {
    private static final String ROUTE = "/web/consentNoticeVersion";

    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private OrganisationConfigService organisationConfigService;
    @Autowired
    private ConsentNoticeTreeService treeService;
    @Autowired
    private ConsentNoticeVersionRepository versionRepository;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TestDataSetupService.TestOrganisationData organisationData;
    private SubjectType person;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        testConsentNoticeService.releaseNoticeV1(null);
        organisationData = testDataSetupService.setupOrganisation("noticetexta");
        person = organisationWithPerson(organisationData);
    }

    @Test
    public void publishWritesTheNoticeInEnglish() throws Exception {
        String draftUuid = healthSampleDraft();

        publish(draftUuid, 200);

        Map<String, Object> row = noticeRow(organisationData);
        Map<?, ?> documents = mapper.readValue(row.get("documents").toString(), Map.class);
        assertEquals(List.of("en"), List.copyOf(documents.keySet()));
        Map<?, ?> english = (Map<?, ?>) documents.get("en");
        String opening = (String) ((List<?>) section(english, "sections", 0).get("paragraphs")).get(0);
        assertTrue(opening, opening.startsWith("Asha Trust "));
        assertEquals("Withdrawing your consent", section(english, "withdrawalSections", 0).get("heading"));
        assertEquals(List.of("en"), mapper.readValue(row.get("complete_languages").toString(), List.class));
    }

    /**
     * The whole English text the Health sample publishes, so a reader can see it here.
     */
    @Test
    public void theHealthSamplePublishesThisText() throws Exception {
        publish(healthSampleDraft(), 200);

        Map<?, ?> english = (Map<?, ?>) mapper.readValue(noticeRow(organisationData).get("documents").toString(), Map.class).get("en");
        List<String> contact = List.of("Asha Trust", "Ravi Kumar", "Data Protection Officer", "+919876543210", "dpo@ashatrust.org", "https://ashatrust.org");
        assertEquals(List.of(
                section("Before we register you", List.of("Asha Trust is asking for your permission to collect and use your personal information. Please listen carefully. You can say no."), List.of()),
                section("What we collect and why", List.of(), List.of()),
                section("Screening and early detection", List.of(
                        "We check you for early signs of: health problems.",
                        "Information: Full name, Age or date of birth, Gender, Phone number, Address (village, house), Tobacco use, Alcohol use, Screening answers, Examination findings, Clinical photos.",
                        "We take photos as part of this."), List.of()),
                section("Referral and follow-up", List.of(
                        "If you need more care, we refer you to a doctor or hospital and stay in touch to see how you are.",
                        "Information: Full name, Phone number, Address (village, house), Referral details, Doctor’s findings, Follow-up status.",
                        "We may call you about this.",
                        "We may visit your home about this."), List.of()),
                section("Who we share it with", List.of("We share your information only with:"),
                        List.of("Doctors, hospitals and clinics we refer you to, so they can treat you (District hospital).")),
                section("How long we keep it", List.of("We keep your information for 5 years after your last visit. After that we delete it, unless a law requires us to keep it longer."), List.of()),
                section("Withdrawing consent", List.of("You can withdraw your consent at any time, and it is as easy as giving it: tell your ASHA or call us. " +
                        "If you withdraw, we will stop collecting new information and stop the services that need it. Care you have already received is not affected."), List.of()),
                section("Your rights", List.of("You can: ask for a summary of your information and who we shared it with; ask us to correct, complete, update or delete it; " +
                        "make a complaint to us; and name a person to act for you if you die or cannot act yourself. To do this: tell your ASHA or call us. We will reply within 30 days."), List.of()),
                section("Complaints", List.of("If you have a complaint, contact us first. If you are not happy with our reply, you can complain to the Data Protection Board of India."), List.of()),
                section("Contact", List.of(), contact),
                section(null, List.of("Notice version 2026.1.0 · Asha Trust"), List.of())), english.get("sections"));
        assertEquals(List.of(
                section("Withdrawing your consent", List.of(
                        "If you withdraw, we will stop collecting new information and stop the services that need it.",
                        "We keep your information for 5 years after your last visit. After that we delete it, unless a law requires us to keep it longer.",
                        "Care you have already received, and anything we did with your information before you withdrew, is not affected.",
                        "You can give your consent again at any time.",
                        "If you have a complaint, contact us first. If you are not happy with our reply, you can complain to the Data Protection Board of India."), List.of()),
                section("Contact", List.of(), contact)), english.get("withdrawalSections"));
    }

    @Test
    public void publishedDocumentsHaveTheShapeThePhoneReads() throws Exception {
        publish(healthSampleDraft(), 200);

        Map<?, ?> documents = mapper.readValue(noticeRow(organisationData).get("documents").toString(), Map.class);
        for (Map.Entry<?, ?> entry : documents.entrySet()) {
            org.avni.server.domain.Locale.valueOf(String.valueOf(entry.getKey()));
            Map<?, ?> document = (Map<?, ?>) entry.getValue();
            assertEquals(Set.of("sections", "withdrawalSections", "hash"), document.keySet());
            assertTrue(String.valueOf(document.get("hash")).matches("^[0-9a-f]{64}$"));
            for (String part : List.of("sections", "withdrawalSections")) {
                for (Object section : (List<?>) document.get(part)) {
                    Map<?, ?> map = (Map<?, ?>) section;
                    assertEquals(Set.of("heading", "paragraphs", "items"), map.keySet());
                    assertTrue(map.get("heading") == null || map.get("heading") instanceof String);
                    assertTrue(map.get("paragraphs") instanceof List);
                    assertTrue(map.get("items") instanceof List);
                }
            }
        }
    }

    @Test
    public void sameDraftPublishedInTwoOrganisationsHasIdenticalTextAndHash() throws Exception {
        publish(healthSampleDraft(), 200);
        TestDataSetupService.TestOrganisationData other = testDataSetupService.setupOrganisation("noticetextb");
        person = organisationWithPerson(other);
        publish(healthSampleDraft(), 200);

        setUser(userRepository.getDefaultSuperAdmin());
        String ours = mapper.writeValueAsString(mapper.readValue(noticeRow(organisationData).get("documents").toString(), Map.class).get("en"));
        String theirs = mapper.writeValueAsString(mapper.readValue(noticeRow(other).get("documents").toString(), Map.class).get("en"));
        assertNotEquals(organisationData.getOrganisationId(), other.getOrganisationId());
        assertEquals(ours, theirs);
    }

    @Test
    public void publishFailsNamingAPlaceholderTheServerCannotFill() throws Exception {
        JsonObject bad = TestConsentNoticeService.noticeV1();
        bad.put("name", "notice.v1-bad");
        language(bad).put("notice.opening", "{{orgName}} is asking for your permission.");

        String message = publishOn(bad);

        assertTrue(message, message.contains("{{orgName}}"));
        assertTrue(message, message.contains("notice.opening"));
    }

    @Test
    public void publishFailsNamingAMissingWordingKey() throws Exception {
        JsonObject bad = TestConsentNoticeService.noticeV1();
        bad.put("name", "notice.v1-no-rights");
        language(bad).remove("notice.rights");

        String message = publishOn(bad);

        assertEquals("Avni's wording set notice.v1-no-rights has no en text for notice.rights", message);
    }

    @Test
    public void publishFailsWhenTheRetentionSentenceDropsTheLawSentence() throws Exception {
        JsonObject bad = TestConsentNoticeService.noticeV1();
        bad.put("name", "notice.v1-no-law");
        language(bad).put("retentionSentence.LAST_VISIT.YEARS", "We keep your information for {{retentionPeriod}} years after your last visit. After that we delete it.");

        String message = publishOn(bad);

        assertEquals("Avni's wording set notice.v1-no-law (en) doesn't say that a law may require keeping information longer: " +
                "its retention sentence for LAST_VISIT YEARS must include notice.law", message);
    }

    /**
     * A Health sample draft moved onto the given set, released before today's release check, published: refused, nothing published, still a draft.
     */
    private String publishOn(JsonObject set) throws Exception {
        String draftUuid = healthSampleDraft();
        ConsentTemplateSet released = testConsentNoticeService.releaseUnchecked(set, organisationData.getUser());
        ConsentNoticeVersion draft = versionRepository.findByUuid(draftUuid);
        draft.setTemplateSet(released);
        draft.setVersion(draft.getVersion() + 1);
        versionRepository.saveAndFlush(draft);

        MvcResult result = publish(draftUuid, 400);

        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.published_consent_notice", Integer.class));
        assertEquals("draft", jdbcTemplate.queryForObject("select status from public.consent_notice_version where uuid = ?", String.class, draftUuid));
        return (String) mapper.readValue(result.getResponse().getContentAsString(), Map.class).get("message");
    }

    /**
     * A draft started from the Health sample through the route, with its health provider named, as an implementer
     * would complete it.
     */
    private String healthSampleDraft() throws Exception {
        MvcResult created = mockMvc.perform(MockMvcRequestBuilders.post(ROUTE).param("subjectTypeUuid", person.getUuid()).param("domain", "HEALTH")).andReturn();
        assertEquals(created.getResponse().getContentAsString(), 200, created.getResponse().getStatus());
        String uuid = (String) mapper.readValue(created.getResponse().getContentAsString(), Map.class).get("uuid");
        ConsentNoticeTreeContract tree = ConsentNoticeTreeService.toContract(treeService.read(versionRepository.findByUuid(uuid)));
        List<RecipientContract> named = tree.recipients().stream()
                .map(recipient -> new RecipientContract(recipient.uuid(), recipient.typeCode(), "District hospital", recipient.purposeUuids(), recipient.translations()))
                .toList();
        treeService.save(uuid, new ConsentNoticeTreeContract(tree.version(), tree.subjectTypeUuid(), tree.domain(), tree.headingCode(), tree.retentionCount(),
                tree.retentionUnit(), tree.retentionTrigger(), tree.withdrawalChannels(), tree.withdrawalEffect(), tree.replyDays(), tree.purposes(), named));
        return uuid;
    }

    private MvcResult publish(String uuid, int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post(ROUTE + "/" + uuid + "/publish").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(Map.of("versionLabel", "2026.1.0", "reconsentRequired", true)))).andReturn();
        assertEquals(result.getResponse().getContentAsString(), expectedStatus, result.getResponse().getStatus());
        return result;
    }

    private SubjectType organisationWithPerson(TestDataSetupService.TestOrganisationData organisation) {
        asAdmin(organisation);
        SubjectType subjectType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        organisationConfigService.restoreDataProtectionContact(organisationRepository.findOne(organisation.getOrganisationId()), contact());
        return subjectType;
    }

    private Map<String, Object> noticeRow(TestDataSetupService.TestOrganisationData organisation) {
        return jdbcTemplate.queryForMap("select * from public.published_consent_notice where organisation_id = ?", organisation.getOrganisationId());
    }

    private static Map<?, ?> section(Map<?, ?> document, String part, int index) {
        return (Map<?, ?>) ((List<?>) document.get(part)).get(index);
    }

    private static Map<String, Object> section(String heading, List<String> paragraphs, List<String> items) {
        Map<String, Object> section = new HashMap<>();
        section.put("heading", heading);
        section.put("paragraphs", paragraphs);
        section.put("items", items);
        return section;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> language(JsonObject set) {
        return (Map<String, Object>) ((Map<String, Object>) set.get("languages")).get("en");
    }

    private static Map<String, Object> contact() {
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

    private void asAdmin(TestDataSetupService.TestOrganisationData organisation) {
        User admin = organisation.getUser();
        setUser(admin);
        if (!userRepository.hasAllPrivileges(admin.getId())) {
            Group administrators = groupRepository.save(new TestGroupBuilder().withMandatoryFieldsForNewEntity().withAllPrivileges(true).build());
            userGroupRepository.save(new TestUserGroupBuilder().withGroup(administrators).withUser(admin).build());
        }
    }
}
