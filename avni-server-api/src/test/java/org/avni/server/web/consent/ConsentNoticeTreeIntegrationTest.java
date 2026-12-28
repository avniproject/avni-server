package org.avni.server.web.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.consent.ConsentNoticePurposeLinkRepository;
import org.avni.server.dao.consent.ConsentNoticePurposeRepository;
import org.avni.server.dao.consent.ConsentNoticeRecipientRepository;
import org.avni.server.dao.consent.ConsentNoticeVersionRepository;
import org.avni.server.dao.consent.ConsentPersonalDataItemRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.consent.*;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.avni.server.service.consent.ConsentNoticeTree;
import org.avni.server.service.consent.ConsentNoticeTreeService;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.util.Set;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.*;
import static org.junit.Assert.assertEquals;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A notice draft read and saved whole, through /web/consentNoticeVersion, and the element tables underneath it.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentNoticeTreeIntegrationTest extends AbstractControllerIntegrationTest {
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private ConsentNoticeVersionRepository versionRepository;
    @Autowired
    private ConsentNoticePurposeRepository purposeRepository;
    @Autowired
    private ConsentNoticePurposeLinkRepository linkRepository;
    @Autowired
    private ConsentNoticeRecipientRepository recipientRepository;
    @Autowired
    private ConsentPersonalDataItemRepository dataItemRepository;
    @Autowired
    private ConsentNoticeTreeService treeService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final String ROUTE = "/web/consentNoticeVersion";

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
    public void elementRepositoriesAreNotExported() throws Exception {
        Saved saved = saveOneOfEach();

        mockMvc.perform(get("/consentNoticePurpose/" + saved.purpose.getId())).andExpect(status().isNotFound());
        mockMvc.perform(get("/consentNoticePurposeLink/" + saved.link.getId())).andExpect(status().isNotFound());
        mockMvc.perform(get("/consentNoticeRecipient/" + saved.recipient.getId())).andExpect(status().isNotFound());
        mockMvc.perform(get("/consentPersonalDataItem/" + saved.item.getId())).andExpect(status().isNotFound());
        mockMvc.perform(get("/consentNoticePurpose")).andExpect(status().isNotFound());
        mockMvc.perform(get("/consentPersonalDataItem")).andExpect(status().isNotFound());
    }

    @Test
    public void elementsRoundTrip() {
        Saved saved = saveOneOfEach();
        Long organisationId = organisationData.getOrganisationId();

        ConsentNoticeVersion version = versionRepository.findByUuidAndOrganisationId(saved.version.getUuid(), organisationId);
        assertEquals("HEALTH", version.getDomain());
        assertEquals("BEFORE_WE_REGISTER_YOU", version.getHeadingCode());
        assertEquals(Integer.valueOf(5), version.getRetentionCount());
        assertEquals("YEARS", version.getRetentionUnit());
        assertEquals("LAST_VISIT", version.getRetentionTrigger());
        assertEquals(List.of("FIELD_WORKER", "PHONE"), version.getWithdrawalChannels());
        assertEquals("STOP_NEW_AND_SERVICES", version.getWithdrawalEffect());
        assertEquals(Integer.valueOf(30), version.getReplyDays());

        List<ConsentNoticePurpose> purposes = purposeRepository.findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(version, organisationId);
        assertEquals(1, purposes.size());
        ConsentNoticePurpose purpose = purposes.get(0);
        assertEquals("Screening and early detection", purpose.getName());
        assertEquals("SCREENING", purpose.getCategoryCode());
        assertEquals(List.of("FULL_NAME"), purpose.getDataItemCodes());
        assertEquals(List.of(saved.item.getUuid()), purpose.getOrgDataItemUuids());
        assertEquals(List.of("ORAL_CANCER"), purpose.getConditionCodes());
        assertEquals("Jaanch", ((Map<?, ?>) ((Map<?, ?>) purpose.getTranslations().get("hi_IN")).get("name")).get("text"));

        List<ConsentNoticePurposeLink> links = linkRepository.findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(version, organisationId);
        assertEquals(1, links.size());
        assertEquals(subjectType.getUuid(), links.get(0).getSubjectType().getUuid());
        assertEquals(purpose.getUuid(), links.get(0).getPurpose().getUuid());

        List<ConsentNoticeRecipient> recipients = recipientRepository.findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(version, organisationId);
        assertEquals("HEALTH_PROVIDER", recipients.get(0).getTypeCode());
        assertEquals("District hospital", recipients.get(0).getNames());
        assertEquals(List.of(purpose.getUuid()), recipients.get(0).getPurposeUuids());

        ConsentPersonalDataItem item = dataItemRepository.findByUuidAndOrganisationId(saved.item.getUuid(), organisationId);
        assertEquals("Ration shop visits", item.getName());
        assertEquals("SOCIAL_AND_ECONOMIC", item.getGroupCode());
        assertEquals(true, item.isSensitive());
    }

    @Test
    public void readLeavesOutVoidedElements() {
        Saved saved = saveOneOfEach();
        ConsentNoticePurpose gone = purpose(saved.version, "gone", "Old purpose");
        gone.setVoided(true);
        purposeRepository.save(gone);
        ConsentNoticeRecipient goneRecipient = recipient(saved.version, "gone-r");
        goneRecipient.setVoided(true);
        recipientRepository.save(goneRecipient);
        ConsentNoticePurposeLink goneLink = link(saved.version, saved.purpose);
        goneLink.setVoided(true);
        linkRepository.save(goneLink);

        ConsentNoticeTree tree = treeService.read(saved.version);

        assertEquals(List.of(saved.purpose.getUuid()), tree.purposes().stream().map(ConsentNoticePurpose::getUuid).toList());
        assertEquals(List.of(saved.recipient.getUuid()), tree.recipients().stream().map(ConsentNoticeRecipient::getUuid).toList());
        assertEquals(1, tree.linksOf(saved.purpose).size());
        assertEquals(Set.of(saved.item.getUuid()), tree.orgDataItemsByUuid().keySet());
    }

    @Test
    public void readNeverReturnsAnotherOrganisationsElements() {
        Saved saved = saveOneOfEach();
        TestDataSetupService.TestOrganisationData other = testDataSetupService.setupOrganisation("treeother");
        setUser(userRepository.getDefaultSuperAdmin());
        // A group member's row forged under this organisation's version id: the read's own organisation filter drops it
        jdbcTemplate.update("insert into consent_notice_purpose (uuid, organisation_id, consent_notice_version_id, name, display_order, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time)" +
                " values ('forged', ?, ?, 'Forged', -1, ?, ?, now(), now())", other.getOrganisationId(), saved.version.getId(), organisationData.getUser().getId(), organisationData.getUser().getId());
        setUser(organisationData.getUser());

        ConsentNoticeTree tree = treeService.read(versionRepository.findByUuidAndOrganisationId(saved.version.getUuid(), organisationData.getOrganisationId()));

        assertEquals(List.of(saved.purpose.getUuid()), tree.purposes().stream().map(ConsentNoticePurpose::getUuid).toList());
    }

    @Test
    public void getAnswersTheWholeTreeShape() throws Exception {
        Saved saved = saveOneOfEach();

        MvcResult result = mockMvc.perform(get(ROUTE + "/" + saved.version.getUuid())).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("draft"))
                .andExpect(jsonPath("$.domain").value("HEALTH"))
                .andExpect(jsonPath("$.headingCode").value("BEFORE_WE_REGISTER_YOU"))
                .andExpect(jsonPath("$.retentionCount").value(5))
                .andExpect(jsonPath("$.retentionUnit").value("YEARS"))
                .andExpect(jsonPath("$.retentionTrigger").value("LAST_VISIT"))
                .andExpect(jsonPath("$.withdrawalChannels", contains("FIELD_WORKER", "PHONE")))
                .andExpect(jsonPath("$.withdrawalEffect").value("STOP_NEW_AND_SERVICES"))
                .andExpect(jsonPath("$.replyDays").value(30))
                .andExpect(jsonPath("$.purposes[0].uuid").value(saved.purpose.getUuid()))
                .andExpect(jsonPath("$.purposes[0].name").value("Screening and early detection"))
                .andExpect(jsonPath("$.purposes[0].categoryCode").value("SCREENING"))
                .andExpect(jsonPath("$.purposes[0].detail").value(nullValue()))
                .andExpect(jsonPath("$.purposes[0].displayOrder").value(0))
                .andExpect(jsonPath("$.purposes[0].dataItemCodes", contains("FULL_NAME")))
                .andExpect(jsonPath("$.purposes[0].orgDataItemUuids", contains(saved.item.getUuid())))
                .andExpect(jsonPath("$.purposes[0].conditionCodes", contains("ORAL_CANCER")))
                .andExpect(jsonPath("$.purposes[0].links[0].subjectTypeUuid").value(subjectType.getUuid()))
                .andExpect(jsonPath("$.purposes[0].links[0].programUuid").value(nullValue()))
                .andExpect(jsonPath("$.purposes[0].links[0].encounterTypeUuid").value(nullValue()))
                .andExpect(jsonPath("$.purposes[0].translations.hi_IN.name.text").value("Jaanch"))
                .andExpect(jsonPath("$.recipients[0].uuid").value(saved.recipient.getUuid()))
                .andExpect(jsonPath("$.recipients[0].typeCode").value("HEALTH_PROVIDER"))
                .andExpect(jsonPath("$.recipients[0].names").value("District hospital"))
                .andExpect(jsonPath("$.recipients[0].purposeUuids", contains(saved.purpose.getUuid())))
                .andExpect(jsonPath("$.recipients[0].displayOrder").value(0))
                .andExpect(jsonPath("$.recipients[0].translations").isMap())
                .andExpect(jsonPath("$.warnings", hasSize(0)))
                .andReturn();
        Map<?, ?> answer = mapper.readValue(result.getResponse().getContentAsString(StandardCharsets.UTF_8), Map.class);
        assertEquals(List.of("uuid", "subjectTypeUuid", "status", "versionLabel", "versionOrder", "clonedFromUuid", "templateSetUuid", "publishedDateTime",
                "publishedNoticeUuid", "reconsentRequired", "completeLanguages", "version", "domain", "headingCode", "retentionCount", "retentionUnit",
                "retentionTrigger", "withdrawalChannels", "withdrawalEffect", "replyDays", "purposes", "recipients", "warnings"), List.copyOf(answer.keySet()));
        assertEquals(List.of("uuid", "name", "categoryCode", "detail", "displayOrder", "dataItemCodes", "orgDataItemUuids", "conditionCodes",
                        "collectionMethodCodes", "internalTagCodes", "links", "translations"),
                List.copyOf(((Map<?, ?>) ((List<?>) answer.get("purposes")).get(0)).keySet()));
        assertEquals(List.of("uuid", "typeCode", "names", "purposeUuids", "displayOrder", "translations"),
                List.copyOf(((Map<?, ?>) ((List<?>) answer.get("recipients")).get(0)).keySet()));
    }

    @Test
    public void aDraftUsingARetiredOrPlaceholderCodeIsAnsweredWithWarnings() throws Exception {
        Saved saved = saveOneOfEach();
        saved.purpose.setConditionCodes(List.of());
        purposeRepository.save(saved.purpose);

        mockMvc.perform(get(ROUTE + "/" + saved.version.getUuid())).andExpect(status().isOk())
                .andExpect(jsonPath("$.warnings", hasSize(1)))
                .andExpect(jsonPath("$.warnings[0].elementType").value("purpose"))
                .andExpect(jsonPath("$.warnings[0].elementUuid").value(saved.purpose.getUuid()))
                .andExpect(jsonPath("$.warnings[0].field").value("conditionCodes"))
                .andExpect(jsonPath("$.warnings[0].code").value("SCREENING"))
                .andExpect(jsonPath("$.warnings[0].message").value("Purpose \"Screening and early detection\": choose at least one condition or topic, or the notice will say \"health problems\""));
    }

    private record Saved(ConsentNoticeVersion version, ConsentNoticePurpose purpose, ConsentNoticePurposeLink link,
                         ConsentNoticeRecipient recipient, ConsentPersonalDataItem item) {
    }

    private ConsentNoticePurpose purpose(ConsentNoticeVersion version, String uuid, String name) {
        ConsentNoticePurpose purpose = new ConsentNoticePurpose();
        purpose.setUuid(uuid);
        purpose.setConsentNoticeVersion(version);
        purpose.setName(name);
        return purpose;
    }

    private ConsentNoticeRecipient recipient(ConsentNoticeVersion version, String uuid) {
        ConsentNoticeRecipient recipient = new ConsentNoticeRecipient();
        recipient.setUuid(uuid);
        recipient.setConsentNoticeVersion(version);
        recipient.setTypeCode("GOVERNMENT");
        return recipient;
    }

    private ConsentNoticePurposeLink link(ConsentNoticeVersion version, ConsentNoticePurpose purpose) {
        ConsentNoticePurposeLink link = new ConsentNoticePurposeLink();
        link.assignUUID();
        link.setConsentNoticeVersion(version);
        link.setPurpose(purpose);
        link.setSubjectType(subjectType);
        return link;
    }

    private Saved saveOneOfEach() {
        ConsentNoticeVersion version = new ConsentNoticeVersion();
        version.assignUUID();
        version.setSubjectType(subjectType);
        version.setVersionOrder(1);
        version.setTemplateSet(templateSet);
        version.setDomain("HEALTH");
        version.setHeadingCode("BEFORE_WE_REGISTER_YOU");
        version.setRetentionCount(5);
        version.setRetentionUnit("YEARS");
        version.setRetentionTrigger("LAST_VISIT");
        version.setWithdrawalChannels(List.of("FIELD_WORKER", "PHONE"));
        version.setWithdrawalEffect("STOP_NEW_AND_SERVICES");
        version.setReplyDays(30);
        version = versionRepository.save(version);

        ConsentPersonalDataItem item = new ConsentPersonalDataItem();
        item.assignUUID();
        item.setName("Ration shop visits");
        item.setGroupCode("SOCIAL_AND_ECONOMIC");
        item.setSensitive(true);
        item = dataItemRepository.save(item);

        ConsentNoticePurpose purpose = new ConsentNoticePurpose();
        purpose.assignUUID();
        purpose.setConsentNoticeVersion(version);
        purpose.setName("Screening and early detection");
        purpose.setCategoryCode("SCREENING");
        purpose.setDataItemCodes(List.of("FULL_NAME"));
        purpose.setOrgDataItemUuids(List.of(item.getUuid()));
        purpose.setConditionCodes(List.of("ORAL_CANCER"));
        purpose.setTranslations(new JsonObject().with("hi_IN", Map.of("name", Map.of("text", "Jaanch", "source", "Screening and early detection"))));
        purpose = purposeRepository.save(purpose);

        ConsentNoticePurposeLink link = new ConsentNoticePurposeLink();
        link.assignUUID();
        link.setConsentNoticeVersion(version);
        link.setPurpose(purpose);
        link.setSubjectType(subjectType);
        link = linkRepository.save(link);

        ConsentNoticeRecipient recipient = new ConsentNoticeRecipient();
        recipient.assignUUID();
        recipient.setConsentNoticeVersion(version);
        recipient.setTypeCode("HEALTH_PROVIDER");
        recipient.setNames("District hospital");
        recipient.setPurposeUuids(List.of(purpose.getUuid()));
        recipient = recipientRepository.save(recipient);
        return new Saved(version, purpose, link, recipient, item);
    }
}
