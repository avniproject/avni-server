package org.avni.server.web.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.factory.access.TestGroupBuilder;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.OrganisationConfigService;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.avni.server.service.consent.ConsentNoticeTreeService;
import org.avni.server.service.consent.ConsentPersonalDataItemService;
import org.avni.server.service.consent.ConsentNoticeVersionService;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract;
import org.avni.server.web.request.consent.ConsentPersonalDataItemContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.PurposeContract;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.UnaryOperator;

import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.Assert.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * What changed since the live notice, for avni-webapp#1868's publish dialog (avniproject/avni-server#1155):
 * GET /web/consentNoticeVersion/{uuid}/changes.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentNoticeChangesIntegrationTest extends AbstractControllerIntegrationTest {
    private static final String ROUTE = "/web/consentNoticeVersion";
    // Labels use the year at publish, so the test publishes in the current year whenever it runs
    private static final int YEAR = LocalDate.now().getYear();
    private static final String FIRST = YEAR + ".1.0";

    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private ConsentNoticeVersionService versionService;
    @Autowired
    private ConsentNoticeTreeService treeService;
    @Autowired
    private OrganisationConfigService organisationConfigService;
    @Autowired
    private ConsentPersonalDataItemService dataItemService;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;

    private TestDataSetupService.TestOrganisationData organisationData;
    private SubjectType subjectType;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        organisationData = testDataSetupService.setupOrganisation();
        asAdmin(organisationData);
        subjectType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        testConsentNoticeService.releaseNoticeV1(organisationData.getUser());
        testConsentNoticeService.giveContact(organisationRepository.findOne(organisationData.getOrganisationId()));
    }

    @Test
    public void firstDraftHasNoChangesAndSuggestsYearOneZero() throws Exception {
        ConsentNoticeVersion draft = testConsentNoticeService.publishableDraft(subjectType);

        MvcResult result = mockMvc.perform(get(ROUTE + "/" + draft.getUuid() + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.liveVersionUuid").value(nullValue()))
                .andExpect(jsonPath("$.liveVersionLabel").value(nullValue()))
                .andExpect(jsonPath("$.changes", hasSize(0)))
                .andExpect(jsonPath("$.suggestedLabel").value(FIRST))
                .andExpect(jsonPath("$.suggestedReconsent").value(true))
                .andReturn();
        Map<?, ?> answer = mapper.readValue(result.getResponse().getContentAsString(StandardCharsets.UTF_8), Map.class);
        assertEquals(List.of("liveVersionUuid", "liveVersionLabel", "changes", "suggestedLabel", "suggestedReconsent"), List.copyOf(answer.keySet()));
    }

    @Test
    public void renamedPurposeShowsAsOneRename() throws Exception {
        String liveUuid = publishFirst();
        String draft = cloneAndEdit(liveUuid, contract -> withPurpose(contract, purpose -> new PurposeContract(purpose.uuid(), "Screening",
                purpose.categoryCode(), purpose.detail(), purpose.dataItemCodes(), purpose.orgDataItemUuids(), purpose.conditionCodes(), purpose.collectionMethodCodes(), purpose.internalTagCodes(), purpose.links(), purpose.translations())));
        String purposeUuid = firstPurposeUuid(draft);

        MvcResult result = mockMvc.perform(get(ROUTE + "/" + draft + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.liveVersionUuid").value(liveUuid))
                .andExpect(jsonPath("$.liveVersionLabel").value(FIRST))
                .andExpect(jsonPath("$.changes", hasSize(1)))
                .andExpect(jsonPath("$.changes[0].kind").value("purposeRenamed"))
                .andExpect(jsonPath("$.changes[0].elementUuid").value(purposeUuid))
                .andExpect(jsonPath("$.changes[0].needsFreshConsent").value(false))
                .andExpect(jsonPath("$.changes[0].text").value("Purpose \"Screening and early detection\" is now called \"Screening\""))
                .andExpect(jsonPath("$.suggestedLabel").value(YEAR + ".1.1"))
                .andExpect(jsonPath("$.suggestedReconsent").value(false))
                .andReturn();
        Map<?, ?> change = (Map<?, ?>) ((List<?>) mapper.readValue(result.getResponse().getContentAsString(StandardCharsets.UTF_8), Map.class).get("changes")).get(0);
        assertEquals(List.of("kind", "elementUuid", "needsFreshConsent", "text"), List.copyOf(change.keySet()));
    }

    @Test
    public void addedDataItemSuggestsReconsentAndTheNextMajor() throws Exception {
        String draft = cloneAndEdit(publishFirst(), contract -> withPurpose(contract, purpose -> {
            List<String> codes = new ArrayList<>(purpose.dataItemCodes());
            codes.add("PHOTO_OF_YOUR_FACE");
            return new PurposeContract(purpose.uuid(), purpose.name(), purpose.categoryCode(), purpose.detail(), codes,
                    purpose.orgDataItemUuids(), purpose.conditionCodes(), purpose.collectionMethodCodes(), purpose.internalTagCodes(), purpose.links(), purpose.translations());
        }));

        mockMvc.perform(get(ROUTE + "/" + draft + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.changes", hasSize(1)))
                .andExpect(jsonPath("$.changes[0].kind").value("dataItemAdded"))
                .andExpect(jsonPath("$.changes[0].needsFreshConsent").value(true))
                .andExpect(jsonPath("$.changes[0].text").value("\"Screening and early detection\" now also collects: Photo of your face"))
                .andExpect(jsonPath("$.suggestedLabel").value(YEAR + ".2.0"))
                .andExpect(jsonPath("$.suggestedReconsent").value(true));
    }

    @Test
    public void longerRetentionSuggestsReconsentShorterDoesNot() throws Exception {
        String liveUuid = publishFirst();
        String draft = cloneAndEdit(liveUuid, contract -> withRetention(contract, 6, "YEARS"));

        mockMvc.perform(get(ROUTE + "/" + draft + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.changes", hasSize(1)))
                .andExpect(jsonPath("$.changes[0].kind").value("retentionLonger"))
                .andExpect(jsonPath("$.changes[0].elementUuid").value(nullValue()))
                .andExpect(jsonPath("$.changes[0].needsFreshConsent").value(true))
                .andExpect(jsonPath("$.suggestedLabel").value(YEAR + ".2.0"))
                .andExpect(jsonPath("$.suggestedReconsent").value(true));

        edit(draft, contract -> withRetention(contract, 48, "MONTHS"));

        mockMvc.perform(get(ROUTE + "/" + draft + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.changes", hasSize(1)))
                .andExpect(jsonPath("$.changes[0].kind").value("retentionShorter"))
                .andExpect(jsonPath("$.changes[0].needsFreshConsent").value(false))
                .andExpect(jsonPath("$.suggestedLabel").value(YEAR + ".1.1"))
                .andExpect(jsonPath("$.suggestedReconsent").value(false));
    }

    @Test
    public void contactChangedSinceLiveIsListed() throws Exception {
        String draft = versionService.cloneToDraft(publishFirst()).getUuid();
        Map<String, Object> contact = TestConsentNoticeService.contact();
        contact.put("phone", "9000000001");
        organisationConfigService.restoreDataProtectionContact(organisationRepository.findOne(organisationData.getOrganisationId()), contact);

        mockMvc.perform(get(ROUTE + "/" + draft + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.liveVersionLabel").value(FIRST))
                .andExpect(jsonPath("$.changes", hasSize(1)))
                .andExpect(jsonPath("$.changes[0].kind").value("contactChanged"))
                .andExpect(jsonPath("$.changes[0].elementUuid").value(nullValue()))
                .andExpect(jsonPath("$.changes[0].needsFreshConsent").value(false))
                .andExpect(jsonPath("$.suggestedReconsent").value(false));
    }

    @Test
    public void dataItemEditedAfterPublishingNeedsFreshConsent() throws Exception {
        String item = dataItemService.create(new ConsentPersonalDataItemContract("ration-card", "Ration card", "ID_NUMBERS", false, null, null)).getUuid();
        String draft = versionService.cloneToDraft(publishFirstUsing(item)).getUuid();
        dataItemService.update(item, new ConsentPersonalDataItemContract(item, "Ration card number", "ID_NUMBERS", true, null, null));

        mockMvc.perform(get(ROUTE + "/" + draft + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.changes", hasSize(1)))
                .andExpect(jsonPath("$.changes[0].kind").value("dataItemChanged"))
                .andExpect(jsonPath("$.changes[0].elementUuid").value(item))
                .andExpect(jsonPath("$.changes[0].needsFreshConsent").value(true))
                .andExpect(jsonPath("$.changes[0].text").value("Data item \"Ration card number\" was edited"))
                .andExpect(jsonPath("$.suggestedReconsent").value(true));
    }

    @Test
    public void dataItemTheLiveNoticeDoesNotUseListsNothingNew() throws Exception {
        String item = dataItemService.create(new ConsentPersonalDataItemContract("ration-card", "Ration card", "ID_NUMBERS", false, null, null)).getUuid();
        String draft = cloneAndEdit(publishFirst(), contract -> withOrgItem(contract, item));
        dataItemService.update(item, new ConsentPersonalDataItemContract(item, "Ration card number", "ID_NUMBERS", false, null, null));

        mockMvc.perform(get(ROUTE + "/" + draft + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.changes", hasSize(1)))
                .andExpect(jsonPath("$.changes[0].kind").value("dataItemAdded"));
    }

    @Test
    public void dataItemEditedBeforePublishingListsNothing() throws Exception {
        String item = dataItemService.create(new ConsentPersonalDataItemContract("ration-card", "Ration card", "ID_NUMBERS", false, null, null)).getUuid();
        dataItemService.update(item, new ConsentPersonalDataItemContract(item, "Ration card number", "ID_NUMBERS", false, null, null));
        // An edit in the same millisecond as publishing counts as after it, so keep the two apart
        Thread.sleep(5);
        String draft = versionService.cloneToDraft(publishFirstUsing(item)).getUuid();

        mockMvc.perform(get(ROUTE + "/" + draft + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.changes", hasSize(0)));
    }

    @Test
    public void unchangedCloneHasNoChanges() throws Exception {
        String draft = versionService.cloneToDraft(publishFirst()).getUuid();

        mockMvc.perform(get(ROUTE + "/" + draft + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.liveVersionLabel").value(FIRST))
                .andExpect(jsonPath("$.changes", hasSize(0)))
                .andExpect(jsonPath("$.suggestedLabel").value(YEAR + ".1.1"))
                .andExpect(jsonPath("$.suggestedReconsent").value(false));
    }

    @Test
    public void newWordingSetIsWordingOnly() throws Exception {
        String liveUuid = publishFirst();
        JsonObject v2 = TestConsentNoticeService.noticeV1();
        v2.put("name", "notice.v2");
        testConsentNoticeService.releaseSet(v2, organisationData.getUser());
        String draft = versionService.cloneToDraft(liveUuid).getUuid();

        mockMvc.perform(get(ROUTE + "/" + draft + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.changes", hasSize(1)))
                .andExpect(jsonPath("$.changes[0].kind").value("wordingSetChanged"))
                .andExpect(jsonPath("$.changes[0].needsFreshConsent").value(false))
                .andExpect(jsonPath("$.suggestedReconsent").value(false));
    }

    @Test
    public void suggestedLabelIsLaterThanEveryUsedLabel() throws Exception {
        String liveUuid = publishFirst();
        String second = versionService.cloneToDraft(liveUuid).getUuid();
        versionService.publish(second, YEAR + ".4.0", false);
        String draft = versionService.cloneToDraft(second).getUuid();

        mockMvc.perform(get(ROUTE + "/" + draft + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.liveVersionUuid").value(second))
                .andExpect(jsonPath("$.liveVersionLabel").value(YEAR + ".4.0"))
                .andExpect(jsonPath("$.suggestedLabel").value(YEAR + ".4.1"));
    }

    @Test
    public void aUserWithoutEditConsentNoticeCanRead() throws Exception {
        String draft = versionService.cloneToDraft(publishFirst()).getUuid();
        setUser(organisationData.getUser2());

        mockMvc.perform(get(ROUTE + "/" + draft + "/changes")).andExpect(status().isOk())
                .andExpect(jsonPath("$.liveVersionLabel").value(FIRST));
    }

    @Test
    public void publishedVersionIsRefused() throws Exception {
        String liveUuid = publishFirst();

        mockMvc.perform(get(ROUTE + "/" + liveUuid + "/changes")).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Only a draft has changes to check"));
    }

    @Test
    public void unknownOrAnotherOrganisationsDraftIs404() throws Exception {
        TestDataSetupService.TestOrganisationData other = testDataSetupService.setupOrganisation("changesother");
        asAdmin(other);
        SubjectType otherType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        String otherDraft = versionService.createDraft(otherType).getUuid();
        setUser(organisationData.getUser());

        mockMvc.perform(get(ROUTE + "/" + otherDraft + "/changes")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Notice version " + otherDraft + " not found"));
        mockMvc.perform(get(ROUTE + "/no-such-version/changes")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Notice version no-such-version not found"));
    }

    /**
     * Publishes the subject type's first notice in the current year; answers its version's uuid.
     */
    private String publishFirst() {
        ConsentNoticeVersion draft = testConsentNoticeService.publishableDraft(subjectType);
        versionService.publish(draft.getUuid(), FIRST, true);
        return draft.getUuid();
    }

    /**
     * As {@link #publishFirst()}, with the first purpose also collecting the organisation's data item.
     */
    private String publishFirstUsing(String itemUuid) {
        ConsentNoticeVersion draft = testConsentNoticeService.publishableDraft(subjectType);
        edit(draft.getUuid(), contract -> withOrgItem(contract, itemUuid));
        versionService.publish(draft.getUuid(), FIRST, true);
        return draft.getUuid();
    }

    private static ConsentNoticeTreeContract withOrgItem(ConsentNoticeTreeContract c, String itemUuid) {
        return withPurpose(c, purpose -> {
            List<String> items = new ArrayList<>(purpose.orgDataItemUuids());
            items.add(itemUuid);
            return new PurposeContract(purpose.uuid(), purpose.name(), purpose.categoryCode(), purpose.detail(), purpose.dataItemCodes(),
                    items, purpose.conditionCodes(), purpose.collectionMethodCodes(), purpose.internalTagCodes(), purpose.links(), purpose.translations());
        });
    }

    private String cloneAndEdit(String liveUuid, UnaryOperator<ConsentNoticeTreeContract> change) {
        String draft = versionService.cloneToDraft(liveUuid).getUuid();
        edit(draft, change);
        return draft;
    }

    private void edit(String draftUuid, UnaryOperator<ConsentNoticeTreeContract> change) {
        ConsentNoticeTreeContract stored = ConsentNoticeTreeService.toContract(treeService.read(versionService.get(draftUuid)));
        treeService.save(draftUuid, change.apply(stored));
    }

    private String firstPurposeUuid(String versionUuid) {
        return treeService.read(versionService.get(versionUuid)).purposes().get(0).getUuid();
    }

    private static ConsentNoticeTreeContract withPurpose(ConsentNoticeTreeContract c, UnaryOperator<PurposeContract> change) {
        List<PurposeContract> purposes = new ArrayList<>(c.purposes());
        purposes.set(0, change.apply(purposes.get(0)));
        return new ConsentNoticeTreeContract(c.version(), c.subjectTypeUuid(), c.domain(), c.headingCode(), c.retentionCount(), c.retentionUnit(),
                c.retentionTrigger(), c.withdrawalChannels(), c.withdrawalEffect(), c.replyDays(), purposes, c.recipients());
    }

    private static ConsentNoticeTreeContract withRetention(ConsentNoticeTreeContract c, int count, String unit) {
        return new ConsentNoticeTreeContract(c.version(), c.subjectTypeUuid(), c.domain(), c.headingCode(), count, unit,
                c.retentionTrigger(), c.withdrawalChannels(), c.withdrawalEffect(), c.replyDays(), c.purposes(), c.recipients());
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
