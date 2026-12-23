package org.avni.server.web.consent;

import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.consent.ConsentRepository;
import org.avni.server.dao.consent.ConsentWithdrawalRepository;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.domain.consent.Consent;
import org.avni.server.domain.consent.ConsentWithdrawal;
import org.avni.server.domain.sync.SyncEntityName;
import org.avni.server.service.ScopeBasedSyncService;
import org.avni.server.service.UserService;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.service.consent.ConsentService;
import org.avni.server.service.consent.ConsentUploadRefused;
import org.avni.server.web.RestControllerResourceProcessor;
import org.avni.server.web.request.consent.ConsentRequest;
import org.avni.server.web.request.consent.ConsentWithdrawalRequest;
import org.avni.server.web.response.AvniEntityResponse;
import org.avni.server.web.response.slice.SlicedResources;
import org.joda.time.DateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.SliceImpl;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.hateoas.CollectionModel;
import org.springframework.hateoas.EntityModel;
import org.springframework.hateoas.Link;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Collections;
import java.util.Map;

import static org.avni.server.web.resourceProcessors.ResourceProcessor.addAuditFields;

/**
 * The phone's routes for consents and withdrawals (avniproject/avni-server#1146). The upload checks no privilege, as
 * a person's own upload doesn't: a user who lost Register subject after recording a consent offline still syncs it.
 * The pull is per subject type, sliced for the phone (v2) and paged for an older phone, as subject programme
 * eligibility's; a missing or unknown subject type gets an empty answer.
 */
@RestController
public class ConsentController {
    private static final Logger logger = LoggerFactory.getLogger(ConsentController.class);
    private final ConsentService consentService;
    private final ConsentRepository consentRepository;
    private final ConsentWithdrawalRepository consentWithdrawalRepository;
    private final SubjectTypeRepository subjectTypeRepository;
    private final ScopeBasedSyncService<Consent> consentSync;
    private final ScopeBasedSyncService<ConsentWithdrawal> withdrawalSync;
    private final UserService userService;
    private final AccessControlService accessControlService;
    static final String NO_VIEW_PRIVILEGE = "You need the View subject permission for this subject type to receive its consents.";

    private final RestControllerResourceProcessor<Consent> consents = new RestControllerResourceProcessor<>() {
        @Override
        public EntityModel<Consent> process(EntityModel<Consent> resource) {
            Consent consent = resource.getContent();
            resource.removeLinks();
            resource.add(Link.of(consent.getIndividual().getUuid(), "individualUUID"));
            resource.add(Link.of(consent.getPublishedConsentNotice().getUuid(), "publishedNoticeUuid"));
            addAuditFields(consent, resource);
            return resource;
        }
    };

    private final RestControllerResourceProcessor<ConsentWithdrawal> withdrawals = new RestControllerResourceProcessor<>() {
        @Override
        public EntityModel<ConsentWithdrawal> process(EntityModel<ConsentWithdrawal> resource) {
            ConsentWithdrawal withdrawal = resource.getContent();
            resource.removeLinks();
            resource.add(Link.of(withdrawal.getIndividual().getUuid(), "individualUUID"));
            if (withdrawal.getPublishedConsentNotice() != null)
                resource.add(Link.of(withdrawal.getPublishedConsentNotice().getUuid(), "publishedNoticeUuid"));
            if (withdrawal.getConsent() != null)
                resource.add(Link.of(withdrawal.getConsent().getUuid(), "consentUuid"));
            addAuditFields(withdrawal, resource);
            return resource;
        }
    };

    @Autowired
    public ConsentController(ConsentService consentService, ConsentRepository consentRepository, ConsentWithdrawalRepository consentWithdrawalRepository,
                             SubjectTypeRepository subjectTypeRepository, ScopeBasedSyncService<Consent> consentSync,
                             ScopeBasedSyncService<ConsentWithdrawal> withdrawalSync, UserService userService,
                             AccessControlService accessControlService) {
        this.consentService = consentService;
        this.consentRepository = consentRepository;
        this.consentWithdrawalRepository = consentWithdrawalRepository;
        this.subjectTypeRepository = subjectTypeRepository;
        this.consentSync = consentSync;
        this.withdrawalSync = withdrawalSync;
        this.userService = userService;
        this.accessControlService = accessControlService;
    }

