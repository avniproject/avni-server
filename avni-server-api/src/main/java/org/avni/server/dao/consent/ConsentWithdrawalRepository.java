package org.avni.server.dao.consent;

import org.avni.server.dao.TransactionalDataRepository;
import org.avni.server.domain.consent.ConsentWithdrawal;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

/**
 * Not exported, for the same reason as {@link ConsentRepository}.
 */
@Repository
@RepositoryRestResource(collectionResourceRel = "consentWithdrawal", path = "consentWithdrawal", exported = false)
public interface ConsentWithdrawalRepository extends TransactionalDataRepository<ConsentWithdrawal> {
    ConsentWithdrawal findByUuidAndOrganisationId(String uuid, Long organisationId);
}
