package org.avni.server.web.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.consent.ConsentNoticeVersionRepository;
import org.avni.server.dao.consent.PublishedConsentNoticeRepository;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.User;
import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.domain.factory.access.TestGroupBuilder;
import org.avni.server.domain.factory.access.TestGroupPrivilegeBuilder;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.service.builder.TestGroupService;
import org.avni.server.service.consent.ConsentNoticeVersionService;
import org.avni.server.util.BadRequestError;
import org.avni.server.web.TestWebContextService;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.joda.time.DateTime;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MvcResult;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentNoticeControllerIntegrationTest extends AbstractControllerIntegrationTest {
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private ConsentNoticeVersionRepository versionRepository;
    @Autowired
    private PublishedConsentNoticeRepository publishedRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private ConsentNoticeVersionService service;
    @Autowired
    private TestGroupService testGroupService;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;
    @Autowired
    private TestWebContextService testWebContextService;
    @Autowired
    private org.avni.server.service.OrganisationService organisationService;
    @Autowired
    private org.avni.server.service.consent.ConsentNoticeTreeService treeService;
    @Autowired
    private org.avni.server.service.consent.ConsentPersonalDataItemService personalDataItemService;
    @Autowired
    private org.avni.server.service.builder.TestProgramService testProgramService;
    @Autowired
    private org.avni.server.service.builder.TestEncounterTypeService testEncounterTypeService;
    @Autowired
    private org.avni.server.dao.consent.ConsentNoticePurposeLinkRepository purposeLinkRepository;
    @Autowired
    private org.avni.server.dao.consent.ConsentNoticeRecipientRepository recipientRepository;
    @Autowired
    private org.avni.server.dao.consent.ConsentNoticePurposeRepository purposeRepository;
    @Autowired
    private org.avni.server.dao.consent.ConsentPersonalDataItemRepository dataItemRepository;

    private TestDataSetupService.TestOrganisationData organisationData;
    private SubjectType subjectType;
    private ConsentTemplateSet templateSet;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        organisationData = testDataSetupService.setupOrganisation();
        setUser(organisationData.getUser());
        subjectType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        templateSet = testConsentNoticeService.releaseNoticeV1(organisationData.getUser());
    }

    @Test
    public void noticeRepositoriesAreNotExported() throws Exception {
        ConsentNoticeVersion version = versionRepository.save(version(1, ConsentNoticeVersion.Status.draft));
        PublishedConsentNotice notice = publishedRepository.save(notice(version, "2026.1.0"));

        mockMvc.perform(get("/consentNoticeVersion/" + version.getId())).andExpect(status().isNotFound());
        mockMvc.perform(get("/consentNoticeVersion")).andExpect(status().isNotFound());
        mockMvc.perform(get("/publishedConsentNotice/" + notice.getId())).andExpect(status().isNotFound());
        mockMvc.perform(get("/publishedConsentNotice")).andExpect(status().isNotFound());
    }

    @Test
    public void publishedNoticeCannotBeCreatedExceptByPublish() throws Exception {
        ConsentNoticeVersion version = versionRepository.save(version(1, ConsentNoticeVersion.Status.draft));
        String body = mapper.writeValueAsString(Map.of(
                "uuid", "a-notice", "subjectTypeUUID", subjectType.getUuid(), "consentNoticeVersion", "/consentNoticeVersion/" + version.getId(),
                "versionLabel", "2026.1.0", "versionOrder", 1, "status", "live", "documents", Map.of("en", Map.of("sections", List.of())),
                "completeLanguages", List.of("en"), "reconsentRequired", true, "voided", false));

        for (String path : List.of("/publishedConsentNotice", "/publishedConsentNotices", "/consentNoticeVersion")) {
            MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
            int answer = result.getResponse().getStatus();
            assertFalse(path + " answered " + answer, answer >= 200 && answer < 300);
        }
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.published_consent_notice", Integer.class));
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select count(*)::int from public.consent_notice_version", Integer.class));
    }

    @Test
    public void entitiesRoundTrip() {
        ConsentNoticeVersion version = versionRepository.save(version(1, ConsentNoticeVersion.Status.draft));
        PublishedConsentNotice saved = publishedRepository.save(notice(version, "2026.1.0"));

        PublishedConsentNotice read = publishedRepository.findByUuid(saved.getUuid());

        assertEquals((Long) organisationData.getOrganisationId(), read.getOrganisationId());
        assertEquals("h", ((Map<?, ?>) read.getDocuments().get("en")).get("hash"));
        assertEquals(List.of("en"), read.getCompleteLanguages());
        assertEquals("Asha", read.getContactSnapshot().get("name"));
        assertTrue(read.isLive());
        assertEquals(Integer.valueOf(1), versionRepository.findByUuid(version.getUuid()).getVersionOrder());
    }

    @Test
    public void adminAndAllPrivilegeGroupPass() {
        asAdmin();
        assertEquals(ConsentNoticeVersion.Status.draft, service.createDraft(subjectType.getUuid()).getStatus());

        SubjectType household = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Household").build());
        Group everything = groupRepository.save(new TestGroupBuilder().withMandatoryFieldsForNewEntity().withAllPrivileges(true).build());
        userGroupRepository.save(new TestUserGroupBuilder().withGroup(everything).withUser(organisationData.getUser2()).build());
        setUser(organisationData.getUser2());
        assertEquals(ConsentNoticeVersion.Status.draft, service.createDraft(household.getUuid()).getStatus());
    }

    @Test
    public void userWithoutTheGrantIsRefused() {
        setUser(organisationData.getUser2());

        assertThrows(AvniAccessException.class, () -> service.createDraft(subjectType.getUuid()));
        assertEquals(0, service.list(subjectType.getUuid()).size());
    }

    @Test
    public void aUserWithTheGrantPasses() {
        testGroupService.updateGroup(organisationData.getGroup(), Map.of(new TestGroupPrivilegeBuilder().withDefaultValuesForNewEntity().build(), PrivilegeType.EditConsentNotice));
        setUser(organisationData.getUser2());

        assertEquals(Integer.valueOf(1), service.createDraft(subjectType.getUuid()).getVersionOrder());
    }

    @Test
    public void listShowsOnlyThisOrganisationsVersions() {
        asAdmin();
        ConsentNoticeVersion ours = service.createDraft(subjectType.getUuid());
        TestDataSetupService.TestOrganisationData other = testDataSetupService.setupOrganisation("othernotice");
        asAdmin(other);
        SubjectType theirs = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        ConsentNoticeVersion theirDraft = service.createDraft(theirs.getUuid());
        assertEquals(List.of(theirDraft.getUuid()), service.list(theirs.getUuid()).stream().map(ConsentNoticeVersion::getUuid).toList());

        asAdmin();
        List<ConsentNoticeVersion> listed = service.list(subjectType.getUuid());
        assertEquals(1, listed.size());
        assertEquals(ours.getUuid(), listed.get(0).getUuid());
    }

    /**
     * Two drafts started at once: the second waits for the first and is refused with the one-draft message, not a
     * database constraint error. The first is played by a plain connection holding the same lock.
     */
    @Test
    public void twoDraftsStartedAtOnceGetTheOneDraftRefusal() throws Exception {
        User admin = asAdmin();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Future<ConsentNoticeVersion> second;
        try (Connection first = dataSource.getConnection()) {
            first.setAutoCommit(false);
            try (PreparedStatement lock = first.prepareStatement("select pg_advisory_xact_lock(hashtext('consent_notice_version'), ?)");
                 PreparedStatement insert = first.prepareStatement("insert into public.consent_notice_version (uuid, organisation_id, subject_type_id, version_order, status, template_set_id," +
                         " created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) values (gen_random_uuid()::text, ?, ?, 1, 'draft', ?, ?, ?, now(), now())")) {
                lock.setInt(1, subjectType.getId().intValue());
                lock.execute();
                insert.setLong(1, organisationData.getOrganisationId());
                insert.setLong(2, subjectType.getId());
                insert.setLong(3, templateSet.getId());
                insert.setLong(4, admin.getId());
                insert.setLong(5, admin.getId());
                insert.executeUpdate();

                second = executor.submit(() -> {
                    testWebContextService.setUser(admin);
                    try {
                        return service.createDraft(subjectType.getUuid());
                    } finally {
                        org.avni.server.framework.security.UserContextHolder.clear();
                    }
                });
                long deadline = System.currentTimeMillis() + 10_000;
                while (!second.isDone() && !aDraftWaitsForTheDraftLock() && System.currentTimeMillis() < deadline) {
                    Thread.sleep(10);
                }
                assertFalse("the second draft must wait for the first", second.isDone());
                assertTrue("the second draft must be waiting on the draft lock", aDraftWaitsForTheDraftLock());
                first.commit();
            }
        }
        ExecutionException refused = assertThrows(ExecutionException.class, () -> second.get(20, TimeUnit.SECONDS));
        executor.shutdown();
        assertTrue(String.valueOf(refused.getCause()), refused.getCause() instanceof BadRequestError);
        assertTrue(refused.getCause().getMessage(), refused.getCause().getMessage().startsWith("A draft already exists for Person (version 1)"));
    }

    private boolean aDraftWaitsForTheDraftLock() {
        return jdbcTemplate.queryForObject("select exists (select 1 from pg_locks where locktype = 'advisory' and not granted)", Boolean.class);
    }

    @Test
    public void publishSupersedesInOneTransaction() throws Exception {
        PublishedConsentNotice first = publishFirst();
        Map<String, Object> before = noticeRow("2026.1.0");
        Thread.sleep(20);
        ConsentNoticeVersion clone = cloneOf(first);

        service.publish(clone.getUuid(), "2026.2.0", false);

        Map<String, Object> after = noticeRow("2026.1.0");
        assertEquals("superseded", after.get("status"));
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select count(*)::int from public.published_consent_notice where status = 'live'", Integer.class));
        assertEquals("live", noticeRow("2026.2.0").get("status"));
        assertTrue("the replaced notice must sync again", ((java.sql.Timestamp) after.get("last_modified_date_time")).after((java.sql.Timestamp) before.get("last_modified_date_time")));
        assertEquals((Integer) before.get("version") + 1, after.get("version"));
        assertEquals(before.get("documents").toString(), after.get("documents").toString());
        assertEquals("published", versionRow(clone.getUuid()).get("status"));
        assertEquals("published", versionRow(first.getConsentNoticeVersion().getUuid()).get("status"));
    }

    @Test
    public void aFailedPublishChangesNothing() {
        PublishedConsentNotice first = publishFirst();
        ConsentNoticeVersion clone = cloneOf(first);
        User admin = organisationData.getUser();

        // The last write of a publish, marking the version published, fails. A test-only trigger plays the failure,
        // because a spied repository would start a second Spring context, which this suite can't load.
        setUser(userRepository.getDefaultSuperAdmin());
        dropFailingPublishTrigger();
        jdbcTemplate.execute("create or replace function public.test_fail_version_publish() returns trigger as $$ begin" +
                " if new.status = 'published' then raise exception 'the disk filled up'; end if; return new; end $$ language plpgsql");
        jdbcTemplate.execute("create trigger test_fail_version_publish before update on public.consent_notice_version for each row execute function public.test_fail_version_publish()");
        try {
            setUser(admin);
            RuntimeException failed = assertThrows(RuntimeException.class, () -> service.publish(clone.getUuid(), "2026.2.0", true));
            assertTrue(String.valueOf(failed.getMessage()), String.valueOf(failed.getMessage()).contains("the disk filled up"));
        } finally {
            setUser(userRepository.getDefaultSuperAdmin());
            dropFailingPublishTrigger();
            setUser(admin);
        }
        assertNothingChanged(clone);

        BadRequestError duplicate = assertThrows(BadRequestError.class, () -> service.publish(clone.getUuid(), "2026.1.0", true));
        assertTrue(duplicate.getMessage(), duplicate.getMessage().contains("2026.1.0"));
        assertNothingChanged(clone);
        assertEquals("the draft stays editable", "2026.2.0", service.publish(clone.getUuid(), "2026.2.0", true).getVersionLabel());
    }

    @Test
    public void aPublishedVersionCanNoLongerBeChanged() {
        PublishedConsentNotice first = publishFirst();
        ConsentNoticeVersion published = service.get(first.getConsentNoticeVersion().getUuid());

        BadRequestError again = assertThrows(BadRequestError.class, () -> service.publish(published.getUuid(), "2026.2.0", true));
        assertTrue(again.getMessage(), again.getMessage().contains("Version 2026.1.0 is published and can't be changed"));
        published.setVersionOrder(9);
        assertThrows(org.springframework.dao.DataAccessException.class, () -> versionRepository.saveAndFlush(published));
        assertEquals(1, versionRow(published.getUuid()).get("version_order"));
    }

    @Test
    public void contactSnapshotTakenAtPublish() throws Exception {
        publishFirst();
        Map<String, Object> before = noticeRow("2026.1.0");
        Map<String, Object> changed = new java.util.LinkedHashMap<>(TestConsentNoticeService.contact());
        changed.put("name", "B. Someone Else");

        mockMvc.perform(MockMvcRequestBuilders.put("/organisationConfig").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("settings", Map.of("dataProtectionContact", changed)))))
                .andExpect(status().isOk());

        Map<String, Object> after = noticeRow("2026.1.0");
        assertTrue(after.get("contact_snapshot").toString(), after.get("contact_snapshot").toString().contains("A. Person"));
        assertEquals(before.get("contact_snapshot").toString(), after.get("contact_snapshot").toString());
        assertEquals(before.get("documents").toString(), after.get("documents").toString());
    }

    @Test
    public void templateSetReleaseDoesNotTouchPublished() {
        publishFirst();
        Map<String, Object> before = noticeRow("2026.1.0");

        testConsentNoticeService.releaseWordingSet("notice.v2", organisationData.getUser());

        Map<String, Object> after = noticeRow("2026.1.0");
        assertEquals(before.get("documents").toString(), after.get("documents").toString());
        assertEquals(templateSet.getId().intValue(), ((Number) after.get("template_set_id")).intValue());
    }

    @Test
    public void publishComposesWithdrawalNoticePerLanguage() throws Exception {
        publishFirst();

        Map<?, ?> documents = mapper.readValue(noticeRow("2026.1.0").get("documents").toString(), Map.class);
        assertFalse(documents.isEmpty());
        for (Object document : documents.values()) {
            assertFalse(((List<?>) ((Map<?, ?>) document).get("withdrawalSections")).isEmpty());
        }
    }

    /**
     * The fields avni-models' PublishedConsentNotice.fromResource reads from what avni-server#1145 will serve.
     */
    @Test
    public void publishedNoticeMatchesThePhoneModel() throws Exception {
        publishFirst();
        Map<String, Object> row = noticeRow("2026.1.0");

        Map<?, ?> documents = mapper.readValue(row.get("documents").toString(), Map.class);
        assertEquals(List.of("en"), List.copyOf(documents.keySet()));
        Map<?, ?> english = (Map<?, ?>) documents.get("en");
        assertTrue(english.get("sections") instanceof List);
        assertTrue(english.get("withdrawalSections") instanceof List);
        assertTrue(String.valueOf(english.get("hash")).matches("^[0-9a-f]{64}$"));
        assertEquals(List.of("en"), mapper.readValue(row.get("complete_languages").toString(), List.class));
        assertEquals(Boolean.TRUE, row.get("reconsent_required"));
        assertEquals(1, row.get("version_order"));
        assertNotNull(row.get("published_date_time"));
        assertEquals(Boolean.FALSE, row.get("is_voided"));
    }

    @Test
    public void cloneCopiesVersionRow() {
        PublishedConsentNotice first = publishFirst();
        String sourceUuid = first.getConsentNoticeVersion().getUuid();
        Map<String, Object> sourceBefore = versionRow(sourceUuid);

        ConsentNoticeVersion clone = cloneOf(first);

        Map<String, Object> cloneRow = versionRow(clone.getUuid());
        assertEquals("draft", cloneRow.get("status"));
        assertEquals(sourceBefore.get("id"), cloneRow.get("cloned_from_id"));
        assertNotEquals(sourceBefore.get("id"), cloneRow.get("id"));
        assertEquals(2, cloneRow.get("version_order"));
        assertNull(cloneRow.get("version_label"));
        assertEquals(sourceBefore, versionRow(sourceUuid));
    }

    @Test
    public void editingACloneLeavesThePublishedVersionUntouched() {
        PublishedConsentNotice first = publishFirst();
        String sourceUuid = first.getConsentNoticeVersion().getUuid();
        Map<String, Object> sourceBefore = versionRow(sourceUuid);
        Map<String, Object> noticeBefore = noticeRow("2026.1.0");
        ConsentNoticeVersion clone = cloneOf(first);

        ConsentNoticeVersion edited = service.get(clone.getUuid());
        edited.setTemplateSet(testConsentNoticeService.releaseWordingSet("notice.v2", organisationData.getUser()));
        edited.setVersion(edited.getVersion() + 1);
        versionRepository.saveAndFlush(edited);

        assertEquals(1, versionRow(clone.getUuid()).get("version"));
        assertEquals(sourceBefore, versionRow(sourceUuid));
        assertEquals(noticeBefore, noticeRow("2026.1.0"));
    }

    @Test
    public void theBundleImportNeverGetsAPublishedVersion() {
        PublishedConsentNotice first = publishFirst();

        ConsentNoticeVersion forBundle = service.draftForBundle(subjectType);

        assertFalse(forBundle.isPublished());
        assertEquals("draft", versionRow(forBundle.getUuid()).get("status"));
        assertEquals(versionRow(first.getConsentNoticeVersion().getUuid()).get("id"), versionRow(forBundle.getUuid()).get("cloned_from_id"));
        assertEquals(forBundle.getUuid(), service.draftForBundle(subjectType).getUuid());
    }

    @Test
    public void organisationResetWorksWithPublishedNotices() {
        PublishedConsentNotice first = publishFirst();
        service.publish(cloneOf(first).getUuid(), "2026.2.0", false);
        cloneOf(liveNotice());

        resetMetadataOf(organisationData.getOrganisationId());

        assertNoNoticesLeftFor(organisationData.getOrganisationId());
        assertEquals("released", jdbcTemplate.queryForObject("select status from public.consent_template_set where id = ?", String.class, templateSet.getId()));
    }

    /**
     * A child organisation sees its parent's subject types, but may start a notice draft only for one it uses itself.
     */
    @Test
    public void aChildCannotStartADraftForAParentsSubjectTypeItDoesNotUse() {
        TestDataSetupService.TestOrganisationData parent = testDataSetupService.setupOrganisation("draftparent");
        asAdmin(parent);
        SubjectType household = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Household").build());
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("update public.organisation set parent_organisation_id = ? where id = ?", parent.getOrganisationId(), organisationData.getOrganisationId());
        asAdmin();

        BadRequestError refused = assertThrows(BadRequestError.class, () -> service.createDraft(household.getUuid()));

        assertEquals(String.format("SubjectType 'Household' (%s) is not available in this organisation", household.getUuid()), refused.getMessage());
        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.consent_notice_version where organisation_id = ?", Integer.class, organisationData.getOrganisationId()));
    }

    /**
     * A child organisation's metadata delete runs each repository's batch delete under the child's login (the parent
     * branch of OrganisationService.deleteMetadata), notices first. This runs exactly those two deletes, with notices
     * in both the child and its parent: the child's go, the parent's stay. The whole child reset is not run here: on
     * 19.0 @ 3f0e7faac it fails on group_dashboard and dashboard_filter even with no notices, before and after this card.
     */
    @Test
    public void aChildOrganisationsNoticeDeletesTakeOnlyItsOwnNotices() {
        TestDataSetupService.TestOrganisationData parent = testDataSetupService.setupOrganisation("noticeparent");
        asAdmin(parent);
        SubjectType parentPerson = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        testConsentNoticeService.giveContact(organisationRepository.findOne(parent.getOrganisationId()));
        service.publish(testConsentNoticeService.publishableDraft(parentPerson).getUuid(), "2026.1.0", true);
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("update public.organisation set parent_organisation_id = ? where id = ?", parent.getOrganisationId(), organisationData.getOrganisationId());
        PublishedConsentNotice first = publishFirst();
        service.publish(cloneOf(first).getUuid(), "2026.2.0", false);
        cloneOf(liveNotice());

        asAdmin();
        // avniproject/avni-server#1140's parts go first, as getMetadataJpaRepositories lists them
        purposeLinkRepository.deleteAllInBatch();
        recipientRepository.deleteAllInBatch();
        purposeRepository.deleteAllInBatch();
        dataItemRepository.deleteAllInBatch();
        publishedRepository.deleteAllInBatch();
        versionRepository.deleteAllInBatch();

        assertNoNoticesLeftFor(organisationData.getOrganisationId(), false);
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select count(*)::int from public.published_consent_notice where organisation_id = ?", Integer.class, parent.getOrganisationId()));
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select count(*)::int from public.consent_notice_version where organisation_id = ?", Integer.class, parent.getOrganisationId()));
    }

    /**
     * Delete metadata with every kind of notice part present: data items, a draft whose purpose covers a programme and
     * an encounter type, recipients, and a published version (avniproject/avni-server#1140, Testing Gotcha 3).
     */
    @Test
    public void deleteMetadataWorksWithNoticePartsPresent() {
        PublishedConsentNotice first = publishFirst();
        ConsentNoticeVersion draft = cloneOf(first);
        org.avni.server.domain.Program pregnancy = testProgramService.addProgram(new org.avni.server.domain.factory.metadata.ProgramBuilder()
                .withName("Pregnancy").withUuid(java.util.UUID.randomUUID().toString()).build(), subjectType);
        org.avni.server.domain.EncounterType visit = testEncounterTypeService.addGeneralEncounterTypeAndGetFormMapping("Home visit", subjectType).getEncounterType();
        org.avni.server.web.request.consent.ConsentNoticeTreeContract tree = TestConsentNoticeService.completeTree(service.get(draft.getUuid()).getVersion(), subjectType.getUuid());
        var purpose = tree.purposes().get(0);
        treeService.save(draft.getUuid(), new org.avni.server.web.request.consent.ConsentNoticeTreeContract(tree.version(), null, tree.domain(), tree.headingCode(),
                tree.retentionCount(), tree.retentionUnit(), tree.retentionTrigger(), tree.withdrawalChannels(), tree.withdrawalEffect(), tree.replyDays(),
                List.of(new org.avni.server.web.request.consent.ConsentNoticeTreeContract.PurposeContract(purpose.uuid(), purpose.name(), purpose.categoryCode(),
                        null, purpose.dataItemCodes(), List.of(dataItem()), purpose.conditionCodes(), purpose.collectionMethodCodes(), purpose.internalTagCodes(),
                        List.of(new org.avni.server.web.request.consent.ConsentNoticeTreeContract.LinkContract(null, pregnancy.getUuid(), null),
                                new org.avni.server.web.request.consent.ConsentNoticeTreeContract.LinkContract(null, null, visit.getUuid())), null)),
                tree.recipients()));
        Map<String, Object> templateSetBefore = jdbcTemplate.queryForMap("select * from public.consent_template_set where id = ?", templateSet.getId());

        resetMetadataOf(organisationData.getOrganisationId());

        assertNoNoticesLeftFor(organisationData.getOrganisationId());
        assertEquals(templateSetBefore, jdbcTemplate.queryForMap("select * from public.consent_template_set where id = ?", templateSet.getId()));
    }

    /**
     * Delete data leaves notices alone: they are metadata.
     */
    @Test
    public void deleteDataWorksWithNoticePartsPresent() {
        PublishedConsentNotice first = publishFirst();
        ConsentNoticeVersion draft = cloneOf(first);
        dataItem();
        setUser(userRepository.getDefaultSuperAdmin());
        Map<String, Object> counts = noticeCounts(organisationData.getOrganisationId());
        asAdmin();

        organisationService.deleteTransactionalData(organisationRepository.findOne(organisationData.getOrganisationId()));

        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(counts, noticeCounts(organisationData.getOrganisationId()));
        assertEquals("draft", versionRow(draft.getUuid()).get("status"));
    }

    private String dataItem() {
        asAdmin();
        return personalDataItemService.create(new org.avni.server.web.request.consent.ConsentPersonalDataItemContract(null, "Ration card", "ID_NUMBERS", false, null, null)).getUuid();
    }

    private Map<String, Object> noticeCounts(Long organisationId) {
        return jdbcTemplate.queryForMap("select (select count(*) from consent_notice_version where organisation_id = ?) versions," +
                " (select count(*) from published_consent_notice where organisation_id = ?) notices," +
                " (select count(*) from consent_notice_purpose where organisation_id = ?) purposes," +
                " (select count(*) from consent_notice_purpose_link where organisation_id = ?) links," +
                " (select count(*) from consent_notice_recipient where organisation_id = ?) recipients," +
                " (select count(*) from consent_personal_data_item where organisation_id = ?) items",
                organisationId, organisationId, organisationId, organisationId, organisationId, organisationId);
    }

    private PublishedConsentNotice liveNotice() {
        String liveUuid = jdbcTemplate.queryForObject("select v.uuid from public.published_consent_notice n join public.consent_notice_version v on v.id = n.consent_notice_version_id where n.status = 'live' and n.organisation_id = ?",
                String.class, organisationData.getOrganisationId());
        PublishedConsentNotice notice = new PublishedConsentNotice();
        notice.setConsentNoticeVersion(service.get(liveUuid));
        return notice;
    }

    /**
     * As ImplementationController's delete does: transaction data first, then metadata, as the organisation's admin.
     */
    private void resetMetadataOf(Long organisationId) {
        asAdmin();
        org.avni.server.domain.Organisation organisation = organisationRepository.findOne(organisationId);
        organisationService.deleteTransactionalData(organisation);
        organisationService.deleteMetadata(organisation);
    }

    private void assertNoNoticesLeftFor(Long organisationId) {
        assertNoNoticesLeftFor(organisationId, true);
    }

    private void assertNoNoticesLeftFor(Long organisationId, boolean subjectTypesToo) {
        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.published_consent_notice where organisation_id = ?", Integer.class, organisationId));
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.consent_notice_version where organisation_id = ?", Integer.class, organisationId));
        for (String table : List.of("consent_notice_purpose_link", "consent_notice_recipient", "consent_notice_purpose", "consent_personal_data_item"))
            assertEquals(table, Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public." + table + " where organisation_id = ?", Integer.class, organisationId));
        if (subjectTypesToo)
            assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.subject_type where organisation_id = ?", Integer.class, organisationId));
    }

    // ---- the web routes ----

    private static final String ROUTE = "/web/consentNoticeVersion";

    @Test
    public void listShape() throws Exception {
        PublishedConsentNotice first = publishFirst();
        String draftUuid = postJson(ROUTE + "/" + first.getConsentNoticeVersion().getUuid() + "/clone", null, 200).get("uuid").toString();

        MvcResult result = mockMvc.perform(get(ROUTE).param("subjectTypeUuid", subjectType.getUuid()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].uuid").value(draftUuid))
                .andExpect(jsonPath("$[0].status").value("draft"))
                .andExpect(jsonPath("$[0].versionLabel").value(nullValue()))
                .andExpect(jsonPath("$[0].versionOrder").value(2))
                .andExpect(jsonPath("$[0].clonedFromUuid").value(first.getConsentNoticeVersion().getUuid()))
                .andExpect(jsonPath("$[0].publishedDateTime").value(nullValue()))
                .andExpect(jsonPath("$[0].publishedNoticeUuid").value(nullValue()))
                .andExpect(jsonPath("$[0].reconsentRequired").value(nullValue()))
                .andExpect(jsonPath("$[0].completeLanguages").value(nullValue()))
                .andExpect(jsonPath("$[1].status").value("live"))
                .andExpect(jsonPath("$[1].versionLabel").value("2026.1.0"))
                .andExpect(jsonPath("$[1].versionOrder").value(1))
                .andExpect(jsonPath("$[1].clonedFromUuid").value(nullValue()))
                .andExpect(jsonPath("$[1].templateSetUuid").value(templateSet.getUuid()))
                .andExpect(jsonPath("$[1].subjectTypeUuid").value(subjectType.getUuid()))
                .andExpect(jsonPath("$[1].publishedDateTime").value(notNullValue()))
                .andExpect(jsonPath("$[1].publishedNoticeUuid").value(first.getUuid()))
                .andExpect(jsonPath("$[1].reconsentRequired").value(true))
                .andExpect(jsonPath("$[1].completeLanguages", contains("en")))
                // 2: the draft's parts were saved once (avniproject/avni-server#1140), then it was published
                .andExpect(jsonPath("$[1].version").value(2))
                .andReturn();
        List<?> listed = mapper.readValue(result.getResponse().getContentAsString(), List.class);
        assertEquals(List.of("uuid", "subjectTypeUuid", "status", "versionLabel", "versionOrder", "clonedFromUuid", "templateSetUuid", "publishedDateTime",
                "publishedNoticeUuid", "reconsentRequired", "completeLanguages", "version"), List.copyOf(((Map<?, ?>) listed.get(0)).keySet()));
    }

    @Test
    public void startADraftThenReadIt() throws Exception {
        asAdmin();
        Map<?, ?> draft = postJson(ROUTE + "?subjectTypeUuid=" + subjectType.getUuid(), null, 200);
        assertEquals("draft", draft.get("status"));
        assertEquals(1, draft.get("versionOrder"));
        assertEquals(templateSet.getUuid(), draft.get("templateSetUuid"));

        mockMvc.perform(get(ROUTE + "/" + draft.get("uuid")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.uuid").value(draft.get("uuid").toString()))
                .andExpect(jsonPath("$.status").value("draft"));
        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE).param("subjectTypeUuid", subjectType.getUuid()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A draft already exists for Person (version 1). Open it, or publish it first"));
    }

    @Test
    public void startingADraftWithNoReleasedWordingAnswers404() throws Exception {
        asAdmin();
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.execute("TRUNCATE consent_withdrawal, consent, consent_notice_purpose_link, consent_notice_recipient, consent_notice_purpose, consent_personal_data_item, published_consent_notice, consent_notice_version, consent_template_set_language, consent_template_set");
        asAdmin();

        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE).param("subjectTypeUuid", subjectType.getUuid()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Avni's notice wording isn't set up on this server yet"));
    }

    @Test
    public void publishAnswersWithTheLiveSummary() throws Exception {
        asAdmin();
        testConsentNoticeService.giveContact(organisationRepository.findOne(organisationData.getOrganisationId()));
        String uuid = postJson(ROUTE + "?subjectTypeUuid=" + subjectType.getUuid(), null, 200).get("uuid").toString();
        testConsentNoticeService.complete(service.get(uuid));

        Map<?, ?> published = postJson(ROUTE + "/" + uuid + "/publish", Map.of("versionLabel", "2026.1.0", "reconsentRequired", false), 200);

        assertEquals("live", published.get("status"));
        assertEquals(uuid, published.get("uuid"));
        assertEquals("2026.1.0", published.get("versionLabel"));
        assertEquals(false, published.get("reconsentRequired"));
        assertEquals(List.of("en"), published.get("completeLanguages"));
        assertNotNull(published.get("publishedNoticeUuid"));
        assertNotNull(published.get("publishedDateTime"));
    }

    @Test
    public void duplicateLabelAnswers400NamingIt() throws Exception {
        PublishedConsentNotice first = publishFirst();
        String clone = postJson(ROUTE + "/" + first.getConsentNoticeVersion().getUuid() + "/clone", null, 200).get("uuid").toString();

        publish(clone, Map.of("versionLabel", "2026.1.0", "reconsentRequired", true))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("2026.1.0")))
                .andExpect(jsonPath("$.message", containsString("already used for Person")));
    }

    @Test
    public void labelsMustBeYearMajorMinorAndLaterThanEveryEarlierOne() throws Exception {
        PublishedConsentNotice first = publishFirst();
        String clone = postJson(ROUTE + "/" + first.getConsentNoticeVersion().getUuid() + "/clone", null, 200).get("uuid").toString();

        publish(clone, Map.of("versionLabel", "January", "reconsentRequired", true))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Version label January isn't in the form year.major.minor, such as 2026.1.0"));
        publish(clone, Map.of("versionLabel", "2025.9.0", "reconsentRequired", true))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Version 2025.9.0 must be later than 2026.1.0, the latest version of Person"));
        publish(clone, Map.of("versionLabel", "2026.10.0", "reconsentRequired", true)).andExpect(status().isOk());
        String next = postJson(ROUTE + "/" + clone + "/clone", null, 200).get("uuid").toString();
        publish(next, Map.of("versionLabel", "2026.9.0", "reconsentRequired", true))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Version 2026.9.0 must be later than 2026.10.0, the latest version of Person"));
    }

    /**
     * avni-webapp#1868: the publish dialog sends the version it showed the changes of. Someone else's save in between
     * refuses the publish, as a stale save is refused.
     */
    @Test
    public void publishOfAVersionChangedSinceTheDialogOpenedIsRefused() throws Exception {
        asAdmin();
        testConsentNoticeService.giveContact(organisationRepository.findOne(organisationData.getOrganisationId()));
        ConsentNoticeVersion draft = testConsentNoticeService.publishableDraft(subjectType);
        int shown = draft.getVersion();
        testConsentNoticeService.complete(draft);

        publish(draft.getUuid(), Map.of("versionLabel", "2026.1.0", "reconsentRequired", true, "version", shown))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This notice was changed by someone else since you opened it. Reload it and make your change again"));
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.published_consent_notice", Integer.class));

        publish(draft.getUuid(), Map.of("versionLabel", "2026.1.0", "reconsentRequired", true, "version", shown + 1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("live"));
    }

    @Test
    public void publishWithoutTheReconsentChoiceIsRefused() throws Exception {
        PublishedConsentNotice first = publishFirst();
        String clone = postJson(ROUTE + "/" + first.getConsentNoticeVersion().getUuid() + "/clone", null, 200).get("uuid").toString();

        publish(clone, Map.of("versionLabel", "2026.2.0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Choose whether people must consent again"));
    }

    @Test
    public void withoutPrivilegeEachWriteAnswers403WithAMessage() throws Exception {
        PublishedConsentNotice first = publishFirst();
        String published = first.getConsentNoticeVersion().getUuid();
        setUser(organisationData.getUser2());

        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE).param("subjectTypeUuid", subjectType.getUuid()))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.message", not(emptyOrNullString())));
        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE + "/" + published + "/clone"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.message", not(emptyOrNullString())));
        publish(published, Map.of("versionLabel", "2026.2.0", "reconsentRequired", true))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.message", not(emptyOrNullString())));
        mockMvc.perform(get(ROUTE).param("subjectTypeUuid", subjectType.getUuid())).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(1)));
        mockMvc.perform(get(ROUTE + "/" + published)).andExpect(status().isOk());
    }

    @Test
    public void unknownVersionAnswers404WithAMessage() throws Exception {
        asAdmin();
        mockMvc.perform(get(ROUTE + "/no-such-version"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.message").value("Notice version no-such-version not found"));
        mockMvc.perform(MockMvcRequestBuilders.post(ROUTE + "/no-such-version/clone"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.message", containsString("no-such-version")));
        publish("no-such-version", Map.of("versionLabel", "2026.1.0", "reconsentRequired", true))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.message", containsString("no-such-version")));
        mockMvc.perform(get(ROUTE).param("subjectTypeUuid", "no-such-subject-type"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.message").value("Subject type no-such-subject-type not found"));
    }

    @Test
    public void aPublishedVersionCanNotBePublishedAgainThroughTheRoute() throws Exception {
        PublishedConsentNotice first = publishFirst();

        publish(first.getConsentNoticeVersion().getUuid(), Map.of("versionLabel", "2026.2.0", "reconsentRequired", true))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Version 2026.1.0 is published and can't be changed. Clone it to make a new draft"));
    }

    private org.springframework.test.web.servlet.ResultActions publish(String uuid, Map<String, Object> body) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.post(ROUTE + "/" + uuid + "/publish").contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)));
    }

    private Map<?, ?> postJson(String path, Object body, int expectedStatus) throws Exception {
        var request = MockMvcRequestBuilders.post(path);
        if (body != null) request = request.contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
        MvcResult result = mockMvc.perform(request).andReturn();
        assertEquals(result.getResponse().getContentAsString(), expectedStatus, result.getResponse().getStatus());
        return mapper.readValue(result.getResponse().getContentAsString(), Map.class);
    }

    private PublishedConsentNotice publishFirst() {
        asAdmin();
        testConsentNoticeService.giveContact(organisationRepository.findOne(organisationData.getOrganisationId()));
        ConsentNoticeVersion draft = testConsentNoticeService.publishableDraft(subjectType);
        return service.publish(draft.getUuid(), "2026.1.0", true);
    }

    private ConsentNoticeVersion cloneOf(PublishedConsentNotice notice) {
        return service.cloneToDraft(notice.getConsentNoticeVersion().getUuid());
    }

    private void assertNothingChanged(ConsentNoticeVersion draft) {
        assertEquals("live", noticeRow("2026.1.0").get("status"));
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.published_consent_notice where version_label = '2026.2.0'", Integer.class));
        assertEquals("draft", versionRow(draft.getUuid()).get("status"));
        assertNull(versionRow(draft.getUuid()).get("version_label"));
    }

    private Map<String, Object> noticeRow(String label) {
        return jdbcTemplate.queryForMap("select * from public.published_consent_notice where version_label = ?", label);
    }

    private Map<String, Object> versionRow(String uuid) {
        return jdbcTemplate.queryForMap("select * from public.consent_notice_version where uuid = ?", uuid);
    }

    /**
     * An organisation admin: a user in a group with every privilege, as the Administrators group is.
     */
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

    private ConsentNoticeVersion version(int order, ConsentNoticeVersion.Status status) {
        ConsentNoticeVersion version = new ConsentNoticeVersion();
        version.assignUUID();
        version.setSubjectType(subjectType);
        version.setVersionOrder(order);
        version.setTemplateSet(templateSet);
        if (status == ConsentNoticeVersion.Status.published) version.markPublished("2026." + order + ".0");
        return version;
    }

    private PublishedConsentNotice notice(ConsentNoticeVersion version, String label) {
        PublishedConsentNotice notice = new PublishedConsentNotice();
        notice.assignUUID();
        notice.setSubjectType(subjectType);
        notice.setConsentNoticeVersion(version);
        notice.setVersionLabel(label);
        notice.setVersionOrder(version.getVersionOrder());
        notice.setDocuments(new JsonObject().with("en", Map.of("sections", List.of(), "withdrawalSections", List.of(), "hash", "h")));
        notice.setCompleteLanguages(List.of("en"));
        notice.setContactSnapshot(new JsonObject().with("name", "Asha"));
        notice.setReconsentRequired(true);
        notice.setTemplateSet(templateSet);
        notice.setPublishedDateTime(DateTime.now());
        return notice;
    }

    // Also dropped by tear-down.sql, so a run killed between create and drop cannot leave every later publish failing.
    private void dropFailingPublishTrigger() {
        jdbcTemplate.execute("drop trigger if exists test_fail_version_publish on public.consent_notice_version");
        jdbcTemplate.execute("drop function if exists public.test_fail_version_publish()");
    }
}
