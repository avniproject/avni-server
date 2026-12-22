package org.avni.server.service.consent;

import org.avni.server.dao.consent.ConsentNoticePurposeRepository;
import org.avni.server.dao.consent.ConsentNoticeVersionRepository;
import org.avni.server.dao.consent.ConsentPersonalDataItemRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.domain.consent.ConsentNoticePurpose;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.ConsentPersonalDataItem;
import org.avni.server.domain.util.EntityUtil;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.OperationalTypeCheck;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.util.BadRequestError;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract;
import org.avni.server.web.request.consent.ConsentPersonalDataItemContract;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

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
    private final ConsentNoticeVersionService versionService;
    private final ConsentNoticeTreeChecks checks;
    private final ConsentTemplateSetService templateSetService;
    private final AccessControlService accessControlService;
    private final OperationalTypeCheck operationalTypeCheck;
    private final ConsentNoticePurposeRepository purposeRepository;
    private static final Logger logger = LoggerFactory.getLogger(ConsentNoticeBundleService.class);

    public ConsentNoticeBundleService(ConsentPersonalDataItemRepository dataItemRepository, ConsentNoticeVersionRepository versionRepository,
                                      ConsentNoticeTreeService treeService, ConsentNoticeVersionService versionService, ConsentNoticeTreeChecks checks,
                                      ConsentTemplateSetService templateSetService, AccessControlService accessControlService,
                                      OperationalTypeCheck operationalTypeCheck, ConsentNoticePurposeRepository purposeRepository) {
        this.dataItemRepository = dataItemRepository;
        this.versionRepository = versionRepository;
        this.treeService = treeService;
        this.versionService = versionService;
        this.checks = checks;
        this.templateSetService = templateSetService;
        this.accessControlService = accessControlService;
        this.operationalTypeCheck = operationalTypeCheck;
        this.purposeRepository = purposeRepository;
    }

    /**
     * Merges the bundle's data items by uuid: a new one is added unless it is voided, a changed one is updated (a void
     * frees its name here too), an unchanged one is not saved.
     */
    @Transactional
    public void saveDataItemsFromBundle(ConsentPersonalDataItemContract[] items) {
        // Every export writes this file, as [] when empty: an ordinary upload needs neither the privilege nor the wording
        if (items == null || items.length == 0) return;
        accessControlService.checkPrivilege(PrivilegeType.EditConsentNotice);
        Long organisationId = organisationId();
        Set<String> groups = null;
        for (ConsentPersonalDataItemContract incoming : items) {
            boolean voided = Boolean.TRUE.equals(incoming.voided());
            ConsentPersonalDataItem item = dataItemRepository.findByUuidAndOrganisationId(incoming.uuid(), organisationId);
            if (item == null && voided) continue;
            if (item != null && item.isVoided() && voided) continue;
            if (groups == null) groups = templateSetService.catalogue(templateSetService.getLatestReleased()).dataItemGroups();
            if (!groups.contains(incoming.groupCode()))
                throw new BadRequestError("Personal data item %s: %s is not a data item group in Avni's wording set", incoming.name(), incoming.groupCode());
            String name = ConsentNoticeTreeChecks.nameBeforeVoiding(incoming.name()).trim();
            boolean isNew = item == null;
            if (isNew) {
                item = new ConsentPersonalDataItem();
                item.setUuid(incoming.uuid());
            }
            boolean changed = isNew;
            if (!voided) {
                if (name.length() > ConsentPersonalDataItemService.MAX_NAME)
                    throw new BadRequestError("Personal data item \"%s…\" (%s) can't be merged: its name is longer than %d characters",
                            name.substring(0, 40), incoming.uuid(), ConsentPersonalDataItemService.MAX_NAME);
                ConsentPersonalDataItem sameName = dataItemRepository.findFirstByOrganisationIdAndNameIgnoreCaseAndIsVoidedFalse(organisationId, name);
                if (sameName != null && !sameName.getUuid().equals(incoming.uuid()))
                    throw new BadRequestError("Personal data item %s (%s) can't be merged: this organisation already has a personal data item named %s",
                            name, incoming.uuid(), sameName.getName());
                changed |= !Objects.equals(item.getName(), name);
                item.setName(name);
            }
            changed |= !Objects.equals(item.getGroupCode(), incoming.groupCode()) || item.isSensitive() != Boolean.TRUE.equals(incoming.isSensitive())
                    || (incoming.translations() != null && !Objects.equals(item.getTranslations(), incoming.translations()))
                    || item.isVoided() != voided;
            if (!changed) continue;
            item.setGroupCode(incoming.groupCode());
            item.setSensitive(Boolean.TRUE.equals(incoming.isSensitive()));
            if (incoming.translations() != null) item.setTranslations(new JsonObject(incoming.translations()));
            item.setVoided(voided);
            item.updateAudit();
            item = dataItemRepository.saveAndFlush(item);
            if (voided) {
                item.setName(EntityUtil.getVoidedName(ConsentNoticeTreeChecks.nameBeforeVoiding(item.getName()), item.getId()));
                dataItemRepository.saveAndFlush(item);
            }
        }
    }

    /**
     * Merges each entry into its subject type's draft here, never a published version: the draft if there is one,
     * else a clone of the live version, else a new draft. Version fields are overwritten; purposes and recipients
     * are matched by uuid, updated or added, and the draft's others are left alone; a merged purpose's links are
     * matched by what they point at. The checks are a web save's, against the draft's own wording set: a code the
     * set doesn't have refuses the file naming it; a retired code merges, with a warning in the server log. A merge
     * that changes nothing writes nothing.
     */
    @Transactional
    public void saveElementsFromBundle(ConsentNoticeTreeContract[] entries) {
        if (entries == null || entries.length == 0) return;
        accessControlService.checkPrivilege(PrivilegeType.EditConsentNotice);
        Long organisationId = organisationId();
        for (ConsentNoticeTreeContract entry : entries) {
            SubjectType subjectType = entry.subjectTypeUuid() == null ? null : operationalTypeCheck.findSubjectType(entry.subjectTypeUuid());
            if (subjectType == null)
                throw new BadRequestError("Subject type %s of consentNoticeElements.json isn't in this organisation", entry.subjectTypeUuid());
            // A child organisation sees its parent's subject types; it may hold a draft only for one it uses itself
            operationalTypeCheck.subjectType(entry.subjectTypeUuid(), organisationId).ifPresent(problem -> {
                throw new BadRequestError("consentNoticeElements.json: %s", problem);
            });
            ConsentNoticeVersion draft = versionService.lockEditable(versionService.draftForBundle(subjectType).getUuid());
            Set<String> draftPurposes = purposeRepository.findAllByConsentNoticeVersionAndOrganisationIdOrderByDisplayOrderAscIdAsc(draft, organisationId)
                    .stream().filter(purpose -> !purpose.isVoided()).map(ConsentNoticePurpose::getUuid).collect(Collectors.toSet());
            NoticeSaveResult result = checks.check(entry, treeService.catalogue(draft), organisationId, draftPurposes);
            if (result.hasProblems())
                throw new BadRequestError("%s", String.format("consentNoticeElements.json can't be merged into the %s notice draft: %s",
                        subjectType.getName(), String.join("; ", result.problemSummaries())));
            result.warnings().forEach(warning -> logger.warn("Consent notice bundle merge into the {} draft: {}", subjectType.getName(), warning.message()));
            if (treeService.write(draft, entry, false)) treeService.markChanged(draft);
        }
    }

    private static Long organisationId() {
        return UserContextHolder.getUserContext().getOrganisationId();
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
