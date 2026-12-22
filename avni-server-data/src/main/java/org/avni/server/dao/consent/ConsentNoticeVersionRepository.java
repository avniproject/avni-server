package org.avni.server.dao.consent;

import jakarta.persistence.LockModeType;
import org.avni.server.dao.CHSRepository;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Not exported: Spring Data REST would otherwise answer reads at /consentNoticeVersion for any signed-in user of the
 * organisation or its group. Every read names the organisation, because the access rule still shows a group's
 * other members' rows to a group login.
 */
@Repository
@RepositoryRestResource(collectionResourceRel = "consentNoticeVersion", path = "consentNoticeVersion", exported = false)
public interface ConsentNoticeVersionRepository extends CHSRepository<ConsentNoticeVersion>, JpaRepository<ConsentNoticeVersion, Long> {
    ConsentNoticeVersion findByUuidAndOrganisationId(String uuid, Long organisationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from ConsentNoticeVersion v where v.uuid = :uuid and v.organisationId = :organisationId")
    ConsentNoticeVersion findByUuidAndOrganisationIdForUpdate(@Param("uuid") String uuid, @Param("organisationId") Long organisationId);

    List<ConsentNoticeVersion> findAllByOrganisationIdAndSubjectTypeOrderByVersionOrderDesc(Long organisationId, SubjectType subjectType);

    List<ConsentNoticeVersion> findAllByOrganisationIdAndStatusOrderByIdAsc(Long organisationId, ConsentNoticeVersion.Status status);

    ConsentNoticeVersion findByOrganisationIdAndSubjectTypeAndStatus(Long organisationId, SubjectType subjectType, ConsentNoticeVersion.Status status);

    @Query("select coalesce(max(v.versionOrder), 0) from ConsentNoticeVersion v where v.organisationId = :organisationId and v.subjectType = :subjectType")
    int maxVersionOrder(@Param("organisationId") Long organisationId, @Param("subjectType") SubjectType subjectType);

    /**
     * Holds the subject type's draft lock until the transaction ends. Starting a draft (new or cloned) takes it, so
     * two at once are told a draft already exists instead of failing on a database constraint.
     */
    @Query(value = "select 1 from pg_advisory_xact_lock(hashtext('consent_notice_version'), cast(:subjectTypeId as integer))", nativeQuery = true)
    Integer lockDraftsOf(@Param("subjectTypeId") Long subjectTypeId);
}
