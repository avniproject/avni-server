package org.avni.server.service.abdm;

import org.avni.server.application.OrganisationConfigSettingKey;
import org.avni.server.dao.externalSystem.ExternalSystemConfigRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.extenalSystem.ExternalSystemConfig;
import org.avni.server.domain.extenalSystem.SystemName;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

// The two ABDM switches can be turned on only in an organisation whose Eka settings a super administrator has saved.
// Elsewhere the settings screen does not show them and a request that turns one on leaves it as it was.
@Component
public class AbdmSwitchGuard {
    private static final Logger logger = LoggerFactory.getLogger(AbdmSwitchGuard.class);
    private static final List<String> SWITCHES = List.of(
            OrganisationConfigSettingKey.enableAbha.name(),
            OrganisationConfigSettingKey.enableAbdmRecordSharing.name());

    private final ExternalSystemConfigRepository externalSystemConfigRepository;

    @Autowired
    public AbdmSwitchGuard(ExternalSystemConfigRepository externalSystemConfigRepository) {
        this.externalSystemConfigRepository = externalSystemConfigRepository;
    }

    public boolean available(Long organisationId) {
        ExternalSystemConfig eka = externalSystemConfigRepository.findBySystemNameAndOrganisationId(SystemName.Eka, organisationId);
        return eka != null && !eka.isVoided();
    }

    // Switching off is always taken, and a switch already on stays on.
    public void dropSwitchOnWhereUnavailable(JsonObject incoming, JsonObject stored, Long organisationId) {
        if (incoming == null) return;
        List<String> turnedOn = SWITCHES.stream()
                .filter(key -> Boolean.TRUE.equals(incoming.get(key)) && (stored == null || !Boolean.TRUE.equals(stored.get(key))))
                .toList();
        if (turnedOn.isEmpty() || available(organisationId)) return;
        turnedOn.forEach(incoming::remove);
        logger.warn("Organisation {} has no Eka settings, so {} stays off", organisationId, turnedOn);
    }
}
