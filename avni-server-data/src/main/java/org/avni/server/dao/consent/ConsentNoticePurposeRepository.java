package org.avni.server.dao.consent;

import org.avni.server.dao.CHSRepository;
import org.avni.server.domain.consent.ConsentNoticePurpose;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Not exported. Every read names the version and the organisation. Voided purposes are included, so a save can
 * revive one by its uuid.
 */
@Repository
@RepositoryRestResource(collectionResourceRel = "consentNoticePurpose", path = "consentNoticePurpose", exported = false)
public interface ConsentNoticePurposeRepository extends CHSRepository<ConsentNoticePurpose>, JpaRepository<ConsentNoticePurpose, Long> {
    List<ConsentNoticePurpose> findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(ConsentNoticeVersion version, Long organisationId);
}
