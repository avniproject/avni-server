package org.avni.server.dao.consent;

import org.avni.server.dao.CHSRepository;
import org.avni.server.domain.consent.ConsentNoticeRecipient;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;
import org.springframework.stereotype.Repository;

import java.util.List;

/**
 * Not exported. Every read names the version and the organisation; voided recipients are included.
 */
@Repository
@RepositoryRestResource(collectionResourceRel = "consentNoticeRecipient", path = "consentNoticeRecipient", exported = false)
public interface ConsentNoticeRecipientRepository extends CHSRepository<ConsentNoticeRecipient>, JpaRepository<ConsentNoticeRecipient, Long> {
    List<ConsentNoticeRecipient> findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(ConsentNoticeVersion version, Long organisationId);
}
