package org.avni.server.service.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.factory.access.TestGroupBuilder;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.BundleService;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.util.BadRequestError;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract;
import org.avni.server.web.request.consent.ConsentPersonalDataItemContract;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.*;

/**
 * The metadata bundle's notice files: the organisation's data items and its notice drafts' parts, never a published
 * notice. Organisations A and B share an organisation group.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentNoticeBundleTest extends AbstractControllerIntegrationTest {
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private ConsentNoticeVersionService versionService;
    @Autowired
    private ConsentPersonalDataItemService dataItemService;
    @Autowired
    private BundleService bundleService;
    @Autowired
    private ConsentNoticeBundleService consentNoticeBundleService;
    @Autowired
    private ConsentNoticeTreeService treeService;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TestDataSetupService.TestOrganisationData a;
    private TestDataSetupService.TestOrganisationData b;
    private SubjectType aPerson;
    private SubjectType aHousehold;
    private SubjectType bPerson;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        a = testDataSetupService.setupOrganisation("bundlea");
        b = testDataSetupService.setupOrganisation("bundleb");
        testConsentNoticeService.releaseNoticeV1(null);
        Long groupId = jdbcTemplate.queryForObject("insert into public.organisation_group (name, db_user, account_id) select 'Bundle group', 'bundle_group_login', account_id from public.organisation where id = ? returning id",
                Long.class, a.getOrganisationId());
        for (TestDataSetupService.TestOrganisationData member : List.of(a, b)) {
            jdbcTemplate.update("insert into public.organisation_group_organisation (name, organisation_group_id, organisation_id) values ('member', ?, ?)", groupId, member.getOrganisationId());
        }
        asAdmin(a);
        aPerson = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        aHousehold = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Household").build());
        testConsentNoticeService.giveContact(organisationRepository.findOne(a.getOrganisationId()));
        asAdmin(b);
        bPerson = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
    }

    @After
    public void removeTheGroup() {
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("delete from public.organisation_group_organisation where organisation_group_id in (select id from public.organisation_group where db_user = 'bundle_group_login')");
        jdbcTemplate.update("delete from public.organisation_group where db_user = 'bundle_group_login'");
    }

    @Test
    public void exportCarriesOnlyThisOrganisationsItemsAndDraft() throws Exception {
        asAdmin(b);
        testConsentNoticeService.publishableDraft(bPerson);
        dataItemService.create(new ConsentPersonalDataItemContract("b-item", "Boat", "LIVELIHOODS", false, null, null));
        asAdmin(a);
        dataItemService.create(new ConsentPersonalDataItemContract("a-item", "Ration card", "ID_NUMBERS", false, null, null));
        dataItemService.voidItem(dataItemService.create(new ConsentPersonalDataItemContract("a-gone", "Old", "ID_NUMBERS", false, null, null)).getUuid());
        ConsentNoticeVersion live = testConsentNoticeService.publishableDraft(aPerson);
        versionService.publish(live.getUuid(), "2026.1.0", true);
        ConsentNoticeVersion draft = versionService.cloneToDraft(live.getUuid());

        Map<String, String> files = export(a);

        List<Map<?, ?>> items = mapper.readValue(files.get("consentPersonalDataItems.json"), List.class);
        assertEquals(List.of("a-item", "a-gone"), items.stream().map(item -> item.get("uuid")).toList());
        assertEquals(true, items.get(1).get("voided"));
        assertEquals(List.of("uuid", "name", "groupCode", "isSensitive", "translations", "voided"), List.copyOf(items.get(0).keySet()));
        List<Map<?, ?>> elements = mapper.readValue(files.get("consentNoticeElements.json"), List.class);
        assertEquals(1, elements.size());
        Map<?, ?> entry = elements.get(0);
        assertEquals(aPerson.getUuid(), entry.get("subjectTypeUuid"));
        assertEquals(List.of("version", "subjectTypeUuid", "domain", "headingCode", "retentionCount", "retentionUnit", "retentionTrigger",
                "withdrawalChannels", "withdrawalEffect", "replyDays", "purposes", "recipients"), List.copyOf(entry.keySet()));
        assertNull(entry.get("version"));
        List<?> draftPurposeUuids = jdbcTemplate.queryForList("select p.uuid from consent_notice_purpose p join consent_notice_version v on v.id = p.consent_notice_version_id where v.uuid = ?", String.class, draft.getUuid());
        assertEquals(draftPurposeUuids, ((List<?>) entry.get("purposes")).stream().map(p -> ((Map<?, ?>) p).get("uuid")).toList());
        assertFalse(files.get("consentNoticeElements.json").contains(draft.getUuid()));
    }

    /**
     * Himesh, 10 Dec: elements behind a published version stay behind, and nothing of a published notice leaves.
     */
    @Test
    public void publishedNoticeIsNeverExported() throws Exception {
        asAdmin(a);
        ConsentNoticeVersion live = testConsentNoticeService.publishableDraft(aPerson);
        versionService.publish(live.getUuid(), "2026.1.0", true);
        ConsentNoticeVersion householdDraft = versionService.createDraft(aHousehold);

        Map<String, String> files = export(a);

        List<Map<?, ?>> elements = mapper.readValue(files.get("consentNoticeElements.json"), List.class);
        assertEquals(List.of(aHousehold.getUuid()), elements.stream().map(e -> e.get("subjectTypeUuid")).toList());
        String everything = String.join("\n", files.values());
        assertFalse(everything.contains(live.getUuid()));
        assertFalse(everything.contains(householdDraft.getUuid()));
        assertFalse(everything.contains("publishedConsentNotice"));
        assertFalse(everything.contains("published_consent_notice"));
        assertFalse(everything.contains("2026.1.0"));
        assertFalse(files.keySet().stream().anyMatch(name -> name.toLowerCase().contains("published")));
    }

    // ---- upload into another organisation, C, which has the same subject type (imported earlier in a real upload) ----

    @Test
    public void importMergesIntoTheDestinationDraft() throws Exception {
        Map<String, String> bundle = exportADraftWithPurpose();
        TestDataSetupService.TestOrganisationData c = destination();
        ConsentNoticeVersion cDraft = versionService.createDraft(cPerson);
        treeService.save(cDraft.getUuid(), TestConsentNoticeService.completeTree(0, cPerson.getUuid()));
        String p2 = treeService.read(versionService.get(cDraft.getUuid())).purposes().get(0).getUuid();

        upload(bundle);

        List<String> purposes = treeService.read(versionService.get(cDraft.getUuid())).purposes().stream().map(p -> p.getUuid()).toList();
        assertEquals(Set.of("a-p1", p2), Set.copyOf(purposes));
        assertEquals("Ration card", dataItemService.get("a-item").getName());
        assertEquals(1, jdbcTemplate.queryForObject("select count(*)::int from consent_notice_version where organisation_id = ?", Integer.class, c.getOrganisationId()).intValue());
    }

    /**
     * Himesh, 10 Dec: an upload into an organisation with only a live notice makes a draft from it and changes nothing
     * published.
     */
    @Test
    public void importIntoAnOrganisationWithOnlyALiveVersionMakesADraftAndChangesNothingPublished() throws Exception {
        Map<String, String> bundle = exportADraftWithPurpose();
        TestDataSetupService.TestOrganisationData c = destination();
        testConsentNoticeService.giveContact(organisationRepository.findOne(c.getOrganisationId()));
        ConsentNoticeVersion live = testConsentNoticeService.publishableDraft(cPerson);
        versionService.publish(live.getUuid(), "2026.1.0", true);
        setUser(userRepository.getDefaultSuperAdmin());
        List<Map<String, Object>> before = publishedRows(c);
        asAdmin(c);

        upload(bundle);

        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(before, publishedRows(c));
        Map<String, Object> draft = jdbcTemplate.queryForMap("select * from consent_notice_version where organisation_id = ? and status = 'draft'", c.getOrganisationId());
        assertEquals(jdbcTemplate.queryForObject("select id from consent_notice_version where uuid = ?", Integer.class, live.getUuid()), draft.get("cloned_from_id"));
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select count(*)::int from consent_notice_purpose where consent_notice_version_id = ? and uuid = 'a-p1'", Integer.class, draft.get("id")));
    }

    @Test
    public void uploadingTheSameBundleTwiceChangesNothingTheSecondTime() throws Exception {
        Map<String, String> bundle = exportADraftWithPurpose();
        TestDataSetupService.TestOrganisationData c = destination();
        upload(bundle);
        setUser(userRepository.getDefaultSuperAdmin());
        List<Map<String, Object>> before = everyNoticeRow(c);
        assertFalse(before.isEmpty());
        asAdmin(c);
        Thread.sleep(20);

        upload(bundle);

        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(before, everyNoticeRow(c));
    }

    @Test
    public void importWithoutEditConsentNoticeIsRefused() throws Exception {
        Map<String, String> bundle = exportADraftWithPurpose();
        TestDataSetupService.TestOrganisationData c = destination();
        setUser(c.getUser2());

        assertThrows(AvniAccessException.class, () -> bundleService().saveDataItemsFromBundle(items(bundle)));
        assertThrows(AvniAccessException.class, () -> bundleService().saveElementsFromBundle(elements(bundle)));
        setUser(userRepository.getDefaultSuperAdmin());
        assertTrue(everyNoticeRow(c).isEmpty());
    }

    /**
     * Every export writes both notice files, as [] when the organisation has none. An ordinary upload of those empty
     * files needs neither Edit consent notice nor Avni's notice wording on the server, and changes nothing.
     */
    @Test
    public void emptyNoticeFilesNeedNoPrivilegeAndNoWordingAndChangeNothing() throws Exception {
        asAdmin(a);
        Map<String, String> bundle = export(a);
        assertEquals("[]", bundle.get("consentPersonalDataItems.json").replaceAll("\\s", ""));
        assertEquals("[]", bundle.get("consentNoticeElements.json").replaceAll("\\s", ""));
        TestDataSetupService.TestOrganisationData c = destination();
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.execute("truncate consent_template_set_language, consent_template_set cascade");
        setUser(c.getUser2());

        upload(bundle);
        asAdmin(c);
        upload(bundle);

        setUser(userRepository.getDefaultSuperAdmin());
        assertTrue(everyNoticeRow(c).isEmpty());
    }

    /**
     * Testing Gotcha 2, adapted: the destination's draft is on a later set that retires a code the bundle carries. It
     * merges; the warning goes to the server log (Q4).
     */
    @Test
    public void bundleWithARetiredCodeStillMerges() throws Exception {
        Map<String, String> bundle = exportADraftWithPurpose();
        JsonObject retiring = TestConsentNoticeService.noticeV1();
        retiring.put("name", "notice.v2");
        ((Map<String, Object>) ((Map<String, Object>) retiring.get("structure")).get("conditions"))
                .put("ORAL_CANCER", Map.of("deprecatedIn", "notice.v2", "replacedBy", "BREAST_CANCER"));
        testConsentNoticeService.releaseSet(retiring, null);
        TestDataSetupService.TestOrganisationData c = destination();

        upload(bundle);

        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals("[\"ORAL_CANCER\"]", jdbcTemplate.queryForObject("select condition_codes::text from consent_notice_purpose where uuid = 'a-p1' and organisation_id = ?", String.class, c.getOrganisationId()));
    }

    @Test
    public void codeMissingFromTheDestinationsSetRefusesTheFileNamingIt() throws Exception {
        Map<String, String> bundle = exportADraftWithPurpose();
        bundle.put("consentNoticeElements.json", bundle.get("consentNoticeElements.json").replace("\"ORAL_CANCER\"", "\"GONE_CONDITION\""));
        TestDataSetupService.TestOrganisationData c = destination();
        bundleService().saveDataItemsFromBundle(items(bundle));

        BadRequestError refused = assertThrows(BadRequestError.class, () -> bundleService().saveElementsFromBundle(elements(bundle)));

        assertEquals("consentNoticeElements.json can't be merged into the Person notice draft: Purpose \"Rations\": condition or topic: GONE_CONDITION isn't in Avni's wording set notice.v1", refused.getMessage());
        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from consent_notice_purpose where organisation_id = ?", Integer.class, c.getOrganisationId()));
    }

    /**
     * A bundle from before the one list of tags became three: its codes would otherwise be dropped in silence.
     */
    @Test
    public void aBundleWithTheOldTagCodesIsRefusedSayingWhatReplacedThem() throws Exception {
        Map<String, String> bundle = exportADraftWithPurpose();
        assertFalse(bundle.get("consentNoticeElements.json").contains("tagCodes"));
        bundle.put("consentNoticeElements.json", bundle.get("consentNoticeElements.json").replace("\"internalTagCodes\"", "\"tagCodes\""));
        TestDataSetupService.TestOrganisationData c = destination();
        bundleService().saveDataItemsFromBundle(items(bundle));

        BadRequestError refused = assertThrows(BadRequestError.class, () -> bundleService().saveElementsFromBundle(elements(bundle)));

        assertEquals("consentNoticeElements.json can't be merged into the Person notice draft: Purpose \"Rations\": " +
                "this comes from an older version of Avni, so its tags can't be read. For a bundle, export it again from an updated server; on the Consent Notices page, reload the page", refused.getMessage());
        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from consent_notice_purpose where organisation_id = ?", Integer.class, c.getOrganisationId()));
    }

    /**
     * Old exports write tagCodes as [] for a purpose without tags: there is nothing to lose, so it merges.
     */
    @Test
    public void aBundleWithEmptyOldTagCodesMerges() throws Exception {
        Map<String, String> bundle = exportADraftWithPurpose();
        TestDataSetupService.TestOrganisationData c = destination();
        for (String empty : List.of("[]", "null")) {
            Map<String, String> old = new HashMap<>(bundle);
            old.put("consentNoticeElements.json", bundle.get("consentNoticeElements.json").replaceAll("\"internalTagCodes\"\\s*:\\s*\\[[^\\]]*]", "\"tagCodes\" : " + empty));
            assertTrue(old.get("consentNoticeElements.json").contains("\"tagCodes\" : " + empty));

            upload(old);

            setUser(userRepository.getDefaultSuperAdmin());
            assertEquals("[]", jdbcTemplate.queryForObject("select internal_tag_codes::text from consent_notice_purpose where uuid = 'a-p1' and organisation_id = ?", String.class, c.getOrganisationId()));
            asAdmin(c);
        }
    }

    @Test
    public void dataItemsMergeByUuidAndAVoidFreesTheName() throws Exception {
        Map<String, String> first = exportADraftWithPurpose();
        TestDataSetupService.TestOrganisationData c = destination();
        upload(first);
        asAdmin(a);
        dataItemService.update("a-item", new ConsentPersonalDataItemContract(null, "Ration card number", "ID_NUMBERS", true, null, null));
        dataItemService.create(new ConsentPersonalDataItemContract("a-new", "Boat", "LIVELIHOODS", false, null, null));
        dataItemService.voidItem(dataItemService.create(new ConsentPersonalDataItemContract("a-never", "Never seen", "LIVELIHOODS", false, null, null)).getUuid());
        Map<String, String> second = export(a);
        asAdmin(c);

        bundleService().saveDataItemsFromBundle(items(second));
        assertEquals("Ration card number", dataItemService.get("a-item").getName());
        assertTrue(dataItemService.get("a-item").isSensitive());
        assertEquals("Boat", dataItemService.get("a-new").getName());
        assertThrows(jakarta.persistence.EntityNotFoundException.class, () -> dataItemService.get("a-never"));

        asAdmin(a);
        dataItemService.voidItem("a-item");
        Map<String, String> third = export(a);
        asAdmin(c);
        bundleService().saveDataItemsFromBundle(items(third));

        assertTrue(dataItemService.get("a-item").isVoided());
        dataItemService.create(new ConsentPersonalDataItemContract(null, "Ration card number", "ID_NUMBERS", false, null, null));
    }

    @Test
    public void dataItemNamedLikeAnotherLiveItemIsRefusedNamingIt() throws Exception {
        Map<String, String> bundle = exportADraftWithPurpose();
        TestDataSetupService.TestOrganisationData c = destination();
        dataItemService.create(new ConsentPersonalDataItemContract("c-item", "ration CARD", "ID_NUMBERS", false, null, null));

        BadRequestError refused = assertThrows(BadRequestError.class, () -> bundleService().saveDataItemsFromBundle(items(bundle)));

        assertEquals("Personal data item Ration card (a-item) can't be merged: this organisation already has a personal data item named ration CARD", refused.getMessage());
        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(List.of("c-item"), jdbcTemplate.queryForList("select uuid from consent_personal_data_item where organisation_id = ?", String.class, c.getOrganisationId()));
    }

    @Test
    public void dataItemWithANameLongerThan255CharactersIsRefusedNamingIt() throws Exception {
        TestDataSetupService.TestOrganisationData c = destination();
        String longName = "Ration shop visits " + "x".repeat(250);
        ConsentPersonalDataItemContract[] items = {new ConsentPersonalDataItemContract("long-item", longName, "LIVELIHOODS", false, null, null)};

        BadRequestError refused = assertThrows(BadRequestError.class, () -> bundleService().saveDataItemsFromBundle(items));

        assertEquals("Personal data item \"Ration shop visits xxxxxxxxxxxxxxxxxxxxx…\" (long-item) can't be merged: its name is longer than 255 characters",
                refused.getMessage());
        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(List.of(), jdbcTemplate.queryForList("select uuid from consent_personal_data_item where organisation_id = ?", String.class, c.getOrganisationId()));
    }

    /**
     * The destination is a child organisation that sees its parent's Person subject type but does not use it: the
     * entry is refused, and no draft is started for it.
     */
    @Test
    public void entryForAParentsSubjectTypeTheDestinationDoesNotUseIsRefused() throws Exception {
        Map<String, String> bundle = exportADraftWithPurpose();
        TestDataSetupService.TestOrganisationData parent = testDataSetupService.setupOrganisation("bundleparent");
        asAdmin(parent);
        testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setUuid(aPerson.getUuid()).setName("Person").build());
        TestDataSetupService.TestOrganisationData c = testDataSetupService.setupOrganisation("bundlechild");
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("update public.organisation set parent_organisation_id = ? where id = ?", parent.getOrganisationId(), c.getOrganisationId());
        asAdmin(c);
        bundleService().saveDataItemsFromBundle(items(bundle));

        BadRequestError refused = assertThrows(BadRequestError.class, () -> bundleService().saveElementsFromBundle(elements(bundle)));

        assertEquals(String.format("consentNoticeElements.json: SubjectType 'Person' (%s) is not available in this organisation", aPerson.getUuid()), refused.getMessage());
        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from consent_notice_version where organisation_id = ?", Integer.class, c.getOrganisationId()));
    }

    /**
     * The destination's draft already has a purpose and a recipient at display order 0. After the merge every live
     * purpose and recipient has its own place, and a second upload of the same bundle moves nothing.
     */
    @Test
    public void mergedPartsGetTheirOwnDisplayOrder() throws Exception {
        Map<String, String> bundle = exportADraftWithPurpose();
        TestDataSetupService.TestOrganisationData c = destination();
        ConsentNoticeVersion cDraft = versionService.createDraft(cPerson);
        treeService.save(cDraft.getUuid(), TestConsentNoticeService.completeTree(0, cPerson.getUuid()));

        upload(bundle);

        setUser(userRepository.getDefaultSuperAdmin());
        String purposeOrders = "select display_order from consent_notice_purpose where organisation_id = ? and not is_voided order by display_order";
        String recipientOrders = "select display_order from consent_notice_recipient where organisation_id = ? and not is_voided order by display_order";
        assertEquals(List.of(0, 1), jdbcTemplate.queryForList(purposeOrders, Integer.class, c.getOrganisationId()));
        assertEquals(List.of(0, 1), jdbcTemplate.queryForList(recipientOrders, Integer.class, c.getOrganisationId()));
        List<Map<String, Object>> before = everyNoticeRow(c);
        asAdmin(c);
        upload(bundle);
        setUser(userRepository.getDefaultSuperAdmin());
        assertEquals(before, everyNoticeRow(c));
    }

    private SubjectType cPerson;

    /**
     * Organisation C, outside the group, with a Person subject type of the same uuid as A's, as a bundle upload's
     * subjectTypes.json leaves it. Signed in as C's admin.
     */
    private TestDataSetupService.TestOrganisationData destination() {
        TestDataSetupService.TestOrganisationData c = testDataSetupService.setupOrganisation("bundlec");
        asAdmin(c);
        cPerson = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setUuid(aPerson.getUuid()).setName("Person").build());
        return c;
    }

    private Map<String, String> exportADraftWithPurpose() throws Exception {
        asAdmin(a);
        dataItemService.create(new ConsentPersonalDataItemContract("a-item", "Ration card", "ID_NUMBERS", false, null, null));
        ConsentNoticeVersion draft = versionService.createDraft(aPerson);
        ConsentNoticeTreeContract tree = TestConsentNoticeService.completeTree(0, aPerson.getUuid());
        var purpose = tree.purposes().get(0);
        treeService.save(draft.getUuid(), new ConsentNoticeTreeContract(0, null, tree.domain(), tree.headingCode(), tree.retentionCount(), tree.retentionUnit(),
                tree.retentionTrigger(), tree.withdrawalChannels(), tree.withdrawalEffect(), tree.replyDays(),
                List.of(new ConsentNoticeTreeContract.PurposeContract("a-p1", "Rations", purpose.categoryCode(), null, purpose.dataItemCodes(), List.of("a-item"),
                        purpose.conditionCodes(), purpose.collectionMethodCodes(), purpose.internalTagCodes(), purpose.links(), new JsonObject().with("hi_IN", Map.of("name", Map.of("text", "Rashan", "source", "Rations"))))),
                List.of(new ConsentNoticeTreeContract.RecipientContract("a-r1", "HEALTH_PROVIDER", "District hospital", List.of("a-p1"), null))));
        return export(a);
    }

    private void upload(Map<String, String> bundle) throws Exception {
        bundleService().saveDataItemsFromBundle(items(bundle));
        bundleService().saveElementsFromBundle(elements(bundle));
    }

    private ConsentNoticeBundleService bundleService() {
        return consentNoticeBundleService;
    }

    private ConsentPersonalDataItemContract[] items(Map<String, String> bundle) throws Exception {
        return mapper.readValue(bundle.get("consentPersonalDataItems.json"), ConsentPersonalDataItemContract[].class);
    }

    private ConsentNoticeTreeContract[] elements(Map<String, String> bundle) throws Exception {
        return mapper.readValue(bundle.get("consentNoticeElements.json"), ConsentNoticeTreeContract[].class);
    }

    private List<Map<String, Object>> publishedRows(TestDataSetupService.TestOrganisationData organisation) {
        List<Map<String, Object>> rows = new ArrayList<>();
        rows.addAll(jdbcTemplate.queryForList("select * from published_consent_notice where organisation_id = ? order by id", organisation.getOrganisationId()));
        rows.addAll(jdbcTemplate.queryForList("select * from consent_notice_version where organisation_id = ? and status = 'published' order by id", organisation.getOrganisationId()));
        rows.addAll(jdbcTemplate.queryForList("select p.* from consent_notice_purpose p join consent_notice_version v on v.id = p.consent_notice_version_id where v.status = 'published' and p.organisation_id = ? order by p.id", organisation.getOrganisationId()));
        rows.addAll(jdbcTemplate.queryForList("select l.* from consent_notice_purpose_link l join consent_notice_version v on v.id = l.consent_notice_version_id where v.status = 'published' and l.organisation_id = ? order by l.id", organisation.getOrganisationId()));
        rows.addAll(jdbcTemplate.queryForList("select r.* from consent_notice_recipient r join consent_notice_version v on v.id = r.consent_notice_version_id where v.status = 'published' and r.organisation_id = ? order by r.id", organisation.getOrganisationId()));
        return rows;
    }

    private List<Map<String, Object>> everyNoticeRow(TestDataSetupService.TestOrganisationData organisation) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (String table : List.of("consent_notice_version", "published_consent_notice", "consent_notice_purpose", "consent_notice_purpose_link",
                "consent_notice_recipient", "consent_personal_data_item"))
            rows.addAll(jdbcTemplate.queryForList("select * from " + table + " where organisation_id = ? order by id", organisation.getOrganisationId()));
        return rows;
    }

    private Map<String, String> export(TestDataSetupService.TestOrganisationData organisation) throws Exception {
        Organisation org = organisationRepository.findOne(organisation.getOrganisationId());
        byte[] zip = bundleService.createBundle(org, false).toByteArray();
        Map<String, String> files = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) files.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        return files;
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
