package org.avni.server.web.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.EncounterTypeRepository;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.EncounterType;
import org.avni.server.domain.EncounterTypeBuilder;
import org.avni.server.domain.Group;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Program;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.factory.access.TestGroupBuilder;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.domain.factory.metadata.ProgramBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestProgramService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.avni.server.service.consent.ConsentNoticeVersionService;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Saving a notice draft whole through PUT /web/consentNoticeVersion/{uuid}: every part added, changed or removed in
 * one go, every problem listed item by item with nothing written, retired codes accepted with a warning.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentNoticeTreeSaveIntegrationTest extends AbstractControllerIntegrationTest {
    private static final String ROUTE = "/web/consentNoticeVersion";

    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestProgramService testProgramService;
    @Autowired
    private org.avni.server.service.builder.TestEncounterTypeService testEncounterTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private EncounterTypeRepository encounterTypeRepository;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;
    @Autowired
    private ConsentNoticeVersionService versionService;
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
    }

    @Test
    public void saveAnswersTheTree() throws Exception {
        String draft = newDraft();

        Map<?, ?> saved = put(draft, body(0, purpose("p1", "Screening", 0), recipient("r1", "p1")), 200);

        assertEquals(1, saved.get("version"));
        assertEquals("HEALTH", saved.get("domain"));
        assertEquals(List.of("FIELD_WORKER", "PHONE"), saved.get("withdrawalChannels"));
        Map<?, ?> purpose = (Map<?, ?>) ((List<?>) saved.get("purposes")).get(0);
        assertEquals("p1", purpose.get("uuid"));
        assertEquals(List.of(Map.of("subjectTypeUuid", subjectType.getUuid())), stripNulls((List<?>) purpose.get("links")));
        assertEquals("r1", ((Map<?, ?>) ((List<?>) saved.get("recipients")).get(0)).get("uuid"));
        assertEquals(List.of(), saved.get("warnings"));
        mockMvc.perform(get(ROUTE + "/" + draft)).andExpect(jsonPath("$.purposes[0].name").value("Screening"));
    }

    @Test
    public void addsUpdatesAndVoidsByUuid() throws Exception {
        String draft = newDraft();
        put(draft, body(0, purpose("p1", "One", 0), purpose("p2", "Two", 1), recipient("r1", "p1"), recipient("r2", "p2")), 200);

        Map<?, ?> saved = put(draft, body(1, purpose("p3", "Three", 0), purpose("p1", "One again", 1), recipient("r2", "p3")), 200);

        assertEquals(List.of("p3", "p1"), uuids(saved, "purposes"));
        assertEquals(List.of(0, 1), ((List<?>) saved.get("purposes")).stream().map(p -> ((Map<?, ?>) p).get("displayOrder")).toList());
        assertEquals(List.of("r2"), uuids(saved, "recipients"));
        assertEquals("t", jdbcTemplate.queryForObject("select is_voided::text from consent_notice_purpose where uuid = 'p2'", String.class).substring(0, 1));
        assertEquals("t", jdbcTemplate.queryForObject("select is_voided::text from consent_notice_recipient where uuid = 'r1'", String.class).substring(0, 1));

        Map<?, ?> revived = put(draft, body(2, purpose("p2", "Two is back", 0), recipient("r1", "p2")), 200);
        assertEquals(List.of("p2"), uuids(revived, "purposes"));
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select count(*)::int from consent_notice_purpose where uuid = 'p2'", Integer.class));
    }

    @Test
    public void renamedPurposeKeepsItsUuidAndRow() throws Exception {
        String draft = newDraft();
        put(draft, body(0, purpose("p1", "Screening", 0)), 200);
        Long rowId = jdbcTemplate.queryForObject("select id from consent_notice_purpose where uuid = 'p1'", Long.class);

        put(draft, body(1, purpose("p1", "Screening and early detection", 0)), 200);

        assertEquals(rowId, jdbcTemplate.queryForObject("select id from consent_notice_purpose where uuid = 'p1'", Long.class));
        assertEquals("Screening and early detection", jdbcTemplate.queryForObject("select name from consent_notice_purpose where uuid = 'p1'", String.class));
    }

    @Test
    public void failureSavesNothing() throws Exception {
        String draft = newDraft();
        put(draft, body(0, purpose("p1", "One", 0)), 200);
        Map<String, Object> before = jdbcTemplate.queryForMap("select * from consent_notice_version where uuid = ?", draft);
        Map<String, Object> bad = purpose("p3", "Three", 2);
        bad.put("detail", "x".repeat(161));
        Map<String, Object> request = body(1, purpose("p1", "One renamed", 0), purpose("p2", "Two", 1), bad);
        request.put("replyDays", 45);

        put(draft, request, 400);

        assertEquals(before, jdbcTemplate.queryForMap("select * from consent_notice_version where uuid = ?", draft));
        assertEquals(List.of("One"), jdbcTemplate.queryForList("select name from consent_notice_purpose", String.class));
    }

    @Test
    public void everyProblemIsListedNotJustTheFirst() throws Exception {
        String draft = newDraft();
        Map<String, Object> bad = purpose("p1", "Screening and early detection", 0);
        bad.put("detail", "x".repeat(161));
        bad.put("internalTagCodes", List.of("MADE_UP"));
        Map<String, Object> request = body(0, bad);
        request.put("replyDays", 91);

        perform("PUT", ROUTE + "/" + draft, request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("The notice can't be saved: Reply days must be from 1 to 90; " +
                        "Purpose \"Screening and early detection\": the detail is longer than 160 characters; " +
                        "Purpose \"Screening and early detection\": internal tag: MADE_UP isn't in Avni's wording set notice.v1"))
                .andExpect(jsonPath("$.problems", hasSize(3)))
                .andExpect(jsonPath("$.problems[0].elementType").value("notice"))
                .andExpect(jsonPath("$.problems[0].elementUuid").value(nullValue()))
                .andExpect(jsonPath("$.problems[0].field").value("replyDays"))
                .andExpect(jsonPath("$.problems[0].message").value("Reply days must be from 1 to 90"))
                .andExpect(jsonPath("$.problems[1].elementType").value("purpose"))
                .andExpect(jsonPath("$.problems[1].elementUuid").value("p1"))
                .andExpect(jsonPath("$.problems[1].field").value("detail"))
                .andExpect(jsonPath("$.problems[1].message").value("The detail is longer than 160 characters"))
                .andExpect(jsonPath("$.problems[2].field").value("internalTagCodes"))
                .andExpect(jsonPath("$.problems[2].message").value("Internal tag: MADE_UP isn't in Avni's wording set notice.v1"));
    }

    @Test
    public void theThreeListsAreStoredApart() throws Exception {
        String draft = newDraft();

        Map<?, ?> saved = put(draft, body(0, purpose("p1", "Screening", 0)), 200);

        Map<?, ?> purpose = (Map<?, ?>) ((List<?>) saved.get("purposes")).get(0);
        assertEquals(List.of("ORAL_CANCER"), purpose.get("conditionCodes"));
        assertEquals(List.of("PHOTOS_TAKEN"), purpose.get("collectionMethodCodes"));
        assertEquals(List.of("SCREENING"), purpose.get("internalTagCodes"));
        assertEquals("[\"ORAL_CANCER\"] [\"PHOTOS_TAKEN\"] [\"SCREENING\"]", jdbcTemplate.queryForObject(
                "select concat_ws(' ', condition_codes, collection_method_codes, internal_tag_codes) from consent_notice_purpose where uuid = 'p1'", String.class));
    }

    /**
     * An open page from before the change still sends the one list: dropping it would save the purpose without its codes.
     */
    @Test
    public void aSaveThatStillSendsTagCodesIsRefusedAndSavesNothing() throws Exception {
        String draft = newDraft();
        put(draft, body(0, purpose("p1", "Screening", 0)), 200);
        Map<String, Object> old = purpose("p1", "Screening", 0);
        old.remove("conditionCodes");
        old.remove("collectionMethodCodes");
        old.remove("internalTagCodes");
        old.put("tagCodes", List.of("ORAL_CANCER"));

        perform("PUT", ROUTE + "/" + draft, body(1, old)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problems", hasSize(1)))
                .andExpect(jsonPath("$.problems[0].field").value("tagCodes"))
                .andExpect(jsonPath("$.problems[0].message").value("This comes from an older version of Avni, so its tags can't be read. For a bundle, export it again from an updated server; on the Consent Notices page, reload the page"));

        assertEquals("[\"ORAL_CANCER\"]", jdbcTemplate.queryForObject("select condition_codes::text from consent_notice_purpose where uuid = 'p1'", String.class));
    }

    @Test
    public void codeNotInWordingSetIsRefusedNamingIt() throws Exception {
        String draft = newDraft();
        Map<String, Object> request = body(0, purpose("p1", "One", 0), recipient("r1", "p1"));
        ((Map<String, Object>) ((List<?>) request.get("recipients")).get(0)).put("typeCode", "TECH_PROVIDER");
        request.put("withdrawalEffect", "STOP_EVERYTHING");

        perform("PUT", ROUTE + "/" + draft, request).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problems[*].message", containsInAnyOrder(
                        "Withdrawal effect: STOP_EVERYTHING isn't in Avni's wording set notice.v1",
                        "Recipient type: TECH_PROVIDER isn't in Avni's wording set notice.v1")));
    }

    @Test
    public void retiredCodeIsAcceptedWithAWarningNamingItsReplacement() throws Exception {
        JsonObject retiring = TestConsentNoticeService.noticeV1();
        retiring.put("name", "notice.v2");
        Map<String, Object> conditions = (Map<String, Object>) ((Map<String, Object>) retiring.get("structure")).get("conditions");
        conditions.put("ORAL_CANCER", Map.of("deprecatedIn", "notice.v2", "replacedBy", "BREAST_CANCER"));
        testConsentNoticeService.releaseSet(retiring, organisationData.getUser());
        String draft = newDraft();

        Map<?, ?> saved = put(draft, body(0, purpose("p1", "Screening", 0)), 200);

        List<?> warnings = (List<?>) saved.get("warnings");
        assertEquals(1, warnings.size());
        Map<?, ?> warning = (Map<?, ?>) warnings.get(0);
        assertEquals("purpose", warning.get("elementType"));
        assertEquals("p1", warning.get("elementUuid"));
        assertEquals("conditionCodes", warning.get("field"));
        assertEquals("ORAL_CANCER", warning.get("code"));
        assertEquals("BREAST_CANCER", warning.get("replacedBy"));
        assertEquals("Purpose \"Screening\": \"Oral cancer\" is retired; use \"Breast cancer\" instead", warning.get("message"));
    }

    @Test
    public void voidedDataItemIsRefusedNamingThePurpose() throws Exception {
        String draft = newDraft();
        send("POST", "/web/consentPersonalDataItem", Map.of("uuid", "di-1", "name", "Ration card", "groupCode", "ID_NUMBERS", "isSensitive", false), 200);
        Map<String, Object> purpose = purpose("p1", "Rations", 0);
        purpose.put("orgDataItemUuids", List.of("di-1"));
        put(draft, body(0, purpose), 200);
        send("DELETE", "/web/consentPersonalDataItem/di-1", null, 200);

        perform("PUT", ROUTE + "/" + draft, body(1, purpose)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("The notice can't be saved: Purpose \"Rations\": \"Ration card\" has been voided"))
                .andExpect(jsonPath("$.problems[0].elementUuid").value("p1"))
                .andExpect(jsonPath("$.problems[0].field").value("orgDataItemUuids"));
    }

    @Test
    public void anotherOrganisationsDataItemIsRefused() throws Exception {
        TestDataSetupService.TestOrganisationData other = testDataSetupService.setupOrganisation("saveother");
        asAdmin(other);
        send("POST", "/web/consentPersonalDataItem", Map.of("uuid", "theirs", "name", "Boat", "groupCode", "LIVELIHOODS", "isSensitive", false), 200);
        asAdmin();
        String draft = newDraft();
        Map<String, Object> purpose = purpose("p1", "Rations", 0);
        purpose.put("orgDataItemUuids", List.of("theirs"));

        perform("PUT", ROUTE + "/" + draft, body(0, purpose)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problems[0].message").value("\"theirs\" is not one of this organisation's data items"));
    }

    @Test
    public void detailOver160IsRefused() throws Exception {
        String draft = newDraft();
        Map<String, Object> purpose = purpose("p1", "One", 0);
        purpose.put("detail", "x".repeat(160));
        put(draft, body(0, purpose), 200);
        purpose.put("detail", "x".repeat(161));

        perform("PUT", ROUTE + "/" + draft, body(1, purpose)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problems[0].field").value("detail"));
    }

    @Test
    public void purposeNameOver255IsRefusedAsAProblemOfThatPurpose() throws Exception {
        String draft = newDraft();
        put(draft, body(0, purpose("p1", "x".repeat(255), 0)), 200);

        perform("PUT", ROUTE + "/" + draft, body(1, purpose("p1", "y".repeat(256), 0))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problems[0].elementUuid").value("p1"))
                .andExpect(jsonPath("$.problems[0].field").value("name"));
        assertEquals("x".repeat(255), jdbcTemplate.queryForObject("select name from consent_notice_purpose where uuid = 'p1'", String.class));
    }

    /**
     * A save that changes nothing leaves the version where it was, so an editor opened on the same draft can still save.
     */
    @Test
    public void anUnchangedSaveLeavesTheVersionAsItWas() throws Exception {
        String draft = newDraft();
        Map<String, Object> body = body(0, purpose("p1", "One", 0), recipient("r1", "p1"));
        put(draft, body, 200);
        body.put("version", 1);

        Map<?, ?> saved = put(draft, body, 200);

        assertEquals(1, saved.get("version"));
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select version from consent_notice_version where uuid = ?", Integer.class, draft));
    }

    @Test
    public void replyDaysOutsideOneToNinetyIsRefused() throws Exception {
        String draft = newDraft();
        int version = 0;
        for (int days : new int[]{1, 90}) {
            Map<String, Object> request = body(version++, purpose("p1", "One", 0));
            request.put("replyDays", days);
            put(draft, request, 200);
        }
        for (int days : new int[]{0, 91}) {
            Map<String, Object> request = body(version, purpose("p1", "One", 0));
            request.put("replyDays", days);
            perform("PUT", ROUTE + "/" + draft, request).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.problems[0].message").value("Reply days must be from 1 to 90"));
        }
    }

    @Test
    public void alwaysOnChannelMissingIsRefused() throws Exception {
        String draft = newDraft();
        Map<String, Object> request = body(0, purpose("p1", "One", 0));
        request.put("withdrawalChannels", List.of("PHONE"));

        perform("PUT", ROUTE + "/" + draft, request).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problems[0].field").value("withdrawalChannels"))
                .andExpect(jsonPath("$.problems[0].message").value("Tell the field worker must always be offered"));
    }

    @Test
    public void staleVersionIsRefused() throws Exception {
        String draft = newDraft();
        put(draft, body(0, purpose("p1", "One", 0)), 200);

        perform("PUT", ROUTE + "/" + draft, body(0, purpose("p1", "Someone else's", 0))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This notice was changed by someone else since you opened it. Reload it and make your change again"))
                .andExpect(jsonPath("$.problems").doesNotExist());
        assertEquals("One", jdbcTemplate.queryForObject("select name from consent_notice_purpose where uuid = 'p1'", String.class));
    }

    @Test
    public void translationsAbsentAreKept() throws Exception {
        String draft = newDraft();
        Map<String, Object> purpose = purpose("p1", "One", 0);
        purpose.put("translations", Map.of("hi_IN", Map.of("name", Map.of("text", "Ek", "source", "One"))));
        put(draft, body(0, purpose), 200);
        purpose.remove("translations");

        Map<?, ?> saved = put(draft, body(1, purpose), 200);

        assertEquals(Map.of("hi_IN", Map.of("name", Map.of("text", "Ek", "source", "One"))), ((Map<?, ?>) ((List<?>) saved.get("purposes")).get(0)).get("translations"));
    }

    @Test
    public void withoutPrivilegeSaveIs403ButReadIs200() throws Exception {
        String draft = newDraft();
        setUser(organisationData.getUser2());

        perform("PUT", ROUTE + "/" + draft, body(0, purpose("p1", "One", 0))).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message", not(emptyOrNullString())));
        mockMvc.perform(get(ROUTE + "/" + draft)).andExpect(status().isOk()).andExpect(jsonPath("$.purposes", hasSize(0)));
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from consent_notice_purpose", Integer.class));
    }

    @Test
    public void linkToTypeNotOperationalHereIsRefused() throws Exception {
        String draft = newDraft();
        EncounterType unused = encounterTypeRepository.save(new EncounterTypeBuilder().withName("Unused visit").withUuid(UUID.randomUUID().toString()).build());
        TestDataSetupService.TestOrganisationData other = testDataSetupService.setupOrganisation("linkother");
        setUser(other.getUser());
        SubjectType theirPerson = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Their person").build());
        Program theirs = testProgramService.addProgram(new ProgramBuilder().withName("Their programme").withUuid(UUID.randomUUID().toString()).build(), theirPerson);
        asAdmin();
        Map<String, Object> purpose = purpose("p1", "One", 0);
        purpose.put("links", List.of(Map.of("programUuid", theirs.getUuid()), Map.of("encounterTypeUuid", unused.getUuid()),
                Map.of("subjectTypeUuid", subjectType.getUuid(), "programUuid", theirs.getUuid())));

        perform("PUT", ROUTE + "/" + draft, body(0, purpose)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.problems", hasSize(3)))
                .andExpect(jsonPath("$.problems[0].elementUuid").value("p1"))
                .andExpect(jsonPath("$.problems[0].field").value("links"))
                .andExpect(jsonPath("$.problems[0].message", anyOf(
                        equalTo("Program with uuid " + theirs.getUuid() + " doesn't exist"),
                        equalTo("Program 'Their programme' (" + theirs.getUuid() + ") is not available in this organisation"))))
                .andExpect(jsonPath("$.problems[1].message").value("EncounterType 'Unused visit' (" + unused.getUuid() + ") is not available in this organisation"))
                .andExpect(jsonPath("$.problems[2].message").value("Each form link needs exactly one of a registration, a programme or an encounter type"));
    }

    @Test
    public void linkToOwnOperationalTypesIsSaved() throws Exception {
        String draft = newDraft();
        Program pregnancy = testProgramService.addProgram(new ProgramBuilder().withName("Pregnancy").withUuid(UUID.randomUUID().toString()).build(), subjectType);
        EncounterType visit = testEncounterTypeService.addGeneralEncounterTypeAndGetFormMapping("Home visit", subjectType).getEncounterType();
        Map<String, Object> purpose = purpose("p1", "One", 0);
        purpose.put("links", List.of(Map.of("subjectTypeUuid", subjectType.getUuid()), Map.of("programUuid", pregnancy.getUuid()), Map.of("encounterTypeUuid", visit.getUuid())));

        Map<?, ?> saved = put(draft, body(0, purpose), 200);
        assertEquals(3, ((List<?>) ((Map<?, ?>) ((List<?>) saved.get("purposes")).get(0)).get("links")).size());

        purpose.put("links", List.of(Map.of("encounterTypeUuid", visit.getUuid()), Map.of("subjectTypeUuid", subjectType.getUuid())));
        Map<?, ?> again = put(draft, body(1, purpose), 200);
        assertEquals(List.of(Map.of("encounterTypeUuid", visit.getUuid()), Map.of("subjectTypeUuid", subjectType.getUuid())),
                stripNulls((List<?>) ((Map<?, ?>) ((List<?>) again.get("purposes")).get(0)).get("links")));
        assertEquals("matched by target: the kept links are the same rows", Integer.valueOf(3),
                jdbcTemplate.queryForObject("select count(*)::int from consent_notice_purpose_link", Integer.class));
    }

    @Test
    public void publishedVersionCannotBeSaved() throws Exception {
        String draft = newDraft();
        put(draft, body(0, purpose("p1", "One", 0), recipient("r1", "p1")), 200);
        testConsentNoticeService.giveContact(organisationRepository.findOne(organisationData.getOrganisationId()));
        versionService.publish(draft, "2026.1.0", true);

        perform("PUT", ROUTE + "/" + draft, body(1, purpose("p1", "Changed", 0))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Version 2026.1.0 is published and can't be changed. Clone it to make a new draft"));
    }

    /**
     * The page opened the draft, then someone published it before the page saved: the save loads the version through
     * lockEditable and is refused, so nothing is changed under a published notice.
     */
    @Test
    public void aSaveOnAVersionPublishedInTheMeantimeIsRefused() throws Exception {
        String draft = newDraft();
        put(draft, body(0, purpose("p1", "One", 0), recipient("r1", "p1")), 200);
        int openedAt = (Integer) send("GET", ROUTE + "/" + draft, null, 200).get("version");
        testConsentNoticeService.giveContact(organisationRepository.findOne(organisationData.getOrganisationId()));
        versionService.publish(draft, "2026.1.0", true);

        perform("PUT", ROUTE + "/" + draft, body(openedAt, purpose("p1", "Changed", 0))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("is published and can't be changed")));
        assertEquals("One", jdbcTemplate.queryForObject("select name from consent_notice_purpose where uuid = 'p1'", String.class));
    }

    // ---- helpers ----

    private String newDraft() throws Exception {
        return send("POST", ROUTE + "?subjectTypeUuid=" + subjectType.getUuid(), null, 200).get("uuid").toString();
    }

    private Map<String, Object> body(int version, Map<String, Object>... elements) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("version", version);
        body.put("domain", "HEALTH");
        body.put("headingCode", "BEFORE_WE_REGISTER_YOU");
        body.put("retentionCount", 5);
        body.put("retentionUnit", "YEARS");
        body.put("retentionTrigger", "LAST_VISIT");
        body.put("withdrawalChannels", List.of("FIELD_WORKER", "PHONE"));
        body.put("withdrawalEffect", "STOP_NEW_AND_SERVICES");
        body.put("replyDays", 30);
        body.put("purposes", Arrays.stream(elements).filter(e -> e.containsKey("categoryCode")).toList());
        body.put("recipients", Arrays.stream(elements).filter(e -> e.containsKey("typeCode")).toList());
        body.put("warnings", List.of());
        return body;
    }

    private Map<String, Object> purpose(String uuid, String name, int displayOrder) {
        Map<String, Object> purpose = new LinkedHashMap<>();
        purpose.put("uuid", uuid);
        purpose.put("name", name);
        purpose.put("categoryCode", "SCREENING");
        purpose.put("detail", null);
        purpose.put("displayOrder", displayOrder);
        purpose.put("dataItemCodes", List.of("FULL_NAME", "PHONE_NUMBER"));
        purpose.put("orgDataItemUuids", List.of());
        purpose.put("conditionCodes", List.of("ORAL_CANCER"));
        purpose.put("collectionMethodCodes", List.of("PHOTOS_TAKEN"));
        purpose.put("internalTagCodes", List.of("SCREENING"));
        purpose.put("links", List.of(Map.of("subjectTypeUuid", subjectType.getUuid())));
        return purpose;
    }

    private Map<String, Object> recipient(String uuid, String purposeUuid) {
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("uuid", uuid);
        recipient.put("typeCode", "HEALTH_PROVIDER");
        recipient.put("names", "District hospital");
        recipient.put("purposeUuids", List.of(purposeUuid));
        return recipient;
    }

    private static List<?> uuids(Map<?, ?> tree, String list) {
        return ((List<?>) tree.get(list)).stream().map(e -> ((Map<?, ?>) e).get("uuid")).toList();
    }

    private static List<Object> stripNulls(List<?> links) {
        return links.stream().<Object>map(link -> {
            Map<Object, Object> kept = new LinkedHashMap<>();
            ((Map<?, ?>) link).forEach((k, v) -> {
                if (v != null) kept.put(k, v);
            });
            return kept;
        }).toList();
    }

    private Map<?, ?> put(String uuid, Object body, int expectedStatus) throws Exception {
        return send("PUT", ROUTE + "/" + uuid, body, expectedStatus);
    }

    private ResultActions perform(String method, String path, Object body) throws Exception {
        var request = MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method), path);
        if (body != null) request = request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        return mockMvc.perform(request);
    }

    private Map<?, ?> send(String method, String path, Object body, int expectedStatus) throws Exception {
        MvcResult result = perform(method, path, body).andReturn();
        String content = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertEquals(content, expectedStatus, result.getResponse().getStatus());
        return mapper.readValue(content, Map.class);
    }

    private User asAdmin() {
        return asAdmin(organisationData);
    }

    private User asAdmin(TestDataSetupService.TestOrganisationData organisation) {
        User admin = organisation.getUser();
        setUser(admin);
        if (!userRepository.hasAllPrivileges(admin.getId())) {
            Group administrators = groupRepository.save(new TestGroupBuilder().withMandatoryFieldsForNewEntity().withAllPrivileges(true).build());
            userGroupRepository.save(new TestUserGroupBuilder().withGroup(administrators).withUser(admin).build());
        }
        return admin;
    }
}
