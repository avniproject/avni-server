package org.avni.server.dao.consent;

import org.avni.server.dao.CHSRepository;
import org.avni.server.domain.Locale;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.consent.ConsentTemplateSetLanguage;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

import java.util.List;

@Repository
@RepositoryRestResource(collectionResourceRel = "consentTemplateSetLanguage", path = "consentTemplateSetLanguage", exported = false)
public interface ConsentTemplateSetLanguageRepository extends CHSRepository<ConsentTemplateSetLanguage> {
    List<ConsentTemplateSetLanguage> findAllByTemplateSetAndIsVoidedFalseOrderByLocaleAsc(ConsentTemplateSet templateSet);

    ConsentTemplateSetLanguage findByTemplateSetAndLocale(ConsentTemplateSet templateSet, Locale locale);
}
