package org.avni.server.dao.consent;

import org.avni.server.dao.CHSRepository;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.List;

/**
 * Not exported, so no web address the framework derives can read, create or change a published notice. Only
 * publishing writes one. Every read names the organisation (see ConsentNoticeVersionRepository).
 */
@Repository
@RepositoryRestResource(collectionResourceRel = "publishedConsentNotice", path = "publishedConsentNotice", exported = false)
public interface PublishedConsentNoticeRepository extends CHSRepository<PublishedConsentNotice>, JpaRepository<PublishedConsentNotice, Long> {
    PublishedConsentNotice findByOrganisationIdAndSubjectTypeAndStatus(Long organisationId, SubjectType subjectType, PublishedConsentNotice.Status status);

    boolean existsByOrganisationIdAndSubjectTypeAndVersionLabel(Long organisationId, SubjectType subjectType, String versionLabel);

    PublishedConsentNotice findByConsentNoticeVersion(ConsentNoticeVersion consentNoticeVersion);

    List<PublishedConsentNotice> findAllByOrganisationIdAndSubjectType(Long organisationId, SubjectType subjectType);

    List<PublishedConsentNotice> findAllByOrganisationIdAndConsentNoticeVersionIn(Long organisationId, Collection<ConsentNoticeVersion> versions);
}
