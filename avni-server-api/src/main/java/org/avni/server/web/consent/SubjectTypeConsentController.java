package org.avni.server.web.consent;

import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.service.consent.ConsentSwitchRefused;
import org.avni.server.service.consent.SubjectTypeConsentService;
import org.avni.server.web.request.consent.SubjectTypeConsentRequest;
import org.avni.server.web.response.consent.SubjectTypeConsentResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * The consent switch on a subject type. Its own controller, so its refusals answer {message} without changing how
 * any other subject type route answers an error. {uuid} is the subject type's uuid.
 */
@RestController
public class SubjectTypeConsentController {
    static final String NO_PRIVILEGE = "You need the Edit subject type permission to change consent settings.";

    private final AccessControlService accessControlService;
    private final SubjectTypeConsentService service;

    @Autowired
    public SubjectTypeConsentController(AccessControlService accessControlService, SubjectTypeConsentService service) {
        this.accessControlService = accessControlService;
        this.service = service;
    }

    @PutMapping("/web/subjectType/{uuid}/consent")
    @Transactional
    @PreAuthorize("hasAnyAuthority('user')")
    public SubjectTypeConsentResponse save(@PathVariable String uuid, @RequestBody SubjectTypeConsentRequest request) {
        accessControlService.checkPrivilege(PrivilegeType.EditSubjectType);
        return service.save(uuid, request);
    }

    // The exception's own text names a privilege enum; App Designer shows this sentence instead.
    @ExceptionHandler(AvniAccessException.class)
    public ResponseEntity<Map<String, String>> noPrivilege(AvniAccessException e) {
        return message(HttpStatus.FORBIDDEN, NO_PRIVILEGE);
    }

    @ExceptionHandler(ConsentSwitchRefused.class)
    public ResponseEntity<Map<String, String>> refused(ConsentSwitchRefused e) {
        return message(e.getStatus(), e.getMessage());
    }

    private static ResponseEntity<Map<String, String>> message(HttpStatus status, String text) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of("message", text));
    }
}
