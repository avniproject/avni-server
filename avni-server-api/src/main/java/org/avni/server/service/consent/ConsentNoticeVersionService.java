package org.avni.server.service.consent;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.consent.ConsentNoticeVersionRepository;
import org.avni.server.dao.consent.PublishedConsentNoticeRepository;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.util.BadRequestError;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A subject type's notice versions: start a draft, clone a published version, publish. Every write here needs Edit
 * consent notice; reads need only a signed-in user. Every read is limited to the user's own organisation, because
 * the database's access rule still shows an organisation group's other members' rows.
 */
@Service
public class ConsentNoticeVersionService {
    private final ConsentNoticeVersionRepository versionRepository;
    private final PublishedConsentNoticeRepository publishedRepository;
    private final SubjectTypeRepository subjectTypeRepository;
    private final ConsentTemplateSetService templateSetService;
    private final AccessControlService accessControlService;
    private final List<ConsentNoticeVersionParts> parts;

    public ConsentNoticeVersionService(ConsentNoticeVersionRepository versionRepository,
                                       PublishedConsentNoticeRepository publishedRepository,
                                       SubjectTypeRepository subjectTypeRepository,
                                       ConsentTemplateSetService templateSetService,
                                       AccessControlService accessControlService,
                                       List<ConsentNoticeVersionParts> parts) {
        this.versionRepository = versionRepository;
        this.publishedRepository = publishedRepository;
        this.subjectTypeRepository = subjectTypeRepository;
        this.templateSetService = templateSetService;
        this.accessControlService = accessControlService;
        this.parts = parts == null ? Collections.emptyList() : parts;
    }

    @Transactional(readOnly = true)
    public List<ConsentNoticeVersion> list(String subjectTypeUuid) {
        return versionRepository.findAllByOrganisationIdAndSubjectTypeOrderByVersionOrderDesc(organisationId(), subjectType(subjectTypeUuid));
    }

    @Transactional(readOnly = true)
    public ConsentNoticeVersion get(String versionUuid) {
        ConsentNoticeVersion version = versionRepository.findByUuidAndOrganisationId(versionUuid, organisationId());
        if (version == null) throw new EntityNotFoundException(String.format("Notice version %s not found", versionUuid));
        return version;
    }

    /**
     * The published notice of each given version that has one, by version id.
     */
    @Transactional(readOnly = true)
    public Map<Long, PublishedConsentNotice> publishedNotices(List<ConsentNoticeVersion> versions) {
        if (versions.isEmpty()) return Collections.emptyMap();
        return publishedRepository.findAllByOrganisationIdAndConsentNoticeVersionIn(organisationId(), versions).stream()
                .collect(Collectors.toMap(notice -> notice.getConsentNoticeVersion().getId(), Function.identity()));
    }

    @Transactional
    public ConsentNoticeVersion createDraft(String subjectTypeUuid) {
        accessControlService.checkPrivilege(PrivilegeType.EditConsentNotice);
        return startDraft(subjectType(subjectTypeUuid));
    }

    /**
     * A subject type's first draft, or a fresh one after its last was published, on Avni's latest released wording.
     * avniproject/avni-server#1140 calls this to start a draft from a domain sample.
     */
    @Transactional
    public ConsentNoticeVersion createDraft(SubjectType subjectType) {
        accessControlService.checkPrivilege(PrivilegeType.EditConsentNotice);
        return startDraft(subjectType);
    }

    public void assertEditable(ConsentNoticeVersion version) {
        if (version.isPublished())
            throw new BadRequestError("Version %s is published and can't be changed. Clone it to make a new draft", version.getVersionLabel());
    }

    private ConsentNoticeVersion startDraft(SubjectType subjectType) {
        refuseSecondDraft(subjectType);
        return newDraft(subjectType, templateSetService.getLatestReleased(), null);
    }

    /**
     * Takes the subject type's draft lock first, so of two drafts started at once the second waits, then sees the
     * first and is refused with this message, rather than failing on the database's one-draft rule.
     */
    private void refuseSecondDraft(SubjectType subjectType) {
        versionRepository.lockDraftsOf(subjectType.getId());
        ConsentNoticeVersion draft = versionRepository.findByOrganisationIdAndSubjectTypeAndStatus(organisationId(), subjectType, ConsentNoticeVersion.Status.draft);
        if (draft != null)
            throw new BadRequestError("A draft already exists for %s (version %d). Open it, or publish it first", subjectType.getName(), draft.getVersionOrder());
    }

    private ConsentNoticeVersion newDraft(SubjectType subjectType, ConsentTemplateSet templateSet, ConsentNoticeVersion clonedFrom) {
        ConsentNoticeVersion draft = new ConsentNoticeVersion();
        draft.assignUUID();
        draft.setOrganisationId(organisationId());
        draft.setSubjectType(subjectType);
        draft.setTemplateSet(templateSet);
        draft.setClonedFrom(clonedFrom);
        draft.setVersionOrder(versionRepository.maxVersionOrder(organisationId(), subjectType) + 1);
        return versionRepository.save(draft);
    }

    private SubjectType subjectType(String subjectTypeUuid) {
        SubjectType subjectType = subjectTypeUuid == null ? null : subjectTypeRepository.findByUuid(subjectTypeUuid);
        if (subjectType == null) throw new EntityNotFoundException(String.format("Subject type %s not found", subjectTypeUuid));
        return subjectType;
    }

    private static Long organisationId() {
        return UserContextHolder.getUserContext().getOrganisationId();
    }
}
