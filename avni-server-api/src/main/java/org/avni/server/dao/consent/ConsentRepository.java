package org.avni.server.dao.consent;

import org.avni.server.dao.TransactionalDataRepository;
import org.avni.server.domain.consent.Consent;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

/**
 * Not exported: without this, the framework would serve any consent by its number to any user of the organisation,
 * with no check of the person or the catchment. Consents are read only through the sync routes (avniproject/avni-server#1146).
 */
@Repository
@RepositoryRestResource(collectionResourceRel = "consent", path = "consent", exported = false)
public interface ConsentRepository extends TransactionalDataRepository<Consent> {
    Consent findByUuidAndOrganisationId(String uuid, Long organisationId);
}
