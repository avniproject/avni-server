package org.avni.server.application;

import java.util.List;

public enum SubjectTypeSettingKey {
    displayRegistrationDetails, displayPlannedEncounters, removalReasonConceptUuid,
    consentRequired, consentSwitchedOnDateTime, minorGuardianAllowed, disabilityGuardianAllowed;

    /**
     * Changed only by the consent switch's own save (avniproject/avni-server#1145). Every other subject type save
     * keeps the stored values, and the bundle download leaves them out.
     */
    public static final List<SubjectTypeSettingKey> CONSENT_KEYS =
            List.of(consentRequired, consentSwitchedOnDateTime, minorGuardianAllowed, disabilityGuardianAllowed);
}
