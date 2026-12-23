package org.avni.server.service.consent;

import org.avni.server.application.FormType;
import org.avni.server.application.Subject;
import org.avni.server.application.SubjectTypeSettingKey;
import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.consent.PublishedConsentNoticeRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.FormMappingService;
import org.avni.server.web.request.consent.SubjectTypeConsentRequest;
import org.avni.server.web.response.consent.SubjectTypeConsentResponse;
import org.joda.time.DateTime;
import org.joda.time.DateTimeZone;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;
import java.util.Set;

/**
 * The consent switch's own save, the only place the four consent keys of a subject type's settings change. Consent is
 * switched on only for a Person or Individual subject type that has a live notice of the user's own organisation and
 * a Consent form. The date it was first switched on is set once and never cleared.
 */
@Service
public class SubjectTypeConsentService {
    public static final Set<Subject> CONSENT_SUBJECT_TYPES = Set.of(Subject.Person, Subject.Individual);
    static final String NOT_FOUND = "Subject type not found.";
    static final String WRONG_TYPE = "Consent can only be set up for Person and Individual subject types.";

    private final SubjectTypeRepository subjectTypeRepository;
    private final PublishedConsentNoticeRepository publishedConsentNoticeRepository;
    private final FormMappingService formMappingService;

    @Autowired
    public SubjectTypeConsentService(SubjectTypeRepository subjectTypeRepository, PublishedConsentNoticeRepository publishedConsentNoticeRepository,
                                     FormMappingService formMappingService) {
        this.subjectTypeRepository = subjectTypeRepository;
        this.publishedConsentNoticeRepository = publishedConsentNoticeRepository;
        this.formMappingService = formMappingService;
    }

    /**
     * Consent applies only to Person and Individual subject types, so a subject type with consent on cannot be changed to
     * any other type while consent is on.
     */
    public static boolean typeChangeLeavesConsentOnWrongType(SubjectType stored, String requestedType) {
        return stored != null && SubjectTypeConsentSettings.isConsentRequired(stored.getSettings())
                && !CONSENT_SUBJECT_TYPES.contains(Subject.valueOf(requestedType));
    }

    public static String typeChangeRefusal(SubjectType stored, String requestedType) {
        return String.format("Switch consent off before changing %s to %s.", stored.getName(), requestedType);
    }

    @Transactional
    public SubjectTypeConsentResponse save(String subjectTypeUuid, SubjectTypeConsentRequest request) {
        SubjectType subjectType = subjectTypeRepository.findByUuid(subjectTypeUuid);
        // A parent organisation's subject type is visible to its children but is not theirs to change.
        if (subjectType == null || !Objects.equals(subjectType.getOrganisationId(), UserContextHolder.getUserContext().getOrganisationId()))
            throw new ConsentSwitchRefused(HttpStatus.NOT_FOUND, NOT_FOUND);
        // Switching off is always allowed, so a subject type left with consent on is never stuck with it.
        if (request.isConsentRequired()) {
            if (subjectType.isVoided()) throw new ConsentSwitchRefused(HttpStatus.NOT_FOUND, NOT_FOUND);
            if (!CONSENT_SUBJECT_TYPES.contains(subjectType.getType())) throw new ConsentSwitchRefused(HttpStatus.BAD_REQUEST, WRONG_TYPE);
            assertReadyForConsent(subjectType);
        }

        JsonObject settings = subjectType.getSettings() == null ? new JsonObject() : new JsonObject(subjectType.getSettings());
        settings.put(SubjectTypeSettingKey.consentRequired.name(), request.isConsentRequired());
        settings.put(SubjectTypeSettingKey.minorGuardianAllowed.name(), request.isMinorGuardianAllowed());
        settings.put(SubjectTypeSettingKey.disabilityGuardianAllowed.name(), request.isDisabilityGuardianAllowed());
        String switchedOn = SubjectTypeSettingKey.consentSwitchedOnDateTime.name();
        if (request.isConsentRequired() && settings.get(switchedOn) == null) {
            settings.put(switchedOn, new DateTime(DateTimeZone.UTC).toString());
        }
        subjectType.setSettings(settings);
        subjectTypeRepository.save(subjectType);

        Object date = settings.get(switchedOn);
        return new SubjectTypeConsentResponse(request.isConsentRequired(), date == null ? null : date.toString(),
                request.isMinorGuardianAllowed(), request.isDisabilityGuardianAllowed());
    }

    private void assertReadyForConsent(SubjectType subjectType) {
        boolean hasLiveNotice = publishedConsentNoticeRepository.findByOrganisationIdAndSubjectTypeAndStatus(
                UserContextHolder.getUserContext().getOrganisationId(), subjectType, PublishedConsentNotice.Status.live) != null;
        boolean hasConsentForm = formMappingService.findBy(subjectType, null, null, FormType.Consent) != null;
        if (hasLiveNotice && hasConsentForm) return;
        String missing = !hasLiveNotice && !hasConsentForm ? "a published notice and a Consent form"
                : !hasLiveNotice ? "a published notice" : "a Consent form";
        throw new ConsentSwitchRefused(HttpStatus.BAD_REQUEST,
                String.format("Consent can't be switched on for %s yet. It needs %s.", subjectType.getName(), missing));
    }
}
