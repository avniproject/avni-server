package org.avni.server.dao.consent;

import org.avni.server.dao.OperatingIndividualScopeAwareRepository;
import org.avni.server.dao.SyncParameters;
import org.avni.server.dao.TransactionalDataRepository;
import org.avni.server.domain.consent.ConsentWithdrawal;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

import static org.avni.server.dao.consent.ConsentSyncSpecification.noFilter;
import static org.avni.server.dao.consent.ConsentSyncSpecification.usesStrategyTimeFilter;

/**
 * Not exported, for the same reason as {@link ConsentRepository}. Synced as consents are.
 */
@Repository
@RepositoryRestResource(collectionResourceRel = "consentWithdrawal", path = "consentWithdrawal", exported = false)
public interface ConsentWithdrawalRepository extends TransactionalDataRepository<ConsentWithdrawal>, OperatingIndividualScopeAwareRepository<ConsentWithdrawal> {
    ConsentWithdrawal findByUuidAndOrganisationId(String uuid, Long organisationId);

    @Override
    default Specification<ConsentWithdrawal> syncStrategySpecification(SyncParameters syncParameters) {
        return ConsentSyncSpecification.strategy(this, syncParameters);
    }

    @Override
    default Specification<ConsentWithdrawal> getAuditSpecification(SyncParameters syncParameters) {
        return usesStrategyTimeFilter(syncParameters) ? noFilter() : OperatingIndividualScopeAwareRepository.super.getAuditSpecification(syncParameters);
    }

    @Override
    default boolean isEntityChanged(SyncParameters syncParameters) {
        Specification<ConsentWithdrawal> specification = syncStrategySpecification(syncParameters).and(syncDisabledSpecification());
        if (!usesStrategyTimeFilter(syncParameters))
            specification = syncEntityChangedAuditSpecification(syncParameters).and(specification);
        return count(specification) > 0;
    }
}
