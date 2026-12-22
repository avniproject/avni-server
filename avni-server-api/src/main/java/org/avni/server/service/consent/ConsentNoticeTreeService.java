package org.avni.server.service.consent;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.dao.consent.ConsentNoticePurposeLinkRepository;
import org.avni.server.dao.consent.ConsentNoticePurposeRepository;
import org.avni.server.dao.consent.ConsentNoticeRecipientRepository;
import org.avni.server.dao.consent.ConsentPersonalDataItemRepository;
import org.avni.server.domain.consent.*;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.LinkContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.PurposeContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.RecipientContract;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Reads a notice version with all its parts, and saves a draft's parts whole. Every read is limited to the user's
 * own organisation, because the access rule still shows an organisation group's other members' rows.
 */
@Service
public class ConsentNoticeTreeService {
    private final ConsentNoticePurposeRepository purposeRepository;
    private final ConsentNoticePurposeLinkRepository linkRepository;
    private final ConsentNoticeRecipientRepository recipientRepository;
    private final ConsentPersonalDataItemRepository dataItemRepository;
    private final ConsentTemplateSetService templateSetService;
    private final ConsentNoticeTreeChecks checks;

    public ConsentNoticeTreeService(ConsentNoticePurposeRepository purposeRepository, ConsentNoticePurposeLinkRepository linkRepository,
                                    ConsentNoticeRecipientRepository recipientRepository, ConsentPersonalDataItemRepository dataItemRepository,
                                    ConsentTemplateSetService templateSetService, ConsentNoticeTreeChecks checks) {
        this.purposeRepository = purposeRepository;
        this.linkRepository = linkRepository;
        this.recipientRepository = recipientRepository;
        this.dataItemRepository = dataItemRepository;
        this.templateSetService = templateSetService;
        this.checks = checks;
    }

    /**
     * The version and its parts, voided ones left out, each list in display order. Own organisation only; no
     * privilege check, as any signed-in user may read a notice.
     */
    @Transactional(readOnly = true)
    public ConsentNoticeTree read(ConsentNoticeVersion version) {
        Long organisationId = organisationId();
        if (!organisationId.equals(version.getOrganisationId()))
            throw new EntityNotFoundException(String.format("Notice version %s not found", version.getUuid()));
        List<ConsentNoticePurpose> purposes = purposeRepository.findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(version, organisationId)
                .stream().filter(purpose -> !purpose.isVoided()).toList();
        Set<String> livePurposeUuids = purposes.stream().map(ConsentNoticePurpose::getUuid).collect(Collectors.toSet());
        Map<String, List<ConsentNoticePurposeLink>> links = new LinkedHashMap<>();
        linkRepository.findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(version, organisationId).stream()
                .filter(link -> !link.isVoided() && livePurposeUuids.contains(link.getPurpose().getUuid()))
                .forEach(link -> links.computeIfAbsent(link.getPurpose().getUuid(), uuid -> new ArrayList<>()).add(link));
        List<ConsentNoticeRecipient> recipients = recipientRepository.findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(version, organisationId)
                .stream().filter(recipient -> !recipient.isVoided()).toList();
        Set<String> itemUuids = purposes.stream().flatMap(purpose -> purpose.getOrgDataItemUuids().stream()).collect(Collectors.toSet());
        Map<String, ConsentPersonalDataItem> items = itemUuids.isEmpty() ? Map.of() :
                dataItemRepository.findAllByOrganisationIdAndUuidIn(organisationId, itemUuids).stream()
                        .collect(Collectors.toMap(ConsentPersonalDataItem::getUuid, Function.identity()));
        return new ConsentNoticeTree(version, purposes, links, recipients, items);
    }

    /**
     * What the same checks as a save would warn about in the stored draft; none for a published version, which no
     * longer changes.
     */
    @Transactional(readOnly = true)
    public List<NoticeSaveResult.NoticeWarning> warnings(ConsentNoticeTree tree) {
        if (tree.version().isPublished()) return List.of();
        return checks.check(toContract(tree), catalogue(tree.version()), organisationId(), Set.of()).warnings();
    }

    public ConsentNoticeCodeCatalogue catalogue(ConsentNoticeVersion version) {
        return templateSetService.catalogue(version.getTemplateSet());
    }

    /**
     * The tree in the shape the page and the bundle send, so a stored draft is checked exactly as a sent one is.
     */
    public static ConsentNoticeTreeContract toContract(ConsentNoticeTree tree) {
        ConsentNoticeVersion version = tree.version();
        List<PurposeContract> purposes = tree.purposes().stream().map(purpose -> new PurposeContract(purpose.getUuid(), purpose.getName(),
                purpose.getCategoryCode(), purpose.getDetail(), purpose.getDataItemCodes(), purpose.getOrgDataItemUuids(), purpose.getTagCodes(),
                tree.linksOf(purpose).stream().map(ConsentNoticeTreeService::toContract).toList(), purpose.getTranslations())).toList();
        List<RecipientContract> recipients = tree.recipients().stream().map(recipient -> new RecipientContract(recipient.getUuid(),
                recipient.getTypeCode(), recipient.getNames(), recipient.getPurposeUuids(), recipient.getTranslations())).toList();
        return new ConsentNoticeTreeContract(version.getVersion(), version.getSubjectType().getUuid(), version.getDomain(), version.getHeadingCode(),
                version.getRetentionCount(), version.getRetentionUnit(), version.getRetentionTrigger(), version.getWithdrawalChannels(),
                version.getWithdrawalEffect(), version.getReplyDays(), purposes, recipients);
    }

    public static LinkContract toContract(ConsentNoticePurposeLink link) {
        return new LinkContract(link.getSubjectType() == null ? null : link.getSubjectType().getUuid(),
                link.getProgram() == null ? null : link.getProgram().getUuid(),
                link.getEncounterType() == null ? null : link.getEncounterType().getUuid());
    }

    private static Long organisationId() {
        return UserContextHolder.getUserContext().getOrganisationId();
    }
}
