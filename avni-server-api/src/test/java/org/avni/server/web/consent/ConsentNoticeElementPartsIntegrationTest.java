package org.avni.server.web.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.Program;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.domain.factory.access.TestGroupBuilder;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.domain.factory.metadata.ProgramBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestProgramService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.avni.server.service.consent.ConsentNoticeTreeService;
import org.avni.server.service.consent.ConsentNoticeVersionService;
import org.avni.server.util.BadRequestError;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.LinkContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.PurposeContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.RecipientContract;
import org.avni.server.domain.JsonObject;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A first draft from a domain sample, a clone that copies every part, and what stops a draft's parts being published.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentNoticeElementPartsIntegrationTest extends AbstractControllerIntegrationTest {
    private static final String ROUTE = "/web/consentNoticeVersion";

    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestProgramService testProgramService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private ConsentNoticeVersionService versionService;
    @Autowired
    private ConsentNoticeTreeService treeService;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TestDataSetupService.TestOrganisationData organisationData;
    private SubjectType subjectType;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        organisationData = testDataSetupService.setupOrganisation();
        asAdmin();
        subjectType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        testConsentNoticeService.releaseNoticeV1(organisationData.getUser());
        testConsentNoticeService.giveContact(organisationRepository.findOne(organisationData.getOrganisationId()));
    }

    // ---- a first draft from a domain sample ----

    @Test
    public void firstDraftFromHealthSampleHasItsPurposesRecipientsAndRetention() throws Exception {
        Map<?, ?> draft = post(ROUTE + "?subjectTypeUuid=" + subjectType.getUuid() + "&domain=HEALTH", 200);

        assertEquals("draft", draft.get("status"));
        assertEquals("HEALTH", draft.get("domain"));
        assertEquals("BEFORE_WE_REGISTER_YOU", draft.get("headingCode"));
        assertEquals(5, draft.get("retentionCount"));
        assertEquals("YEARS", draft.get("retentionUnit"));
        assertEquals("LAST_VISIT", draft.get("retentionTrigger"));
        assertEquals(List.of("FIELD_WORKER", "PHONE"), draft.get("withdrawalChannels"));
        assertEquals("STOP_NEW_AND_SERVICES", draft.get("withdrawalEffect"));
        assertEquals(30, draft.get("replyDays"));
        List<Map<?, ?>> purposes = (List<Map<?, ?>>) draft.get("purposes");
        assertEquals(List.of("Screening and early detection", "Referral and follow-up"), purposes.stream().map(p -> p.get("name")).toList());
        assertEquals(List.of("SCREENING", "REFERRAL_FOLLOWUP"), purposes.stream().map(p -> p.get("categoryCode")).toList());
        assertEquals(List.of(), purposes.get(1).get("conditionCodes"));
        assertEquals(List.of("PHONE_CALLS", "HOME_VISITS"), purposes.get(1).get("collectionMethodCodes"));
        assertEquals(List.of("REFERRAL", "FOLLOW_UP"), purposes.get(1).get("internalTagCodes"));
        assertTrue(((List<?>) purposes.get(0).get("dataItemCodes")).contains("CLINICAL_PHOTOS"));
        for (Map<?, ?> purpose : purposes) {
            assertEquals(1, ((List<?>) purpose.get("links")).size());
            assertEquals(subjectType.getUuid(), ((Map<?, ?>) ((List<?>) purpose.get("links")).get(0)).get("subjectTypeUuid"));
        }
        List<Map<?, ?>> recipients = (List<Map<?, ?>>) draft.get("recipients");
        assertEquals(List.of("HEALTH_PROVIDER"), recipients.stream().map(r -> r.get("typeCode")).toList());
        assertNull(recipients.get(0).get("names"));
        assertFalse("no technology provider row", recipients.get(0).containsKey("isLocked"));
        // The Health sample's screening purpose names no condition, so its sentence would read "health problems"
        assertEquals(List.of("conditionCodes"), ((List<Map<?, ?>>) draft.get("warnings")).stream().map(w -> w.get("field")).toList());
    }

    @Test
    public void unknownDomainIsRefusedListingTheSamples() throws Exception {
        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE).param("subjectTypeUuid", subjectType.getUuid()).param("domain", "health"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("health is not one of Avni's domain samples in notice.v1. Use one of: HEALTH"));
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from consent_notice_version", Integer.class));
    }

    @Test
    public void domainDraftRespectsOneDraftRule() throws Exception {
        post(ROUTE + "?subjectTypeUuid=" + subjectType.getUuid() + "&domain=HEALTH", 200);

        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE).param("subjectTypeUuid", subjectType.getUuid()).param("domain", "HEALTH"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A draft already exists for Person (version 1). Open it, or publish it first"));
    }

    @Test
    public void withoutPrivilegeDomainDraftIs403() throws Exception {
        setUser(organisationData.getUser2());

        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE).param("subjectTypeUuid", subjectType.getUuid()).param("domain", "HEALTH"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.message", not(emptyOrNullString())));
    }

    @Test
    public void anEmptyDraftIsStillAnsweredAsATree() throws Exception {
        Map<?, ?> draft = post(ROUTE + "?subjectTypeUuid=" + subjectType.getUuid(), 200);

        assertEquals(List.of(), draft.get("purposes"));
        assertEquals(List.of(), draft.get("withdrawalChannels"));
        assertNull(draft.get("domain"));
    }

    // ---- clone ----

    @Test
    public void cloneCopiesEveryPartAndTranslationWithTheSameUuids() {
        ConsentNoticeVersion draft = versionService.createDraft(subjectType);
        ConsentNoticeTreeContract tree = richTree(0);
        treeService.save(draft.getUuid(), tree);
        versionService.publish(draft.getUuid(), "2026.1.0", true);
        Map<String, Object> purposeRowBefore = jdbcTemplate.queryForMap("select * from consent_notice_purpose where uuid = 'p1'");

        ConsentNoticeVersion clone = versionService.cloneToDraft(draft.getUuid());

        ConsentNoticeTreeContract source = ConsentNoticeTreeService.toContract(treeService.read(versionService.get(draft.getUuid())));
        ConsentNoticeTreeContract copy = ConsentNoticeTreeService.toContract(treeService.read(versionService.get(clone.getUuid())));
        assertEquals(withoutVersion(source), withoutVersion(copy));
        assertEquals(List.of("p1", "p2"), copy.purposes().stream().map(PurposeContract::uuid).toList());
        assertEquals("Jaanch", ((Map<?, ?>) ((Map<?, ?>) copy.purposes().get(0).translations().get("hi_IN")).get("name")).get("text"));
        assertEquals("Aspatal", ((Map<?, ?>) ((Map<?, ?>) copy.recipients().get(0).translations().get("hi_IN")).get("names")).get("text"));
        assertEquals("each version's links are rows of their own, with their own uuids", Integer.valueOf(4), jdbcTemplate.queryForObject("select count(distinct uuid)::int from consent_notice_purpose_link where purpose_id in (select id from consent_notice_purpose where uuid = 'p1')", Integer.class));
        assertEquals(purposeRowBefore, jdbcTemplate.queryForMap("select * from consent_notice_purpose where uuid = 'p1' and consent_notice_version_id = ?", purposeRowBefore.get("consent_notice_version_id")));
    }

    @Test
    public void cloneLeavesVoidedPartsBehind() {
        ConsentNoticeVersion draft = versionService.createDraft(subjectType);
        treeService.save(draft.getUuid(), richTree(0));
        ConsentNoticeTreeContract fewer = richTree(1);
        treeService.save(draft.getUuid(), new ConsentNoticeTreeContract(1, null, fewer.domain(), fewer.headingCode(), fewer.retentionCount(), fewer.retentionUnit(),
                fewer.retentionTrigger(), fewer.withdrawalChannels(), fewer.withdrawalEffect(), fewer.replyDays(), fewer.purposes().subList(0, 1), fewer.recipients()));
        versionService.publish(draft.getUuid(), "2026.1.0", true);

        ConsentNoticeVersion clone = versionService.cloneToDraft(draft.getUuid());

        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from consent_notice_purpose p join consent_notice_version v on v.id = p.consent_notice_version_id where v.uuid = ? and p.uuid = 'p2'", Integer.class, clone.getUuid()));
        assertEquals(List.of("p1"), treeService.read(versionService.get(clone.getUuid())).purposes().stream().map(p -> p.getUuid()).toList());
    }

    @Test
    public void editingTheCloneLeavesThePublishedPartsUntouched() {
        ConsentNoticeVersion draft = versionService.createDraft(subjectType);
        treeService.save(draft.getUuid(), richTree(0));
        PublishedConsentNotice notice = versionService.publish(draft.getUuid(), "2026.1.0", true);
        List<Map<String, Object>> partsBefore = publishedParts(draft);
        ConsentNoticeVersion clone = versionService.cloneToDraft(draft.getUuid());

        ConsentNoticeTreeContract edited = richTree(versionService.get(clone.getUuid()).getVersion());
        treeService.save(clone.getUuid(), new ConsentNoticeTreeContract(edited.version(), null, edited.domain(), edited.headingCode(), 2, edited.retentionUnit(),
                edited.retentionTrigger(), edited.withdrawalChannels(), edited.withdrawalEffect(), edited.replyDays(),
                List.of(renamed(edited.purposes().get(0), "Renamed")), List.of()));

        assertEquals(partsBefore, publishedParts(draft));
        assertEquals("Renamed", jdbcTemplate.queryForObject("select p.name from consent_notice_purpose p join consent_notice_version v on v.id = p.consent_notice_version_id where v.uuid = ? and p.uuid = 'p1'", String.class, clone.getUuid()));
        assertEquals("live", jdbcTemplate.queryForObject("select status from published_consent_notice where uuid = ?", String.class, notice.getUuid()));
    }

    // ---- what stops a publish ----

    @Test
    public void completeDraftHasNoPublishProblems() {
        ConsentNoticeVersion draft = testConsentNoticeService.publishableDraft(subjectType);

        assertEquals("2026.1.0", versionService.publish(draft.getUuid(), "2026.1.0", true).getVersionLabel());
    }

    @Test
    public void anEmptyDraftNamesEverythingMissing() {
        ConsentNoticeVersion draft = versionService.createDraft(subjectType);

        String message = publishRefusal(draft);

        assertEquals("The notice can't be published yet: Add at least one purpose; Choose how long information is kept; " +
                "Choose what happens when someone withdraws; Choose how many days you take to reply; Tell the field worker must always be offered", message);
    }

    @Test
    public void eachPurposeNeedsANameACategoryAFormAndADataItem() {
        ConsentNoticeVersion draft = versionService.createDraft(subjectType);
        ConsentNoticeTreeContract complete = TestConsentNoticeService.completeTree(0, subjectType.getUuid());
        treeService.save(draft.getUuid(), withPurposes(complete, List.of(
                new PurposeContract("p1", null, "SCREENING", null, List.of("FULL_NAME"), List.of(), List.of("ORAL_CANCER"), List.of(), List.of(), List.of(link()), null),
                new PurposeContract("p2", "Bare", null, null, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), null))));

        String message = publishRefusal(draft);

        assertTrue(message, message.contains("Purpose \"p1\" needs a name"));
        assertTrue(message, message.contains("Purpose \"Bare\" needs a category"));
        assertTrue(message, message.contains("Purpose \"Bare\" needs at least one form it covers"));
        assertTrue(message, message.contains("Purpose \"Bare\" needs at least one data item"));
    }

    @Test
    public void aVoidedDataItemOrATypeNoLongerInUseStopsAPublish() throws Exception {
        Program pregnancy = testProgramService.addProgram(new ProgramBuilder().withName("Pregnancy").withUuid(UUID.randomUUID().toString()).build(), subjectType);
        send("POST", "/web/consentPersonalDataItem", Map.of("uuid", "di-1", "name", "Ration card", "groupCode", "ID_NUMBERS", "isSensitive", false));
        ConsentNoticeVersion draft = versionService.createDraft(subjectType);
        ConsentNoticeTreeContract complete = TestConsentNoticeService.completeTree(0, subjectType.getUuid());
        treeService.save(draft.getUuid(), withPurposes(complete, List.of(new PurposeContract("p1", "Rations", "ENTITLEMENTS", null, List.of(), List.of("di-1"),
                List.of(), List.of(), List.of(), List.of(new LinkContract(null, pregnancy.getUuid(), null)), null))));
        send("DELETE", "/web/consentPersonalDataItem/di-1", null);
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("delete from operational_program where program_id = ?", pregnancy.getId());
        asAdmin();

        String message = publishRefusal(draft);

        assertTrue(message, message.contains("Purpose \"Rations\" uses \"Ration card\", which has been voided"));
        assertTrue(message, message.contains("Purpose \"Rations\" covers a form that is not available here: Program 'Pregnancy' (" + pregnancy.getUuid() + ") is not available in this organisation"));
    }

    @Test
    public void informationMustBeKeptForAtLeastTwelveMonths() {
        ConsentNoticeVersion draft = versionService.createDraft(subjectType);
        ConsentNoticeTreeContract complete = TestConsentNoticeService.completeTree(0, subjectType.getUuid());
        treeService.save(draft.getUuid(), new ConsentNoticeTreeContract(0, null, complete.domain(), complete.headingCode(), 11, "MONTHS", "LAST_VISIT",
                complete.withdrawalChannels(), complete.withdrawalEffect(), complete.replyDays(), complete.purposes(), complete.recipients()));

        assertEquals("The notice can't be published yet: Information must be kept for at least 12 months", publishRefusal(draft));
    }

    @Test
    public void aRecipientNeedsTheNamesAndPurposesItsSentenceSays() {
        ConsentNoticeVersion draft = versionService.createDraft(subjectType);
        ConsentNoticeTreeContract complete = TestConsentNoticeService.completeTree(0, subjectType.getUuid());
        treeService.save(draft.getUuid(), new ConsentNoticeTreeContract(0, null, complete.domain(), complete.headingCode(), complete.retentionCount(),
                complete.retentionUnit(), complete.retentionTrigger(), complete.withdrawalChannels(), complete.withdrawalEffect(), complete.replyDays(),
                complete.purposes(), List.of(new RecipientContract("r1", "GOVERNMENT", " ", List.of(), null),
                new RecipientContract("r2", "LEGAL_ORDER", null, List.of(), null))));

        assertEquals("The notice can't be published yet: Recipient \"Government department\" needs a name; Recipient \"Government department\" needs at least one purpose",
                publishRefusal(draft));
    }

    @Test
    public void aCodeNoLongerInTheDraftsSetStopsAPublish() {
        ConsentNoticeVersion draft = testConsentNoticeService.publishableDraft(subjectType);
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("update consent_notice_purpose set collection_method_codes = '[\"GONE_METHOD\"]'");
        asAdmin();

        assertEquals("The notice can't be published yet: Purpose \"Screening and early detection\": collection or communication method: GONE_METHOD isn't in Avni's wording set notice.v1",
                publishRefusal(draft));
    }

    // ---- helpers ----

    private String publishRefusal(ConsentNoticeVersion draft) {
        return assertThrows(BadRequestError.class, () -> versionService.publish(draft.getUuid(), "2026.1.0", true)).getMessage();
    }

    private List<Map<String, Object>> publishedParts(ConsentNoticeVersion version) {
        return jdbcTemplate.queryForList("select p.*, (select json_agg(l order by l.id) from consent_notice_purpose_link l where l.purpose_id = p.id) links" +
                " from consent_notice_purpose p join consent_notice_version v on v.id = p.consent_notice_version_id where v.uuid = ? order by p.id", version.getUuid());
    }

    private LinkContract link() {
        return new LinkContract(subjectType.getUuid(), null, null);
    }

    private ConsentNoticeTreeContract richTree(int version) {
        JsonObject purposeTranslations = new JsonObject().with("hi_IN", Map.of("name", Map.of("text", "Jaanch", "source", "Screening")));
        JsonObject recipientTranslations = new JsonObject().with("hi_IN", Map.of("names", Map.of("text", "Aspatal", "source", "District hospital")));
        Program pregnancy = programOnce();
        return new ConsentNoticeTreeContract(version, null, "HEALTH", "BEFORE_WE_REGISTER_YOU", 5, "YEARS", "LAST_VISIT",
                List.of("FIELD_WORKER", "PHONE"), "STOP_NEW_AND_SERVICES", 30,
                List.of(new PurposeContract("p1", "Screening", "SCREENING", "Free check-ups", List.of("FULL_NAME"), List.of(), List.of("ORAL_CANCER"), List.of("PHOTOS_TAKEN"), List.of("SCREENING"),
                                List.of(link(), new LinkContract(null, pregnancy.getUuid(), null)), purposeTranslations),
                        new PurposeContract("p2", "Referral", "REFERRAL_FOLLOWUP", null, List.of("PHONE_NUMBER"), List.of(), List.of(), List.of("HOME_VISITS"), List.of("REFERRAL"),
                                List.of(link()), null)),
                List.of(new RecipientContract("r1", "HEALTH_PROVIDER", "District hospital", List.of("p1"), recipientTranslations)));
    }

    private Program pregnancy;

    private Program programOnce() {
        if (pregnancy == null)
            pregnancy = testProgramService.addProgram(new ProgramBuilder().withName("Pregnancy").withUuid(UUID.randomUUID().toString()).build(), subjectType);
        return pregnancy;
    }

    private static PurposeContract renamed(PurposeContract purpose, String name) {
        return new PurposeContract(purpose.uuid(), name, purpose.categoryCode(), purpose.detail(), purpose.dataItemCodes(), purpose.orgDataItemUuids(),
                purpose.conditionCodes(), purpose.collectionMethodCodes(), purpose.internalTagCodes(), purpose.links(), purpose.translations());
    }

    private static ConsentNoticeTreeContract withPurposes(ConsentNoticeTreeContract tree, List<PurposeContract> purposes) {
        return new ConsentNoticeTreeContract(tree.version(), null, tree.domain(), tree.headingCode(), tree.retentionCount(), tree.retentionUnit(),
                tree.retentionTrigger(), tree.withdrawalChannels(), tree.withdrawalEffect(), tree.replyDays(), purposes, List.of());
    }

    private static ConsentNoticeTreeContract withoutVersion(ConsentNoticeTreeContract tree) {
        return new ConsentNoticeTreeContract(null, tree.subjectTypeUuid(), tree.domain(), tree.headingCode(), tree.retentionCount(), tree.retentionUnit(),
                tree.retentionTrigger(), tree.withdrawalChannels(), tree.withdrawalEffect(), tree.replyDays(), tree.purposes(), tree.recipients());
    }

    private Map<?, ?> post(String path, int expectedStatus) throws Exception {
        MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post(path)).andReturn();
        String content = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(content, expectedStatus, result.getResponse().getStatus());
        return mapper.readValue(content, Map.class);
    }

    private void send(String method, String path, Object body) throws Exception {
        var request = MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method), path);
        if (body != null) request = request.contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        MvcResult result = mockMvc.perform(request).andReturn();
        assertEquals(result.getResponse().getContentAsString(), 200, result.getResponse().getStatus());
    }

    private User asAdmin() {
        User admin = organisationData.getUser();
        setUser(admin);
        if (!userRepository.hasAllPrivileges(admin.getId())) {
            Group administrators = groupRepository.save(new TestGroupBuilder().withMandatoryFieldsForNewEntity().withAllPrivileges(true).build());
            userGroupRepository.save(new TestUserGroupBuilder().withGroup(administrators).withUser(admin).build());
        }
        return admin;
    }
}
