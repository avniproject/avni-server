package org.avni.server.dao.consent;

import org.avni.server.dao.CHSRepository;
import org.avni.server.domain.consent.ConsentNoticePurposeLink;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Not exported. Every read names the version and the organisation; voided links are included.
 */
@Repository
@RepositoryRestResource(collectionResourceRel = "consentNoticePurposeLink", path = "consentNoticePurposeLink", exported = false)
public interface ConsentNoticePurposeLinkRepository extends CHSRepository<ConsentNoticePurposeLink>, JpaRepository<ConsentNoticePurposeLink, Long> {
    List<ConsentNoticePurposeLink> findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(ConsentNoticeVersion version, Long organisationId);
}
