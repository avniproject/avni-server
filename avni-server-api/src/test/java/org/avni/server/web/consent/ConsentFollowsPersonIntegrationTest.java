package org.avni.server.web.consent;

import org.avni.server.application.Subject;
import org.avni.server.dao.*;
import org.avni.server.dao.consent.ConsentRepository;
import org.avni.server.dao.consent.ConsentWithdrawalRepository;
import org.avni.server.domain.*;
import org.avni.server.domain.factory.TestUserSyncSettingsBuilder;
import org.avni.server.domain.factory.UserBuilder;
import org.avni.server.domain.factory.txData.ObservationCollectionBuilder;
import org.avni.server.domain.factory.txn.SubjectBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.importer.batch.sync.attributes.UpdateSyncAttributesTasklet;
import org.avni.server.service.IndividualService;
import org.avni.server.service.StorageManagementService;
import org.avni.server.service.SubjectMigrationService;
import org.avni.server.service.builder.TestCatchmentService;
import org.avni.server.service.builder.TestConceptService;
import org.avni.server.domain.factory.TestCatchmentBuilder;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * Consents and withdrawals carry the person's address and sync concept values, and follow the person when they move,
 * so the new place's phones receive them (avniproject/avni-server#1146).
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentFollowsPersonIntegrationTest extends ConsentIntegrationTestBase {
    @Autowired
    private SubjectMigrationService subjectMigrationService;
    @Autowired
    private TestCatchmentService testCatchmentService;
    @Autowired
    private TestConceptService testConceptService;
    @Autowired
    private StorageManagementService storageManagementService;
    @Autowired
    private IndividualService individualService;
    @Autowired
    private TransactionTemplate transactionTemplate;
    @Autowired
    private EntityApprovalStatusRepository entityApprovalStatusRepository;
    @Autowired
    private SubjectTypeRepository subjectTypeRepository;
    @Autowired
    private IndividualRepository individualRepository;
    @Autowired
    private EncounterRepository encounterRepository;
    @Autowired
    private ProgramEnrolmentRepository programEnrolmentRepository;
    @Autowired
    private ProgramEncounterRepository programEncounterRepository;
    @Autowired
    private GroupSubjectRepository groupSubjectRepository;
    @Autowired
    private ConsentRepository consentRepository;
    @Autowired
    private ConsentWithdrawalRepository consentWithdrawalRepository;

    @Test
    public void consentFollowsPersonMovedToAnotherAddress() throws Exception {
        User newPlace = workerOf(catchment.getAddressLevel2());
        uploadConsentAndWithdrawal(person, noticeUuid);
        String lastSync = afterAMoment();

        asAdmin();
        subjectMigrationService.markSubjectMigrationIfRequired(person.getUuid(), null, catchment.getAddressLevel2(), null, person.getObservations(), false);

        assertEquals(catchment.getAddressLevel2().getId().longValue(), ((Number) row("consent", "c-1").get("address_id")).longValue());
        assertEquals(catchment.getAddressLevel2().getId().longValue(), ((Number) row("consent_withdrawal", "w-1").get("address_id")).longValue());
        assertEquals(List.of("c-1"), uuids(embedded(pull(newPlace, "/consent/v2", subjectType.getUuid(), lastSync), "consent")));
        assertEquals(List.of("w-1"), uuids(embedded(pull(newPlace, "/consentWithdrawal/v2", subjectType.getUuid(), lastSync), "consentWithdrawal")));
        assertEquals(List.of(), uuids(embedded(pull(own.getUser2(), "/consent/v2", subjectType.getUuid(), lastSync), "consent")));
        assertEquals(List.of(), uuids(embedded(pull(own.getUser2(), "/consent/v2", subjectType.getUuid(), BEGINNING), "consent")));
    }

    @Test
    public void consentFollowsSyncConceptChange() throws Exception {
        Concept village = testConceptService.createCodedConcept("Hamlet", "North", "South");
        String north = village.getAnswerConcept("North").getUuid();
        String south = village.getAnswerConcept("South").getUuid();
        SubjectType bySyncConcept = subjectTypeWithNotice(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setType(Subject.Person)
                .setSyncRegistrationConcept1Usable(true).setSyncRegistrationConcept1(village.getUuid()));
        String notice = publishedNoticeOf(bySyncConcept);
        asAdmin();
        Individual inNorth = testSubjectService.save(new SubjectBuilder().withMandatoryFieldsForNewEntity().withSubjectType(bySyncConcept)
                .withLocation(catchment.getAddressLevel1()).withObservations(ObservationCollectionBuilder.withOneObservation(village, north)).build());
        User southWorker = userRepository.findByUsername(own.getUser2().getUsername());
        userRepository.save(new UserBuilder(southWorker).withSubjectTypeSyncSettings(new TestUserSyncSettingsBuilder().setSubjectTypeUUID(bySyncConcept.getUuid())
                .setSyncConcept1(village.getUuid()).setSyncConcept1Values(List.of(south)).build()).build());
        uploadConsentAndWithdrawal(inNorth, notice);
        assertEquals(north, row("consent", "c-1").get("sync_concept_1_value"));
        assertEquals(List.of(), uuids(embedded(pull(southWorker, "/consent/v2", bySyncConcept.getUuid(), BEGINNING), "consent")));
        String lastSync = afterAMoment();

        asAdmin();
        subjectMigrationService.markSubjectMigrationIfRequired(inNorth.getUuid(), null, catchment.getAddressLevel1(), null, ObservationCollectionBuilder.withOneObservation(village, south), false);

        assertEquals(south, row("consent", "c-1").get("sync_concept_1_value"));
        assertEquals(List.of("c-1"), uuids(embedded(pull(southWorker, "/consent/v2", bySyncConcept.getUuid(), lastSync), "consent")));
        assertEquals(List.of("w-1"), uuids(embedded(pull(southWorker, "/consentWithdrawal/v2", bySyncConcept.getUuid(), lastSync), "consentWithdrawal")));
    }

    @Test
    public void syncConceptTaskletUpdatesConsents() {
        Concept village = testConceptService.createCodedConcept("Hamlet", "North", "South");
        String north = village.getAnswerConcept("North").getUuid();
        String south = village.getAnswerConcept("South").getUuid();
        SubjectType bySyncConcept = subjectTypeWithNotice(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setType(Subject.Person)
                .setSyncRegistrationConcept1Usable(true).setSyncRegistrationConcept1(village.getUuid()));
        String notice = publishedNoticeOf(bySyncConcept);
        asAdmin();
        Individual inNorth = testSubjectService.save(new SubjectBuilder().withMandatoryFieldsForNewEntity().withSubjectType(bySyncConcept)
                .withLocation(catchment.getAddressLevel1()).withObservations(ObservationCollectionBuilder.withOneObservation(village, north)).build());
        uploadConsentAndWithdrawal(inNorth, notice);
        jdbcTemplate.update("update individual set observations = jsonb_build_object(?, ?) where id = ?", village.getUuid(), south, inNorth.getId());

        asAdmin();
        UpdateSyncAttributesTasklet tasklet = new UpdateSyncAttributesTasklet(entityApprovalStatusRepository, subjectTypeRepository, individualRepository, encounterRepository,
                programEnrolmentRepository, programEncounterRepository, groupSubjectRepository, consentRepository, consentWithdrawalRepository);
        ReflectionTestUtils.setField(tasklet, "subjectTypeId", bySyncConcept.getId());
        transactionTemplate.executeWithoutResult(status -> tasklet.execute(null, null));

        assertEquals(south, row("consent", "c-1").get("sync_concept_1_value"));
        assertEquals(south, row("consent_withdrawal", "w-1").get("sync_concept_1_value"));
    }

    @Test
    public void markSyncDisabledCoversConsents() throws Exception {
        uploadConsentAndWithdrawal(person, noticeUuid);

        asAdmin();
        Organisation organisation = organisationRepository.findOne(own.getOrganisationId());
        transactionTemplate.executeWithoutResult(status -> storageManagementService.markSyncDisabled(List.of(person.getId()), organisation));

        assertEquals(true, row("consent", "c-1").get("sync_disabled"));
        assertEquals(true, row("consent_withdrawal", "w-1").get("sync_disabled"));
        assertEquals(List.of(), uuids(embedded(pull(own.getUser2(), "/consent/v2", subjectType.getUuid(), BEGINNING), "consent")));
        assertEquals(List.of(), uuids(embedded(pull(own.getUser2(), "/consentWithdrawal/v2", subjectType.getUuid(), BEGINNING), "consentWithdrawal")));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void addressVoidingVoidsConsents() throws Exception {
        uploadConsentAndWithdrawal(person, noticeUuid);
        String lastSync = afterAMoment();

        asAdmin();
        individualService.voidSubjectsTree(catchment.getAddressLevel1());

        assertEquals(true, row("consent", "c-1").get("is_voided"));
        assertEquals(true, row("consent_withdrawal", "w-1").get("is_voided"));
        List<Map<String, Object>> consents = embedded(pull(own.getUser2(), "/consent/v2", subjectType.getUuid(), lastSync), "consent");
        assertEquals(List.of("c-1"), uuids(consents));
        assertEquals(true, consents.get(0).get("voided"));
        assertEquals(List.of("w-1"), uuids(embedded(pull(own.getUser2(), "/consentWithdrawal/v2", subjectType.getUuid(), lastSync), "consentWithdrawal")));
    }

    private void uploadConsentAndWithdrawal(Individual individual, String notice) {
        ResponseEntity<String> consent = postAs(own.getUser2(), "/consents", consentBody("c-1", individual, notice));
        assertEquals(consent.getBody(), 200, consent.getStatusCode().value());
        ResponseEntity<String> withdrawal = postAs(own.getUser2(), "/consentWithdrawals", withdrawalBody("w-1", individual, "c-1", notice));
        assertEquals(withdrawal.getBody(), 200, withdrawal.getStatusCode().value());
    }

    // The organisation admin becomes the field worker of a catchment holding only the given address.
    private User workerOf(AddressLevel address) {
        asAdmin();
        Catchment other = new TestCatchmentBuilder().withDefaultValuesForNewEntity().build();
        testCatchmentService.createCatchment(other, address);
        return userRepository.save(new UserBuilder(userRepository.findByUsername(own.getUser().getUsername())).withCatchment(other).build());
    }

    private static String afterAMoment() throws InterruptedException {
        Thread.sleep(20);
        String now = new DateTime(DateTimeZone.UTC).toString();
        Thread.sleep(20);
        return now;
    }
}
