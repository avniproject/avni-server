package org.avni.server.service.consent;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.consent.ConsentNoticeVersionRepository;
import org.avni.server.dao.consent.PublishedConsentNoticeRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Locale;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.OperationalTypeCheck;
import org.avni.server.service.OrganisationConfigService;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.util.BadRequestError;
import org.avni.server.util.ObjectMapperSingleton;
import org.joda.time.DateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
    public static final String STALE = "This notice was changed by someone else since you opened it. Reload it and make your change again";
    private static final Pattern LABEL = Pattern.compile("^(\\d{4})\\.(\\d+)\\.(\\d+)$");
    private static final Comparator<int[]> LABEL_ORDER = Comparator.<int[]>comparingInt(label -> label[0])
            .thenComparingInt(label -> label[1]).thenComparingInt(label -> label[2]);

    private final AccessControlService accessControlService;
    private final NoticeCompletenessService completenessService;
    private final OrganisationConfigService organisationConfigService;
    private final NoticeDocumentComposer composer;
    private final List<ConsentNoticeVersionParts> parts;
    private final OperationalTypeCheck operationalTypeCheck;

    public ConsentNoticeVersionService(ConsentNoticeVersionRepository versionRepository,
                                       PublishedConsentNoticeRepository publishedRepository,
                                       SubjectTypeRepository subjectTypeRepository,
                                       ConsentTemplateSetService templateSetService,
                                       AccessControlService accessControlService,
                                       NoticeCompletenessService completenessService,
                                       OrganisationConfigService organisationConfigService,
                                       NoticeDocumentComposer composer,
                                       List<ConsentNoticeVersionParts> parts,
                                       OperationalTypeCheck operationalTypeCheck) {
        this.versionRepository = versionRepository;
        this.publishedRepository = publishedRepository;
        this.subjectTypeRepository = subjectTypeRepository;
        this.templateSetService = templateSetService;
        this.accessControlService = accessControlService;
        this.completenessService = completenessService;
        this.organisationConfigService = organisationConfigService;
        this.composer = composer;
        this.parts = parts == null ? Collections.emptyList() : parts;
        this.operationalTypeCheck = operationalTypeCheck;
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
        SubjectType subjectType = subjectType(subjectTypeUuid);
        // A child organisation sees its parent's subject types; it may start a draft only for one it uses itself
        operationalTypeCheck.subjectType(subjectTypeUuid, organisationId()).ifPresent(problem -> {
            throw new BadRequestError("%s", problem);
        });
        return startDraft(subjectType);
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

    /**
     * A new draft from a published version: its own row, linked to the source, on Avni's latest released wording.
     * Every {@link ConsentNoticeVersionParts} then copies its rows from the source into it.
     */
    @Transactional
    public ConsentNoticeVersion cloneToDraft(String versionUuid) {
        accessControlService.checkPrivilege(PrivilegeType.EditConsentNotice);
        return cloneOf(get(versionUuid));
    }

    /**
     * The only draft avniproject/avni-server#1140's bundle import writes into, so it never holds a published version:
     * the subject type's draft if it has one, else a clone of its live version, else its first draft.
     */
    @Transactional
    public ConsentNoticeVersion draftForBundle(SubjectType subjectType) {
        accessControlService.checkPrivilege(PrivilegeType.EditConsentNotice);
        versionRepository.lockDraftsOf(subjectType.getId());
        ConsentNoticeVersion draft = versionRepository.findByOrganisationIdAndSubjectTypeAndStatus(organisationId(), subjectType, ConsentNoticeVersion.Status.draft);
        if (draft != null) return draft;
        PublishedConsentNotice live = publishedRepository.findByOrganisationIdAndSubjectTypeAndStatus(organisationId(), subjectType, PublishedConsentNotice.Status.live);
        return live == null ? startDraft(subjectType) : cloneOf(live.getConsentNoticeVersion());
    }

    /**
     * Publishes a draft, all or nothing: freezes it, writes its published notice (the text in every complete language,
     * the organisation's contact as it stands, the label) and marks the subject type's previous live notice replaced.
     * The only code that creates a published notice.
     * <p>
     * Write order matters. The previous live notice is replaced and flushed first, or the new live row breaks the
     * one-live rule. The version is marked published last: once stored as published the database refuses any update
     * to it, so nothing may touch it afterwards.
     */
    @Transactional
    public PublishedConsentNotice publish(String versionUuid, String versionLabel, boolean reconsentRequired) {
        return publish(versionUuid, versionLabel, reconsentRequired, null);
    }

    /**
     * As above, refused when {@code expectedVersion} is given and the draft has changed since (avni-webapp#1868's
     * publish dialog sends the version whose changes it showed). Null publishes whatever the draft holds now.
     */
    @Transactional
    public PublishedConsentNotice publish(String versionUuid, String versionLabel, boolean reconsentRequired, Integer expectedVersion) {
        accessControlService.checkPrivilege(PrivilegeType.EditConsentNotice);
        ConsentNoticeVersion draft = versionRepository.findByUuidAndOrganisationIdForUpdate(versionUuid, organisationId());
        if (draft == null) throw new EntityNotFoundException(String.format("Notice version %s not found", versionUuid));
        assertEditable(draft);
        if (expectedVersion != null && expectedVersion != draft.getVersion()) throw new BadRequestError("%s", STALE);
        SubjectType subjectType = draft.getSubjectType();
        String label = checkLabel(versionLabel, subjectType);

        Organisation organisation = UserContextHolder.getUserContext().getOrganisation();
        Object contact = organisationConfigService.getDataProtectionContact(organisation);
        List<String> completeLanguages = completenessService.completeLanguages(draft.getTemplateSet());
        List<String> problems = new ArrayList<>();
        if (completeLanguages.isEmpty()) {
            List<String> missingContactFields = DataProtectionContactValidator.missingRequiredFields(contact);
            problems.add(missingContactFields.isEmpty()
                    ? String.format("Avni's English wording is missing from %s", draft.getTemplateSet().getName())
                    : String.format("The data protection contact is missing: %s", String.join(", ", missingContactFields)));
        }
        parts.forEach(part -> problems.addAll(part.publishProblems(draft)));
        if (!problems.isEmpty())
            throw new BadRequestError("The notice can't be published yet: %s", String.join("; ", problems));

        JsonObject documents = new JsonObject();
        for (String localeName : completeLanguages) {
            documents.put(localeName, composer.compose(draft, label, Locale.valueOf(localeName)).toJson());
        }

        PublishedConsentNotice live = publishedRepository.findByOrganisationIdAndSubjectTypeAndStatus(organisationId(), subjectType, PublishedConsentNotice.Status.live);
        if (live != null) {
            live.supersede();
            publishedRepository.saveAndFlush(live);
        }

        PublishedConsentNotice notice = new PublishedConsentNotice();
        notice.assignUUID();
        notice.setOrganisationId(organisationId());
        notice.setSubjectType(subjectType);
        notice.setConsentNoticeVersion(draft);
        notice.setVersionLabel(label);
        notice.setVersionOrder(draft.getVersionOrder());
        notice.setDocuments(documents);
        notice.setCompleteLanguages(new ArrayList<>(completeLanguages));
        notice.setContactSnapshot(contact == null ? null : ObjectMapperSingleton.getObjectMapper().convertValue(contact, JsonObject.class));
        notice.setReconsentRequired(reconsentRequired);
        notice.setTemplateSet(draft.getTemplateSet());
        notice.setPublishedDateTime(DateTime.now());
        notice = publishedRepository.saveAndFlush(notice);

        draft.markPublished(label);
        draft.setVersion(draft.getVersion() + 1);
        draft.updateAudit();
        versionRepository.saveAndFlush(draft);
        return notice;
    }

    /**
     * The only way to load a version for a write to its parts (avniproject/avni-server#1140, the bundle import). The row is
     * locked for the rest of the caller's transaction, as publish locks it, so an edit waits for a publish in progress
     * and then sees the version published, instead of changing parts the published notice was composed from.
     */
    @Transactional
    public ConsentNoticeVersion lockEditable(String versionUuid) {
        ConsentNoticeVersion version = versionRepository.findByUuidAndOrganisationIdForUpdate(versionUuid, organisationId());
        if (version == null) throw new EntityNotFoundException(String.format("Notice version %s not found", versionUuid));
        assertEditable(version);
        return version;
    }

    public void assertEditable(ConsentNoticeVersion version) {
        if (version.isPublished())
            throw new BadRequestError("Version %s is published and can't be changed. Clone it to make a new draft", version.getVersionLabel());
    }

    /**
     * The label trimmed, in the form year.major.minor, not used before for the subject type and later than every
     * label it has used, comparing each number (2026.10.0 is later than 2026.9.0).
     */
    private String checkLabel(String versionLabel, SubjectType subjectType) {
        String label = versionLabel == null ? "" : versionLabel.trim();
        if (label.isEmpty()) throw new BadRequestError("Enter a version label, such as 2026.1.0");
        int[] parsed = parseLabel(label)
                .orElseThrow(() -> new BadRequestError("Version label %s isn't in the form year.major.minor, such as 2026.1.0", label));
        List<PublishedConsentNotice> earlier = publishedRepository.findAllByOrganisationIdAndSubjectType(organisationId(), subjectType);
        if (earlier.stream().anyMatch(notice -> label.equals(notice.getVersionLabel())))
            throw new BadRequestError("Version %s is already used for %s. Choose another label", label, subjectType.getName());
        earlier.stream()
                .map(PublishedConsentNotice::getVersionLabel)
                .filter(earlierLabel -> parseLabel(earlierLabel).map(e -> LABEL_ORDER.compare(e, parsed) >= 0).orElse(false))
                .max(Comparator.comparing(earlierLabel -> parseLabel(earlierLabel).get(), LABEL_ORDER))
                .ifPresent(latest -> {
                    throw new BadRequestError("Version %s must be later than %s, the latest version of %s", label, latest, subjectType.getName());
                });
        return label;
    }

    private static Optional<int[]> parseLabel(String label) {
        Matcher matcher = label == null ? null : LABEL.matcher(label);
        if (matcher == null || !matcher.matches()) return Optional.empty();
        try {
            return Optional.of(new int[]{Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3))});
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    private ConsentNoticeVersion cloneOf(ConsentNoticeVersion source) {
        if (!source.isPublished())
            throw new BadRequestError("Only a published version can be cloned. Version %d is a draft", source.getVersionOrder());
        refuseSecondDraft(source.getSubjectType());
        ConsentNoticeVersion clone = newDraft(source.getSubjectType(), templateSetService.getLatestReleased(), source);
        parts.forEach(part -> part.copyParts(source, clone));
        return clone;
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
