package org.avni.server.dao.consent;

import org.avni.server.dao.OperatingIndividualScopeAwareRepository;
import org.avni.server.dao.SubjectTreeItemRepository;
import org.avni.server.dao.SyncParameters;
import org.avni.server.dao.TransactionalDataRepository;
import org.avni.server.domain.AddressLevel;
import org.avni.server.domain.consent.Consent;
import org.avni.server.framework.security.UserContextHolder;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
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
public interface ConsentRepository extends TransactionalDataRepository<Consent>, OperatingIndividualScopeAwareRepository<Consent>, SubjectTreeItemRepository {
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

    // The columns copied from the person, when the person moves (as EncounterRepository). Bumps the last-modified
    // time so the new place's phones pull the record.
    @Modifying(clearAutomatically = true)
    @Query(value = "update consent r set " +
            "address_id = :addressId, " +
            "sync_concept_1_value = :syncAttribute1Value, " +
            "sync_concept_2_value = :syncAttribute2Value, " +
            "last_modified_date_time = (current_timestamp + id * (interval '1 millisecond')/1000), last_modified_by_id = :lastModifiedById " +
            "where r.individual_id = :individualId", nativeQuery = true)
    void updateSyncAttributesForIndividual(Long individualId, Long addressId, String syncAttribute1Value, String syncAttribute2Value, Long lastModifiedById);

    default void updateSyncAttributesForIndividual(Long individualId, Long addressId, String syncAttribute1Value, String syncAttribute2Value) {
        this.updateSyncAttributesForIndividual(individualId, addressId, syncAttribute1Value, syncAttribute2Value, UserContextHolder.getUserId());
    }

    // When a subject type's sync concepts change (UpdateSyncAttributesTasklet).
    @Modifying(clearAutomatically = true)
    @Query(value = "update consent r set " +
            "sync_concept_1_value = CAST((i.observations ->> CAST(:syncAttribute1 as text)) as text), " +
            "sync_concept_2_value = CAST((i.observations ->> CAST(:syncAttribute2 as text)) as text), " +
            "last_modified_date_time = (current_timestamp + r.id * (interval '1 millisecond')/1000), last_modified_by_id = :lastModifiedById " +
            "from individual i " +
            "where r.individual_id = i.id and i.subject_type_id = :subjectTypeId", nativeQuery = true)
    void updateConceptSyncAttributesForSubjectType(Long subjectTypeId, String syncAttribute1, String syncAttribute2, Long lastModifiedById);

    default void updateConceptSyncAttributesForSubjectType(Long subjectTypeId, String syncAttribute1, String syncAttribute2) {
        this.updateConceptSyncAttributesForSubjectType(subjectTypeId, syncAttribute1, syncAttribute2, UserContextHolder.getUserId());
    }

    // Voiding an address voids every record of the people there, these included. The row stays; never un-voided.
    @Modifying
    @Query(value = "update consent r set is_voided = true, last_modified_date_time = (current_timestamp + random() * 5000 * (interval '1 millisecond')), last_modified_by_id = :lastModifiedById " +
            "from individual i" +
            " where i.address_id = :addressId and i.id = r.individual_id and r.is_voided = false", nativeQuery = true)
    void voidSubjectItemsAt(Long addressId, Long lastModifiedById);

    @Override
    default void voidSubjectItemsAt(AddressLevel address) {
        this.voidSubjectItemsAt(address.getId(), UserContextHolder.getUserId());
    }
}
