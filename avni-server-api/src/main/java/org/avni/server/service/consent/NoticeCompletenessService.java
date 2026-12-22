package org.avni.server.service.consent;

import org.avni.server.dao.consent.ConsentTemplateSetLanguageRepository;
import org.avni.server.domain.Locale;
import org.avni.server.domain.OrganisationConfig;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.consent.ConsentTemplateSetLanguage;
import org.avni.server.service.OrganisationConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

@Service
public class NoticeCompletenessService {
    private final ConsentTemplateSetLanguageRepository languageRepository;
    private final OrganisationConfigService organisationConfigService;

    @Autowired
    public NoticeCompletenessService(ConsentTemplateSetLanguageRepository languageRepository,
                                     OrganisationConfigService organisationConfigService) {
        this.languageRepository = languageRepository;
        this.organisationConfigService = organisationConfigService;
    }

    /**
     * The languages a notice built on this wording set is complete in, as locale names. For now that is English or
     * nothing: English is complete when the set has a live English wording and the organisation's data protection
     * contact has every required field. avniproject/avni-server#1156 extends this to the organisation's other
     * languages, which also need the contact's translations.
     */
    public List<String> completeLanguages(ConsentTemplateSet templateSet) {
        if (templateSet == null) {
            throw new IllegalArgumentException("A notice always has a wording set");
        }
        ConsentTemplateSetLanguage english = languageRepository.findByTemplateSetAndLocale(templateSet, Locale.en);
        if (english == null || english.isVoided()) {
            return Collections.emptyList();
        }
        if (!DataProtectionContactValidator.missingRequiredFields(storedContact()).isEmpty()) {
            return Collections.emptyList();
        }
        return List.of(Locale.en.name());
    }

    private Object storedContact() {
        OrganisationConfig config = organisationConfigService.getCurrentOrganisationConfig();
        if (config == null || config.getSettings() == null) {
            return null;
        }
        return config.getSettings().get(DataProtectionContactValidator.KEY);
    }
}
