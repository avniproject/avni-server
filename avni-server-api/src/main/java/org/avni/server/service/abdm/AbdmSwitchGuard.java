package org.avni.server.service.abdm;

import org.avni.server.application.OrganisationConfigSettingKey;
import org.avni.server.dao.externalSystem.ExternalSystemConfigRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.extenalSystem.ExternalSystemConfig;
import org.avni.server.domain.extenalSystem.SystemName;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

// The two ABDM switches can be turned on only in an organisation whose Eka settings a super administrator has saved.
// Elsewhere the settings screen does not show them, and a save that turns one on is refused whole, saying why.
@Component
public class AbdmSwitchGuard {
    static final String NO_EKA_SETTINGS = "ABDM cannot be turned on: this organisation has no Eka settings. " +
            "Ask the Avni team to add them first. Nothing was saved.";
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

    // Why these settings cannot be saved over the stored ones, to show the user; empty when they can. Switching off is
    // always taken, and so is a switch already on, as screens that save other settings send every setting back.
    public Optional<String> refusal(JsonObject incoming, JsonObject stored, Long organisationId) {
        if (incoming == null) return Optional.empty();
        boolean turnsOneOn = SWITCHES.stream()
                .anyMatch(key -> Boolean.TRUE.equals(incoming.get(key)) && (stored == null || !Boolean.TRUE.equals(stored.get(key))));
        return !turnsOneOn || available(organisationId) ? Optional.empty() : Optional.of(NO_EKA_SETTINGS);
    }
}
