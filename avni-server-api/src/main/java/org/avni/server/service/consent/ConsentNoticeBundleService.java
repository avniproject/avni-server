package org.avni.server.service.consent;

import org.avni.server.dao.consent.ConsentNoticeVersionRepository;
import org.avni.server.dao.consent.ConsentPersonalDataItemRepository;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract;
import org.avni.server.web.request.consent.ConsentPersonalDataItemContract;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * The notice files of the metadata bundle: consentPersonalDataItems.json (every item of the organisation, voided ones
 * too, so a void travels) and consentNoticeElements.json (one entry per draft, naming its subject type). A published
 * version's parts never leave: they stay behind with the notice they were published as (decision 39).
 */
@Service
public class ConsentNoticeBundleService {
    private final ConsentPersonalDataItemRepository dataItemRepository;
    private final ConsentNoticeVersionRepository versionRepository;
    private final ConsentNoticeTreeService treeService;

    public ConsentNoticeBundleService(ConsentPersonalDataItemRepository dataItemRepository, ConsentNoticeVersionRepository versionRepository,
                                      ConsentNoticeTreeService treeService) {
        this.dataItemRepository = dataItemRepository;
        this.versionRepository = versionRepository;
        this.treeService = treeService;
    }

    @Transactional(readOnly = true)
    public List<ConsentPersonalDataItemContract> exportDataItems(Long organisationId) {
        return dataItemRepository.findAllByOrganisationIdOrderByIdAsc(organisationId).stream().map(ConsentPersonalDataItemContract::fromEntity).toList();
    }

    /**
     * Each draft's parts, with no version uuid, label, status, wording set or published notice.
     */
    @Transactional(readOnly = true)
    public List<ConsentNoticeTreeContract> exportDrafts(Long organisationId) {
        return versionRepository.findAllByOrganisationIdAndStatusOrderByIdAsc(organisationId, ConsentNoticeVersion.Status.draft).stream()
                .map(draft -> {
                    ConsentNoticeTreeContract tree = ConsentNoticeTreeService.toContract(treeService.read(draft, organisationId));
                    return new ConsentNoticeTreeContract(null, tree.subjectTypeUuid(), tree.domain(), tree.headingCode(), tree.retentionCount(),
                            tree.retentionUnit(), tree.retentionTrigger(), tree.withdrawalChannels(), tree.withdrawalEffect(), tree.replyDays(),
                            tree.purposes(), tree.recipients());
                }).toList();
    }
}
