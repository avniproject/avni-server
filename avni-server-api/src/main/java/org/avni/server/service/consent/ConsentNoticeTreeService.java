package org.avni.server.service.consent;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.dao.consent.ConsentNoticePurposeLinkRepository;
import org.avni.server.dao.consent.ConsentNoticePurposeRepository;
import org.avni.server.dao.consent.ConsentNoticeRecipientRepository;
import org.avni.server.dao.consent.ConsentNoticeVersionRepository;
import org.avni.server.dao.consent.ConsentPersonalDataItemRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.domain.consent.*;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.OperationalTypeCheck;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.util.BadRequestError;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.LinkContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.PurposeContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.RecipientContract;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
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
    // Lazy: ConsentNoticeVersionService calls this service's parts hook (ConsentNoticeElementParts) in turn
    private final ConsentNoticeVersionService versionService;
    private final ConsentNoticeVersionRepository versionRepository;
    private final AccessControlService accessControlService;
    private final OperationalTypeCheck operationalTypeCheck;

    public static final String STALE = ConsentNoticeVersionService.STALE;

    /**
     * A saved draft, read back, with what its checks warned about.
     */
    public record SavedTree(ConsentNoticeTree tree, List<NoticeSaveResult.NoticeWarning> warnings) {
    }

    public ConsentNoticeTreeService(ConsentNoticePurposeRepository purposeRepository, ConsentNoticePurposeLinkRepository linkRepository,
                                    ConsentNoticeRecipientRepository recipientRepository, ConsentPersonalDataItemRepository dataItemRepository,
                                    ConsentTemplateSetService templateSetService, ConsentNoticeTreeChecks checks,
                                    @Lazy ConsentNoticeVersionService versionService, ConsentNoticeVersionRepository versionRepository,
                                    AccessControlService accessControlService, OperationalTypeCheck operationalTypeCheck) {
        this.versionService = versionService;
        this.versionRepository = versionRepository;
        this.accessControlService = accessControlService;
        this.operationalTypeCheck = operationalTypeCheck;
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
        return read(version, organisationId());
    }

    /**
     * As {@link #read(ConsentNoticeVersion)}, for the given organisation, such as the one a bundle is made for.
     */
    @Transactional(readOnly = true)
    public ConsentNoticeTree read(ConsentNoticeVersion version, Long organisationId) {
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
     * Saves a draft's parts whole, in one transaction: every check runs first, and any problem refuses the save with
     * all of them, item by item, with nothing written. Purposes and recipients are matched by uuid (updated, added, or
     * voided when not sent; a voided one sent again comes back); a purpose's links by what they point at. Elements
     * sent without translations keep theirs. The version row's version goes up by one when anything was written, so a
     * save that changes nothing leaves another open editor's copy current.
     */
    @Transactional
    public SavedTree save(String versionUuid, ConsentNoticeTreeContract contract) {
        accessControlService.checkPrivilege(PrivilegeType.EditConsentNotice);
        ConsentNoticeVersion version = versionService.lockEditable(versionUuid);
        if (contract.version() == null || contract.version() != version.getVersion()) throw new BadRequestError("%s", STALE);
        NoticeSaveResult result = checks.check(contract, catalogue(version), organisationId(), Set.of());
        if (result.hasProblems()) throw new NoticeSaveRefused(result);
        if (write(version, contract, true)) markChanged(version);
        return new SavedTree(read(version), result.warnings());
    }

    /**
     * Writes the contract's parts into a draft already checked and locked. With {@code removeMissing}, a purpose or
     * recipient the contract doesn't name is voided (a whole-draft save); without, it is kept and placed after the
     * contract's own, in its old order, so every live part has its own display order (a bundle merge).
     *
     * @return whether anything changed
     */
    public boolean write(ConsentNoticeVersion version, ConsentNoticeTreeContract contract, boolean removeMissing) {
        boolean changed = writeVersionFields(version, contract);
        Long organisationId = organisationId();

        Map<String, ConsentNoticePurpose> purposes = new LinkedHashMap<>();
        purposeRepository.findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(version, organisationId)
                .forEach(purpose -> purposes.put(purpose.getUuid(), purpose));
        Map<Long, List<ConsentNoticePurposeLink>> linksByPurposeId = new HashMap<>();
        linkRepository.findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(version, organisationId)
                .forEach(link -> linksByPurposeId.computeIfAbsent(link.getPurpose().getId(), id -> new ArrayList<>()).add(link));
        Set<String> sent = new HashSet<>();
        int order = 0;
        for (PurposeContract sentPurpose : contract.purposes()) {
            sent.add(sentPurpose.uuid());
            ConsentNoticePurpose purpose = purposes.get(sentPurpose.uuid());
            boolean isNew = purpose == null;
            if (isNew) {
                purpose = new ConsentNoticePurpose();
                purpose.setUuid(sentPurpose.uuid());
                purpose.setConsentNoticeVersion(version);
            }
            boolean purposeChanged = isNew;
            purposeChanged |= set(purpose::getName, purpose::setName, sentPurpose.name());
            purposeChanged |= set(purpose::getCategoryCode, purpose::setCategoryCode, sentPurpose.categoryCode());
            purposeChanged |= set(purpose::getDetail, purpose::setDetail, sentPurpose.detail());
            purposeChanged |= set(purpose::getDisplayOrder, purpose::setDisplayOrder, order++);
            purposeChanged |= set(purpose::getDataItemCodes, purpose::setDataItemCodes, sentPurpose.dataItemCodes());
            purposeChanged |= set(purpose::getOrgDataItemUuids, purpose::setOrgDataItemUuids, sentPurpose.orgDataItemUuids());
            purposeChanged |= set(purpose::getConditionCodes, purpose::setConditionCodes, sentPurpose.conditionCodes());
            purposeChanged |= set(purpose::getCollectionMethodCodes, purpose::setCollectionMethodCodes, sentPurpose.collectionMethodCodes());
            purposeChanged |= set(purpose::getInternalTagCodes, purpose::setInternalTagCodes, sentPurpose.internalTagCodes());
            if (sentPurpose.translations() != null)
                purposeChanged |= set(purpose::getTranslations, purpose::setTranslations, new JsonObject(sentPurpose.translations()));
            purposeChanged |= set(purpose::isVoided, purpose::setVoided, false);
            if (purposeChanged) {
                purpose.updateAudit();
                purpose = purposeRepository.save(purpose);
                changed = true;
            }
            changed |= writeLinks(version, purpose, sentPurpose.links(), isNew ? List.of() : linksByPurposeId.getOrDefault(purpose.getId(), List.of()));
        }
        for (ConsentNoticePurpose purpose : purposes.values()) {
            if (sent.contains(purpose.getUuid()) || purpose.isVoided()) continue;
            // A whole-draft save voids what wasn't sent; a merge keeps it, after the merged ones, so no two share a place
            boolean purposeChanged = removeMissing ? set(purpose::isVoided, purpose::setVoided, true)
                    : set(purpose::getDisplayOrder, purpose::setDisplayOrder, order++);
            if (purposeChanged) {
                purpose.updateAudit();
                purposeRepository.save(purpose);
                changed = true;
            }
        }

        Map<String, ConsentNoticeRecipient> recipients = new LinkedHashMap<>();
        recipientRepository.findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(version, organisationId)
                .forEach(recipient -> recipients.put(recipient.getUuid(), recipient));
        sent.clear();
        order = 0;
        for (RecipientContract sentRecipient : contract.recipients()) {
            sent.add(sentRecipient.uuid());
            ConsentNoticeRecipient recipient = recipients.get(sentRecipient.uuid());
            boolean recipientChanged = recipient == null;
            if (recipient == null) {
                recipient = new ConsentNoticeRecipient();
                recipient.setUuid(sentRecipient.uuid());
                recipient.setConsentNoticeVersion(version);
            }
            recipientChanged |= set(recipient::getTypeCode, recipient::setTypeCode, sentRecipient.typeCode());
            recipientChanged |= set(recipient::getNames, recipient::setNames, sentRecipient.names());
            recipientChanged |= set(recipient::getPurposeUuids, recipient::setPurposeUuids, sentRecipient.purposeUuids());
            recipientChanged |= set(recipient::getDisplayOrder, recipient::setDisplayOrder, order++);
            if (sentRecipient.translations() != null)
                recipientChanged |= set(recipient::getTranslations, recipient::setTranslations, new JsonObject(sentRecipient.translations()));
            recipientChanged |= set(recipient::isVoided, recipient::setVoided, false);
            if (recipientChanged) {
                recipient.updateAudit();
                recipientRepository.save(recipient);
                changed = true;
            }
        }
        for (ConsentNoticeRecipient recipient : recipients.values()) {
            if (sent.contains(recipient.getUuid()) || recipient.isVoided()) continue;
            boolean recipientChanged = removeMissing ? set(recipient::isVoided, recipient::setVoided, true)
                    : set(recipient::getDisplayOrder, recipient::setDisplayOrder, order++);
            if (recipientChanged) {
                recipient.updateAudit();
                recipientRepository.save(recipient);
                changed = true;
            }
        }
        return changed;
    }

    /**
     * A purpose's links matched by what they point at: kept (and reordered), added, or voided when not sent.
     */
    private boolean writeLinks(ConsentNoticeVersion version, ConsentNoticePurpose purpose, List<LinkContract> sentLinks, List<ConsentNoticePurposeLink> existing) {
        boolean changed = false;
        Map<LinkContract, ConsentNoticePurposeLink> byTarget = new HashMap<>();
        existing.forEach(link -> byTarget.putIfAbsent(toContract(link), link));
        Set<LinkContract> sent = new HashSet<>();
        int order = 0;
        for (LinkContract sentLink : sentLinks) {
            if (!sent.add(sentLink)) continue;
            ConsentNoticePurposeLink link = byTarget.get(sentLink);
            boolean linkChanged = link == null;
            if (link == null) {
                link = new ConsentNoticePurposeLink();
                link.assignUUID();
                link.setConsentNoticeVersion(version);
                link.setPurpose(purpose);
                if (sentLink.subjectTypeUuid() != null) link.setSubjectType(operationalTypeCheck.findSubjectType(sentLink.subjectTypeUuid()));
                if (sentLink.programUuid() != null) link.setProgram(operationalTypeCheck.findProgram(sentLink.programUuid()));
                if (sentLink.encounterTypeUuid() != null) link.setEncounterType(operationalTypeCheck.findEncounterType(sentLink.encounterTypeUuid()));
            }
            linkChanged |= set(link::getDisplayOrder, link::setDisplayOrder, order++);
            linkChanged |= set(link::isVoided, link::setVoided, false);
            if (linkChanged) {
                link.updateAudit();
                linkRepository.save(link);
                changed = true;
            }
        }
        for (Map.Entry<LinkContract, ConsentNoticePurposeLink> entry : byTarget.entrySet()) {
            ConsentNoticePurposeLink link = entry.getValue();
            if (!sent.contains(entry.getKey()) && !link.isVoided()) {
                link.setVoided(true);
                link.updateAudit();
                linkRepository.save(link);
                changed = true;
            }
        }
        return changed;
    }

    private static boolean writeVersionFields(ConsentNoticeVersion version, ConsentNoticeTreeContract contract) {
        boolean changed = set(version::getDomain, version::setDomain, contract.domain());
        changed |= set(version::getHeadingCode, version::setHeadingCode, contract.headingCode());
        changed |= set(version::getRetentionCount, version::setRetentionCount, contract.retentionCount());
        changed |= set(version::getRetentionUnit, version::setRetentionUnit, contract.retentionUnit());
        changed |= set(version::getRetentionTrigger, version::setRetentionTrigger, contract.retentionTrigger());
        changed |= set(version::getWithdrawalChannels, version::setWithdrawalChannels, contract.withdrawalChannels());
        changed |= set(version::getWithdrawalEffect, version::setWithdrawalEffect, contract.withdrawalEffect());
        changed |= set(version::getReplyDays, version::setReplyDays, contract.replyDays());
        return changed;
    }

    /**
     * The version row records that its parts changed: its version goes up by one, so a copy opened before is stale.
     */
    public void markChanged(ConsentNoticeVersion version) {
        version.setVersion(version.getVersion() + 1);
        version.updateAudit();
        versionRepository.save(version);
    }

    private static <T> boolean set(Supplier<T> getter, Consumer<T> setter, T value) {
        if (Objects.equals(getter.get(), value)) return false;
        setter.accept(value);
        return true;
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
                purpose.getCategoryCode(), purpose.getDetail(), purpose.getDataItemCodes(), purpose.getOrgDataItemUuids(), purpose.getConditionCodes(),
                purpose.getCollectionMethodCodes(), purpose.getInternalTagCodes(),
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
