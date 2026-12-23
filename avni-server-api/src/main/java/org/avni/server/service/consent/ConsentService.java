package org.avni.server.service.consent;

import org.avni.server.application.Subject;
import org.avni.server.dao.IndividualRepository;
import org.avni.server.dao.consent.ConsentRepository;
import org.avni.server.dao.consent.ConsentWithdrawalRepository;
import org.avni.server.dao.consent.PublishedConsentNoticeRepository;
import org.avni.server.domain.Individual;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.Consent;
import org.avni.server.domain.consent.ConsentRecord;
import org.avni.server.domain.consent.ConsentWithdrawal;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.CatchmentService;
import org.avni.server.service.ObservationService;
import org.avni.server.web.request.consent.ConsentRequest;
import org.avni.server.web.request.consent.ConsentWithdrawalRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Stores the consents and withdrawals phones send (avniproject/avni-server#1146). A record is kept once, as first
 * written: a repeat upload answers with the stored record and changes nothing. No privilege is checked, as for a
 * person's own upload, and no rule the Data Entry App enforces is applied: a record a phone was allowed to make must
 * never stop its sync. The only refusals are what a phone can't send: a record without its save time, one naming a
 * person, notice or consent the server doesn't have, a withdrawal naming another person's consent, and a record for a
 * subject that isn't a person.
 */
@Service
public class ConsentService {
    static final Set<String> SOURCES = Set.of("app", "web", "paper", "api", "upload");
    private static final Logger logger = LoggerFactory.getLogger(ConsentService.class);

    private final ConsentRepository consentRepository;
    private final ConsentWithdrawalRepository consentWithdrawalRepository;
    private final PublishedConsentNoticeRepository publishedConsentNoticeRepository;
    private final IndividualRepository individualRepository;
    private final ObservationService observationService;
    private final CatchmentService catchmentService;
    private final TransactionTemplate write;
    private final TransactionTemplate lookUpAfterClash;

    @Autowired
    public ConsentService(ConsentRepository consentRepository, ConsentWithdrawalRepository consentWithdrawalRepository,
                          PublishedConsentNoticeRepository publishedConsentNoticeRepository, IndividualRepository individualRepository,
                          ObservationService observationService, CatchmentService catchmentService,
                          PlatformTransactionManager transactionManager) {
        this.consentRepository = consentRepository;
        this.consentWithdrawalRepository = consentWithdrawalRepository;
        this.publishedConsentNoticeRepository = publishedConsentNoticeRepository;
        this.individualRepository = individualRepository;
        this.observationService = observationService;
        this.catchmentService = catchmentService;
        this.write = new TransactionTemplate(transactionManager);
        this.lookUpAfterClash = new TransactionTemplate(transactionManager);
        this.lookUpAfterClash.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.lookUpAfterClash.setReadOnly(true);
    }

    public Consent saveFromPhone(ConsentRequest request) {
        return onceOnly(() -> insert(request), () -> consentRepository.findByUuidAndOrganisationId(request.getUuid(), organisationId()));
    }

    public ConsentWithdrawal saveFromPhone(ConsentWithdrawalRequest request) {
        return onceOnly(() -> insert(request), () -> consentWithdrawalRepository.findByUuidAndOrganisationId(request.getUuid(), organisationId()));
    }

    // Two phones can send a record's first upload at the same moment, and the second insert then breaks the unique key.
    // That transaction can run no further query, so the stored row is read in a new one and answered, as for a repeat.
    private <T> T onceOnly(Supplier<T> insert, Supplier<T> stored) {
        try {
            return write.execute(status -> insert.get());
        } catch (DataIntegrityViolationException clash) {
            T row = lookUpAfterClash.execute(status -> stored.get());
            if (row == null) throw clash;
            return row;
        }
    }

    private Consent insert(ConsentRequest request) {
        Consent stored = consentRepository.findByUuidAndOrganisationId(request.getUuid(), organisationId());
        if (stored != null) return stored;
        if (request.getSavedDateTime() == null)
            throw new ConsentUploadRefused("A consent needs the time it was saved on the phone.");
        Individual individual = person(request.getIndividualUUID());
        if (request.getPublishedNoticeUuid() == null)
            throw new ConsentUploadRefused("A consent needs the notice it was given on.");
        PublishedConsentNotice notice = notice(request.getPublishedNoticeUuid());
        warnIfNoticeOfAnotherSubjectType(request.getUuid(), notice, individual);

        Consent consent = new Consent();
        consent.setUuid(request.getUuid());
        consent.setPublishedConsentNotice(notice);
        consent.setNoticeLanguage(request.getNoticeLanguage());
        consent.setConsentDate(request.getConsentDate());
        consent.setSigner(request.getSigner());
        consent.setGuardianName(request.getGuardianName());
        consent.setGuardianRelationship(request.getGuardianRelationship());
        consent.setGuardianPhone(request.getGuardianPhone());
        consent.setGuardianIdentifiedBy(request.getGuardianIdentifiedBy());
        consent.setGuardianIdentifiedByNote(request.getGuardianIdentifiedByNote());
        consent.setGuardianshipBasis(request.getGuardianshipBasis());
        consent.setReviewFlagged(request.getReviewFlagged());
        consent.setFieldWorkerConfirmed(request.getFieldWorkerConfirmed());
        consent.setVoided(request.isVoided());
        fill(consent, individual, request.getSavedDateTime(), request.getSource());
        consent.setObservations(observationService.createObservations(request.getObservations()));
        return consentRepository.saveAndFlush(consent);
    }

    private ConsentWithdrawal insert(ConsentWithdrawalRequest request) {
        ConsentWithdrawal stored = consentWithdrawalRepository.findByUuidAndOrganisationId(request.getUuid(), organisationId());
        if (stored != null) return stored;
        if (request.getSavedDateTime() == null)
            throw new ConsentUploadRefused("A withdrawal needs the time it was saved on the phone.");
        Individual individual = person(request.getIndividualUUID());
        PublishedConsentNotice notice = request.getPublishedNoticeUuid() == null ? null : notice(request.getPublishedNoticeUuid());
        if (notice != null) warnIfNoticeOfAnotherSubjectType(request.getUuid(), notice, individual);
        Consent consent = null;
        if (request.getConsentUuid() != null) {
            consent = consentRepository.findByUuidAndOrganisationId(request.getConsentUuid(), organisationId());
            if (consent == null)
                throw new ConsentUploadRefused(String.format("Consent %s is not on the server.", request.getConsentUuid()));
            if (!Objects.equals(consent.getIndividual().getId(), individual.getId()))
                throw new ConsentUploadRefused(String.format("Consent %s belongs to another person.", request.getConsentUuid()));
        }

        ConsentWithdrawal withdrawal = new ConsentWithdrawal();
        withdrawal.setUuid(request.getUuid());
        withdrawal.setConsent(consent);
        withdrawal.setPublishedConsentNotice(notice);
        withdrawal.setNoticeLanguage(request.getNoticeLanguage());
        withdrawal.setWithdrawalDate(request.getWithdrawalDate());
        withdrawal.setRequestedBy(request.getRequestedBy());
        withdrawal.setMethod(request.getMethod());
        withdrawal.setReason(request.getReason());
        withdrawal.setVoided(request.isVoided());
        fill(withdrawal, individual, request.getSavedDateTime(), request.getSource());
        withdrawal.setObservations(observationService.createObservations(request.getObservations()));
        return consentWithdrawalRepository.saveAndFlush(withdrawal);
    }

    private void fill(ConsentRecord record, Individual individual, org.joda.time.DateTime savedDateTime, String source) {
        warnIfOutsideCatchment(record.getUuid(), individual);
        record.setIndividual(individual);
        record.setSavedDateTime(savedDateTime);
        record.setSource(source(record.getUuid(), source));
        copySyncAttributes(record, individual);
    }

    // The columns that follow the person, as an enrolment copies them (ProgramEnrolmentService.addSyncAttributes).
    private static void copySyncAttributes(ConsentRecord record, Individual individual) {
        record.addConceptSyncAttributeValues(individual.getSubjectType(), individual.getObservations());
        if (individual.getAddressLevel() != null) record.setAddressId(individual.getAddressLevel().getId());
        record.setSyncDisabled(individual.isSyncDisabled());
    }

    // The database accepts five sources; anything else from a phone is stored as app rather than refused.
    private static String source(String recordUuid, String source) {
        if (source == null) return "app";
        if (SOURCES.contains(source)) return source;
        logger.warn("Consent record {} came with an unknown source; stored as app", recordUuid);
        return "app";
    }

    private Individual person(String uuid) {
        Individual individual = uuid == null ? null : individualRepository.findByUuid(uuid);
        // Row-level security also shows an organisation group's people; a phone only holds its own organisation's.
        if (individual != null && !Objects.equals(individual.getOrganisationId(), organisationId())) individual = null;
        if (individual == null) throw new ConsentUploadRefused(String.format("Person %s is not on the server.", uuid));
        Subject kind = individual.getSubjectType().getType();
        if (kind != Subject.Person && kind != Subject.Individual)
            throw new ConsentUploadRefused(String.format("%s is not a person, so consent can't be recorded for it.", uuid));
        return individual;
    }

    private PublishedConsentNotice notice(String uuid) {
        PublishedConsentNotice notice = publishedConsentNoticeRepository.findByUuidAndOrganisationId(uuid, organisationId());
        if (notice == null) throw new ConsentUploadRefused(String.format("Notice %s is not on the server.", uuid));
        return notice;
    }

    // A phone can hold someone who has since moved out of its catchment; the record is kept.
    private void warnIfOutsideCatchment(String recordUuid, Individual individual) {
        if (!individual.getSubjectType().isShouldSyncByLocation()) return;
        User user = UserContextHolder.getUser();
        if (user == null) return;
        boolean inside = user.getCatchment() != null && individual.getAddressLevel() != null
                && catchmentService.hasLocation(individual.getAddressLevel(), user.getCatchment());
        if (!inside)
            logger.warn("Consent record {} of person {} is from user {}, whose catchment the person is outside; stored as sent",
                    recordUuid, individual.getUuid(), user.getUuid());
    }

    private static void warnIfNoticeOfAnotherSubjectType(String recordUuid, PublishedConsentNotice notice, Individual individual) {
        if (!Objects.equals(notice.getSubjectType().getId(), individual.getSubjectType().getId()))
            logger.warn("Consent record {} of person {} names notice {} of another subject type; stored as sent",
                    recordUuid, individual.getUuid(), notice.getUuid());
    }

    private static Long organisationId() {
        return UserContextHolder.getUserContext().getOrganisationId();
    }
}
