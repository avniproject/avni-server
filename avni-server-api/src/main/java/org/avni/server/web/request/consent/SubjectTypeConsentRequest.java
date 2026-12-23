package org.avni.server.web.request.consent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * The consent switch and the two guardian options, sent whole on every call. A missing value is read as false. The
 * date consent was first switched on is the server's to set, so one sent here is ignored.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SubjectTypeConsentRequest(Boolean consentRequired, Boolean minorGuardianAllowed, Boolean disabilityGuardianAllowed) {
    public boolean isConsentRequired() {
        return Boolean.TRUE.equals(consentRequired);
    }

    public boolean isMinorGuardianAllowed() {
        return Boolean.TRUE.equals(minorGuardianAllowed);
    }

    public boolean isDisabilityGuardianAllowed() {
        return Boolean.TRUE.equals(disabilityGuardianAllowed);
    }
}
