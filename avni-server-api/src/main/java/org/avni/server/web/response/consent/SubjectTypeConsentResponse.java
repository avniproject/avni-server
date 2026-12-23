package org.avni.server.web.response.consent;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The four consent values as stored after the switch's save. consentSwitchedOnDateTime is null until consent is
 * first switched on.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record SubjectTypeConsentResponse(boolean consentRequired, String consentSwitchedOnDateTime,
                                         boolean minorGuardianAllowed, boolean disabilityGuardianAllowed) {
}
