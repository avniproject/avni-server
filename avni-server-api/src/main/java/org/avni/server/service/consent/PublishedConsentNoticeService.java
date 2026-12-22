package org.avni.server.service.consent;

import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.consent.PublishedConsentNoticeRepository;
import org.avni.server.domain.CHSEntity;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.NonScopeAwareService;
import org.joda.time.DateTime;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Published notices as phones and the Data Entry App read them. Every read names the user's own organisation: the
 * table's access rule hides a parent's rows but still shows an organisation group member's, and a phone must hold
 * only its own organisation's notices.
 */
@Service
public class PublishedConsentNoticeService implements NonScopeAwareService {
    private final PublishedConsentNoticeRepository repository;
    private final SubjectTypeRepository subjectTypeRepository;

    @Autowired
    public PublishedConsentNoticeService(PublishedConsentNoticeRepository repository, SubjectTypeRepository subjectTypeRepository) {
        this.repository = repository;
        this.subjectTypeRepository = subjectTypeRepository;
    }

    @Override
    public boolean isNonScopeEntityChanged(DateTime lastModifiedDateTime) {
        return repository.existsByOrganisationIdAndLastModifiedDateTimeGreaterThan(ownOrganisationId(), lastModifiedDateTime.toDate());
    }

    public Page<PublishedConsentNotice> syncPage(DateTime lastModifiedDateTime, DateTime now, Pageable pageable) {
        return repository.findByOrganisationIdAndLastModifiedDateTimeIsBetweenOrderByLastModifiedDateTimeAscIdAsc(
                ownOrganisationId(), lastModifiedDateTime.toDate(), CHSEntity.toDate(now), pageable);
    }

    public Optional<PublishedConsentNotice> live(String subjectTypeUuid) {
        SubjectType subjectType = subjectTypeRepository.findByUuid(subjectTypeUuid);
        if (subjectType == null) return Optional.empty();
        return Optional.ofNullable(repository.findByOrganisationIdAndSubjectTypeAndStatus(ownOrganisationId(), subjectType, PublishedConsentNotice.Status.live));
    }

    public List<PublishedConsentNotice> listFor(String subjectTypeUuid) {
        SubjectType subjectType = subjectTypeRepository.findByUuid(subjectTypeUuid);
        if (subjectType == null) return List.of();
        return repository.findAllByOrganisationIdAndSubjectTypeOrderByVersionOrderDesc(ownOrganisationId(), subjectType);
    }

    private Long ownOrganisationId() {
        return UserContextHolder.getUserContext().getOrganisationId();
    }
}
