package org.avni.server.service.consent;

import org.avni.server.dao.consent.PublishedConsentNoticeRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.OrganisationConfigService;
import org.avni.server.util.BadRequestError;
import org.avni.server.util.ObjectMapperSingleton;
import org.joda.time.DateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * What changed in a draft since its subject type's live notice, with the label and the consent-again choice to
 * suggest, for avni-webapp#1868's publish dialog (avniproject/avni-server#1155). Worked out on each request; nothing is
 * stored. Reads need only a signed-in user, and every read is limited to the user's own organisation.
 */
@Service
public class NoticeChangeListService {
    public static final String NOT_A_DRAFT = "Only a draft has changes to check";

    private final ConsentNoticeVersionService versionService;
    private final PublishedConsentNoticeRepository publishedRepository;
    private final NoticeSnapshotBuilder snapshotBuilder;
    private final OrganisationConfigService organisationConfigService;

    public NoticeChangeListService(ConsentNoticeVersionService versionService, PublishedConsentNoticeRepository publishedRepository,
                                   NoticeSnapshotBuilder snapshotBuilder, OrganisationConfigService organisationConfigService) {
        this.versionService = versionService;
        this.publishedRepository = publishedRepository;
        this.snapshotBuilder = snapshotBuilder;
        this.organisationConfigService = organisationConfigService;
    }

    /**
     * @param liveVersionUuid  the live notice's version, or null when the subject type has none yet
     * @param liveVersionLabel its label, or null
     * @param changes          item by item; empty when there is no live notice
     */
    public record ChangeList(String liveVersionUuid, String liveVersionLabel, List<NoticeChange> changes,
                             String suggestedLabel, boolean suggestedReconsent) {
    }

    @Transactional(readOnly = true)
    public ChangeList changes(String draftUuid) {
        ConsentNoticeVersion draft = versionService.get(draftUuid);
        if (draft.isPublished()) throw new BadRequestError("%s", NOT_A_DRAFT);
        Long organisationId = UserContextHolder.getUserContext().getOrganisationId();
        List<PublishedConsentNotice> published = publishedRepository.findAllByOrganisationIdAndSubjectType(organisationId, draft.getSubjectType());
        PublishedConsentNotice live = published.stream().filter(notice -> notice.getStatus() == PublishedConsentNotice.Status.live).findFirst().orElse(null);
        List<String> usedLabels = published.stream().map(PublishedConsentNotice::getVersionLabel).toList();
        int year = LocalDate.now().getYear();
        if (live == null) {
            NoticeLabelSuggester.Suggestion suggestion = NoticeLabelSuggester.suggest(usedLabels, null, true, year);
            return new ChangeList(null, null, List.of(), suggestion.label(), suggestion.reconsent());
        }

        NoticeSnapshotBuilder.Read was = snapshotBuilder.fromVersion(live.getConsentNoticeVersion(), live.getContactSnapshot());
        NoticeSnapshotBuilder.Read now = snapshotBuilder.fromVersion(draft, currentContact());
        // The draft's wording names what it has; the live version's names what the draft dropped
        Map<String, String> labels = new HashMap<>(was.labels());
        labels.putAll(now.labels());
        List<NoticeChange> changes = new ArrayList<>(NoticeChangeCheck.compare(was.snapshot(), now.snapshot(), labels::get));
        changes.addAll(NoticeChangeCheck.dataItemsEditedSince(was.snapshot(), now.snapshot(),
                editedSince(now.orgDataItemsModified(), live.getPublishedDateTime()), labels::get));
        boolean anyFreshConsent = changes.stream().anyMatch(NoticeChange::needsFreshConsent);
        NoticeLabelSuggester.Suggestion suggestion = NoticeLabelSuggester.suggest(usedLabels, live.getVersionLabel(), anyFreshConsent, year);
        return new ChangeList(live.getConsentNoticeVersion().getUuid(), live.getVersionLabel(), changes, suggestion.label(), suggestion.reconsent());
    }

    /**
     * Items saved at or after the moment of publishing, or all of them when that moment is unknown: doubt resolves
     * toward asking people again.
     */
    private static Set<String> editedSince(Map<String, DateTime> modified, DateTime publishedAt) {
        return modified.entrySet().stream()
                .filter(entry -> publishedAt == null || entry.getValue() == null || !entry.getValue().isBefore(publishedAt))
                .map(Map.Entry::getKey).collect(Collectors.toSet());
    }

    /**
     * The organisation's contact in the form publish stores it, so an unchanged contact compares equal.
     */
    private JsonObject currentContact() {
        Object contact = organisationConfigService.getDataProtectionContact(UserContextHolder.getUserContext().getOrganisation());
        return contact == null ? null : ObjectMapperSingleton.getObjectMapper().convertValue(contact, JsonObject.class);
    }
}
