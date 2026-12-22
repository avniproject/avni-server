package org.avni.server.web.consent;

import org.avni.server.service.consent.ConsentService;
import org.avni.server.service.consent.ConsentUploadRefused;
import org.avni.server.web.request.consent.ConsentRequest;
import org.avni.server.web.request.consent.ConsentWithdrawalRequest;
import org.avni.server.web.response.AvniEntityResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * The phone's routes for consents and withdrawals (avniproject/avni-server#1146). The upload checks no privilege, as
 * a person's own upload doesn't: a user who lost Register subject after recording a consent offline still syncs it.
 */
@RestController
public class ConsentController {
    private static final Logger logger = LoggerFactory.getLogger(ConsentController.class);
    private final ConsentService consentService;

    @Autowired
    public ConsentController(ConsentService consentService) {
        this.consentService = consentService;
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

    @ExceptionHandler(ConsentUploadRefused.class)
    public ResponseEntity<Map<String, String>> refused(ConsentUploadRefused e) {
        logger.warn("Consent upload refused: {}", e.getMessage());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).contentType(MediaType.APPLICATION_JSON).body(Map.of("message", e.getMessage()));
    }
}
