package org.avni.server.dao.consent;

import org.avni.server.dao.CHSRepository;
import org.avni.server.domain.consent.ConsentPersonalDataItem;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * Not exported, as every notice table. Every read names the organisation, because the access rule still shows a
 * group's other members' rows to a group login.
 */
@Repository
@RepositoryRestResource(collectionResourceRel = "consentPersonalDataItem", path = "consentPersonalDataItem", exported = false)
public interface ConsentPersonalDataItemRepository extends CHSRepository<ConsentPersonalDataItem>, JpaRepository<ConsentPersonalDataItem, Long> {
    ConsentPersonalDataItem findByUuidAndOrganisationId(String uuid, Long organisationId);

    List<ConsentPersonalDataItem> findAllByOrganisationIdAndIsVoidedFalseOrderByNameAsc(Long organisationId);

    List<ConsentPersonalDataItem> findAllByOrganisationIdOrderByIdAsc(Long organisationId);

    ConsentPersonalDataItem findFirstByOrganisationIdAndNameIgnoreCaseAndIsVoidedFalse(Long organisationId, String name);

    List<ConsentPersonalDataItem> findAllByOrganisationIdAndUuidIn(Long organisationId, Collection<String> uuids);
}