    @GetMapping(value = "/consent/v2")
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public SlicedResources<EntityModel<Consent>> getConsentsAsSlice(
            @RequestParam("lastModifiedDateTime") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) DateTime lastModifiedDateTime,
            @RequestParam("now") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) DateTime now,
            @RequestParam(value = "subjectTypeUuid", required = false) String subjectTypeUuid,
            Pageable pageable) {
        SubjectType subjectType = subjectType(subjectTypeUuid);
        if (subjectType == null) return consents.wrap(new SliceImpl<>(Collections.emptyList()));
        return consents.wrap(consentSync.getSyncResultsBySubjectTypeRegistrationLocationAsSlice(consentRepository, userService.getCurrentUser(), lastModifiedDateTime, now, subjectType.getId(), pageable, subjectType, SyncEntityName.Consent));
    }

    @GetMapping(value = "/consent")
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public CollectionModel<EntityModel<Consent>> getConsents(
            @RequestParam("lastModifiedDateTime") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) DateTime lastModifiedDateTime,
            @RequestParam("now") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) DateTime now,
            @RequestParam(value = "subjectTypeUuid", required = false) String subjectTypeUuid,
            Pageable pageable) {
        SubjectType subjectType = subjectType(subjectTypeUuid);
        if (subjectType == null) return consents.wrap(new PageImpl<>(Collections.emptyList()));
        return consents.wrap(consentSync.getSyncResultsBySubjectTypeRegistrationLocation(consentRepository, userService.getCurrentUser(), lastModifiedDateTime, now, subjectType.getId(), pageable, subjectType, SyncEntityName.Consent));
    }

    @GetMapping(value = "/consentWithdrawal/v2")
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public SlicedResources<EntityModel<ConsentWithdrawal>> getWithdrawalsAsSlice(
            @RequestParam("lastModifiedDateTime") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) DateTime lastModifiedDateTime,
            @RequestParam("now") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) DateTime now,
            @RequestParam(value = "subjectTypeUuid", required = false) String subjectTypeUuid,
            Pageable pageable) {
        SubjectType subjectType = subjectType(subjectTypeUuid);
        if (subjectType == null) return withdrawals.wrap(new SliceImpl<>(Collections.emptyList()));
        return withdrawals.wrap(withdrawalSync.getSyncResultsBySubjectTypeRegistrationLocationAsSlice(consentWithdrawalRepository, userService.getCurrentUser(), lastModifiedDateTime, now, subjectType.getId(), pageable, subjectType, SyncEntityName.ConsentWithdrawal));
    }

    @GetMapping(value = "/consentWithdrawal")
    @PreAuthorize(value = "hasAnyAuthority('user')")
    @Transactional(readOnly = true)
    public CollectionModel<EntityModel<ConsentWithdrawal>> getWithdrawals(
            @RequestParam("lastModifiedDateTime") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) DateTime lastModifiedDateTime,
            @RequestParam("now") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) DateTime now,
            @RequestParam(value = "subjectTypeUuid", required = false) String subjectTypeUuid,
            Pageable pageable) {
        SubjectType subjectType = subjectType(subjectTypeUuid);
        if (subjectType == null) return withdrawals.wrap(new PageImpl<>(Collections.emptyList()));
        return withdrawals.wrap(withdrawalSync.getSyncResultsBySubjectTypeRegistrationLocation(consentWithdrawalRepository, userService.getCurrentUser(), lastModifiedDateTime, now, subjectType.getId(), pageable, subjectType, SyncEntityName.ConsentWithdrawal));
    }

    private SubjectType subjectType(String subjectTypeUuid) {
        if (subjectTypeUuid == null || subjectTypeUuid.isEmpty()) return null;
        SubjectType subjectType = subjectTypeRepository.findByUuid(subjectTypeUuid);
        // As the sync details: a phone only pulls the records of subject types it may see.
        if (subjectType != null) accessControlService.checkSubjectPrivilege(PrivilegeType.ViewSubject, subjectType);
        return subjectType;
    }

    @PostMapping(value = "/consents")
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public AvniEntityResponse saveConsent(@RequestBody ConsentRequest request) {
        return new AvniEntityResponse(consentService.saveFromPhone(request));
    }

    @PostMapping(value = "/consentWithdrawals")
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public AvniEntityResponse saveWithdrawal(@RequestBody ConsentWithdrawalRequest request) {
        return new AvniEntityResponse(consentService.saveFromPhone(request));
    }

    // The exception's own text names a privilege enum; the phone shows this sentence instead.
    @ExceptionHandler(AvniAccessException.class)
    public ResponseEntity<Map<String, String>> noPrivilege(AvniAccessException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON).body(Map.of("message", NO_VIEW_PRIVILEGE));
    }

    @ExceptionHandler(ConsentUploadRefused.class)
    public ResponseEntity<Map<String, String>> refused(ConsentUploadRefused e) {
        logger.warn("Consent upload refused: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON).body(Map.of("message", e.getMessage()));
    }
}
