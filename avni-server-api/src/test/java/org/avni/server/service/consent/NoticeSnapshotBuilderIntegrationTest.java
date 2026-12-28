package org.avni.server.service.consent;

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
import org.avni.server.service.consent.NoticeSnapshot.PurposeSnapshot;
import org.avni.server.service.consent.NoticeSnapshot.RecipientSnapshot;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.assertEquals;

/**
 * A notice version read as one plain snapshot for the change check (avniproject/avni-server#1155), through the same
 * tree read the composer uses.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class NoticeSnapshotBuilderIntegrationTest extends AbstractControllerIntegrationTest {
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
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private NoticeSnapshotBuilder builder;

    private TestDataSetupService.TestOrganisationData organisationData;
    private SubjectType subjectType;
    private ConsentTemplateSet templateSet;
    private ConsentNoticeVersion version;
    private ConsentPersonalDataItem item;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        organisationData = testDataSetupService.setupOrganisation();
        setUser(organisationData.getUser());
        subjectType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        templateSet = testConsentNoticeService.releaseNoticeV1(organisationData.getUser());
        version = version();
        item = new ConsentPersonalDataItem();
        item.assignUUID();
        item.setName("Ration shop visits");
        item.setGroupCode("SOCIAL_AND_ECONOMIC");
        item = dataItemRepository.save(item);
    }

    @Test
    public void snapshotHoldsEveryPartOfTheVersion() {
        ConsentNoticePurpose screening = purpose("p1", "Screening", 0, List.of("FULL_NAME"), List.of(item.getUuid()), List.of("ORAL_CANCER"));
        screening.setDetail("Checks at the camp");
        screening.setTranslations(new JsonObject().with("hi_IN", Map.of("name", Map.of("text", "Jaanch", "source", "Screening"))));
        purposeRepository.save(screening);
        purposeRepository.save(purpose("p2", "Follow-up", 1, List.of("PHONE_NUMBER"), List.of(), List.of()));
        link(screening);
        ConsentNoticeRecipient recipient = recipient("r1", false);
        recipient.setTranslations(new JsonObject().with("hi_IN", Map.of("names", Map.of("text", "Zila aspatal", "source", "District hospital"))));
        recipientRepository.save(recipient);
        Map<String, Object> contact = Map.of("name", "A. Person");

        NoticeSnapshotBuilder.Read read = builder.fromVersion(version, contact);

        NoticeSnapshot snapshot = read.snapshot();
        assertEquals(templateSet.getUuid(), snapshot.templateSetUuid());
        assertEquals("HEALTH", snapshot.domain());
        assertEquals("BEFORE_WE_REGISTER_YOU", snapshot.headingCode());
        assertEquals(Integer.valueOf(5), snapshot.retentionCount());
        assertEquals("YEARS", snapshot.retentionUnit());
        assertEquals("LAST_VISIT", snapshot.retentionTrigger());
        assertEquals(Set.of("FIELD_WORKER", "PHONE"), snapshot.withdrawalChannels());
        assertEquals("STOP_NEW_AND_SERVICES", snapshot.withdrawalEffect());
        assertEquals(Integer.valueOf(30), snapshot.replyDays());
        assertEquals(contact, snapshot.contact());
        assertEquals(List.of("p1", "p2"), snapshot.purposes().stream().map(PurposeSnapshot::uuid).toList());
        PurposeSnapshot first = snapshot.purposes().get(0);
        assertEquals("Screening", first.name());
        assertEquals("SCREENING", first.categoryCode());
        assertEquals("its sentence names the conditions", Boolean.TRUE, first.printsConditions());
        assertEquals("Checks at the camp", first.detail());
        assertEquals(Set.of("FULL_NAME"), first.dataItemCodes());
        assertEquals(Set.of(item.getUuid()), first.orgDataItemUuids());
        assertEquals(Set.of("ORAL_CANCER"), first.conditionCodes());
        assertEquals(1, first.links().size());
        assertEquals(screening.getTranslations(), first.translations());
        assertEquals(Set.of(), snapshot.purposes().get(1).links());
        RecipientSnapshot onlyRecipient = snapshot.recipients().get(0);
        assertEquals("r1", onlyRecipient.uuid());
        assertEquals("HEALTH_PROVIDER", onlyRecipient.typeCode());
        assertEquals(List.of("District hospital"), onlyRecipient.names());
        assertEquals(Set.of("p1"), onlyRecipient.purposeUuids());
        assertEquals(recipient.getTranslations(), onlyRecipient.translations());

        assertEquals("Full name", read.labels().get("dataItems.FULL_NAME"));
        assertEquals("Phone number", read.labels().get("dataItems.PHONE_NUMBER"));
        assertEquals("Oral cancer", read.labels().get("conditions.ORAL_CANCER"));
        assertEquals("Ration shop visits", read.labels().get("orgDataItems." + item.getUuid()));
    }

    @Test
    public void voidedElementsAreLeftOut() {
        ConsentNoticePurpose kept = purposeRepository.save(purpose("p1", "Screening", 0, List.of("FULL_NAME"), List.of(), List.of()));
        ConsentNoticePurpose gone = purpose("gone", "Old purpose", 1, List.of(), List.of(), List.of());
        gone.setVoided(true);
        purposeRepository.save(gone);
        recipientRepository.save(recipient("r1", false));
        recipientRepository.save(recipient("gone-r", true));
        ConsentNoticePurposeLink goneLink = link(kept);
        goneLink.setVoided(true);
        linkRepository.save(goneLink);

        NoticeSnapshot snapshot = builder.fromVersion(version, null).snapshot();

        assertEquals(List.of("p1"), snapshot.purposes().stream().map(PurposeSnapshot::uuid).toList());
        assertEquals(List.of("r1"), snapshot.recipients().stream().map(RecipientSnapshot::uuid).toList());
        assertEquals(Set.of(), snapshot.purposes().get(0).links());
    }

    @Test
    public void anotherOrganisationsElementsAreNeverRead() {
        purposeRepository.save(purpose("p1", "Screening", 0, List.of("FULL_NAME"), List.of(), List.of()));
        TestDataSetupService.TestOrganisationData other = testDataSetupService.setupOrganisation("snapshotother");
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("insert into consent_notice_purpose (uuid, organisation_id, consent_notice_version_id, name, display_order, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time)" +
                " values ('forged', ?, ?, 'Forged', -1, ?, ?, now(), now())", other.getOrganisationId(), version.getId(), organisationData.getUser().getId(), organisationData.getUser().getId());
        setUser(organisationData.getUser());

        NoticeSnapshot snapshot = builder.fromVersion(versionRepository.findByUuidAndOrganisationId(version.getUuid(), organisationData.getOrganisationId()), null).snapshot();

        assertEquals(List.of("p1"), snapshot.purposes().stream().map(PurposeSnapshot::uuid).toList());
    }

    private ConsentNoticeVersion version() {
        ConsentNoticeVersion created = new ConsentNoticeVersion();
        created.assignUUID();
        created.setSubjectType(subjectType);
        created.setVersionOrder(1);
        created.setTemplateSet(templateSet);
        created.setDomain("HEALTH");
        created.setHeadingCode("BEFORE_WE_REGISTER_YOU");
        created.setRetentionCount(5);
        created.setRetentionUnit("YEARS");
        created.setRetentionTrigger("LAST_VISIT");
        created.setWithdrawalChannels(List.of("FIELD_WORKER", "PHONE"));
        created.setWithdrawalEffect("STOP_NEW_AND_SERVICES");
        created.setReplyDays(30);
        return versionRepository.save(created);
    }

    private ConsentNoticePurpose purpose(String uuid, String name, int order, List<String> codes, List<String> orgItems, List<String> conditions) {
        ConsentNoticePurpose purpose = new ConsentNoticePurpose();
        purpose.setUuid(uuid);
        purpose.setConsentNoticeVersion(version);
        purpose.setName(name);
        purpose.setCategoryCode("SCREENING");
        purpose.setDisplayOrder(order);
        purpose.setDataItemCodes(codes);
        purpose.setOrgDataItemUuids(orgItems);
        purpose.setConditionCodes(conditions);
        return purpose;
    }

    private ConsentNoticeRecipient recipient(String uuid, boolean voided) {
        ConsentNoticeRecipient recipient = new ConsentNoticeRecipient();
        recipient.setUuid(uuid);
        recipient.setConsentNoticeVersion(version);
        recipient.setTypeCode("HEALTH_PROVIDER");
        recipient.setNames("District hospital");
        recipient.setPurposeUuids(List.of("p1"));
        recipient.setVoided(voided);
        return recipient;
    }

    private ConsentNoticePurposeLink link(ConsentNoticePurpose purpose) {
        ConsentNoticePurposeLink link = new ConsentNoticePurposeLink();
        link.assignUUID();
        link.setConsentNoticeVersion(version);
        link.setPurpose(purposeRepository.findByUuid(purpose.getUuid()));
        link.setSubjectType(subjectType);
        return linkRepository.save(link);
    }
}
