package org.avni.server.dao.consent;

import org.avni.server.dao.OperatingIndividualScopeAwareRepository;
import org.avni.server.dao.SyncParameters;
import org.avni.server.dao.TransactionalDataRepository;
import org.avni.server.domain.consent.Consent;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

import static org.avni.server.dao.consent.ConsentSyncSpecification.noFilter;
import static org.avni.server.dao.consent.ConsentSyncSpecification.usesStrategyTimeFilter;

/**
 * Not exported: without this, the framework would serve any consent by its number to any user of the organisation,
 * with no check of the person or the catchment. Consents are read only through the sync routes (avniproject/avni-server#1146).
 */
@Repository
@RepositoryRestResource(collectionResourceRel = "consent", path = "consent", exported = false)
public interface ConsentRepository extends TransactionalDataRepository<Consent>, OperatingIndividualScopeAwareRepository<Consent> {
    Consent findByUuidAndOrganisationId(String uuid, Long organisationId);

    @Override
    default Specification<Consent> syncStrategySpecification(SyncParameters syncParameters) {
        return ConsentSyncSpecification.strategy(this, syncParameters);
    }

    @Override
    default Specification<Consent> getAuditSpecification(SyncParameters syncParameters) {
        return usesStrategyTimeFilter(syncParameters) ? noFilter() : OperatingIndividualScopeAwareRepository.super.getAuditSpecification(syncParameters);
    }

    @Override
    default boolean isEntityChanged(SyncParameters syncParameters) {
        Specification<Consent> specification = syncStrategySpecification(syncParameters).and(syncDisabledSpecification());
        if (!usesStrategyTimeFilter(syncParameters))
            specification = syncEntityChangedAuditSpecification(syncParameters).and(specification);
        return count(specification) > 0;
    }
}
