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
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.jdbc.Sql;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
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

    private TestDataSetupService.TestOrganisationData organisationData;
    private SubjectType subjectType;
    private ConsentTemplateSet templateSet;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        organisationData = testDataSetupService.setupOrganisation();
        setUser(organisationData.getUser());
        subjectType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        templateSet = testConsentNoticeService.releaseWordingSet("notice.v1", organisationData.getUser());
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
        assertEquals(List.of("ORAL_CANCER"), purpose.getTagCodes());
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

    private record Saved(ConsentNoticeVersion version, ConsentNoticePurpose purpose, ConsentNoticePurposeLink link,
                         ConsentNoticeRecipient recipient, ConsentPersonalDataItem item) {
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
        purpose.setTagCodes(List.of("ORAL_CANCER"));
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
