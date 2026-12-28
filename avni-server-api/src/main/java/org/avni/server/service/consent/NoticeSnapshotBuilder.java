package org.avni.server.service.consent;

import org.avni.server.domain.consent.ConsentNoticePurpose;
import org.avni.server.domain.consent.ConsentNoticePurposeLink;
import org.avni.server.domain.consent.ConsentNoticeRecipient;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.service.consent.NoticeSnapshot.PurposeSnapshot;
import org.avni.server.service.consent.NoticeSnapshot.RecipientSnapshot;
import org.joda.time.DateTime;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.avni.server.service.consent.ConsentNoticeCodeCatalogue.*;

/**
 * Reads a notice version as a {@link NoticeSnapshot} for the change check (avniproject/avni-server#1155), through
 * {@link ConsentNoticeTreeService#read(ConsentNoticeVersion)}: own organisation only, voided parts left out. It also
 * answers the English names the change texts use, from the version's own wording set and the organisation's data
 * items.
 */
@Component
public class NoticeSnapshotBuilder {
    private final ConsentNoticeTreeService treeService;

    public NoticeSnapshotBuilder(ConsentNoticeTreeService treeService) {
        this.treeService = treeService;
    }

    /**
     * @param snapshot the version as compared
     * @param labels   English names by key: dataItems.&lt;CODE&gt;, conditions.&lt;CODE&gt;, collectionMethods.&lt;CODE&gt;,
     *                 internalTags.&lt;CODE&gt; and orgDataItems.&lt;uuid&gt;
     * @param orgDataItemsModified when each organisation data item the version's purposes name was last saved, by
     *                             uuid. The items are edited in place, so this is how an edit after publishing shows.
     */
    public record Read(NoticeSnapshot snapshot, Map<String, String> labels, Map<String, DateTime> orgDataItemsModified) {
    }

    /**
     * @param contact the data protection contact to compare: the live notice's snapshot, or the organisation's
     *                contact as it stands for a draft
     */
    @Transactional(readOnly = true)
    public Read fromVersion(ConsentNoticeVersion version, Map<String, Object> contact) {
        ConsentNoticeTree tree = treeService.read(version);
        ConsentNoticeCodeCatalogue catalogue = treeService.catalogue(version);
        Map<String, String> labels = new HashMap<>();
        List<PurposeSnapshot> purposes = tree.purposes().stream().map(purpose -> {
            putLabels(labels, catalogue, DATA_ITEMS, purpose.getDataItemCodes());
            putLabels(labels, catalogue, CONDITIONS, purpose.getConditionCodes());
            putLabels(labels, catalogue, COLLECTION_METHODS, purpose.getCollectionMethodCodes());
            putLabels(labels, catalogue, INTERNAL_TAGS, purpose.getInternalTagCodes());
            return purposeOf(purpose, tree.linksOf(purpose), catalogue);
        }).toList();
        Map<String, DateTime> modified = new HashMap<>();
        tree.orgDataItemsByUuid().values().forEach(item -> {
            labels.put("orgDataItems." + item.getUuid(), item.getName());
            modified.put(item.getUuid(), item.getLastModifiedDateTime());
        });
        List<RecipientSnapshot> recipients = tree.recipients().stream().map(NoticeSnapshotBuilder::recipientOf).toList();
        NoticeSnapshot snapshot = new NoticeSnapshot(version.getTemplateSet().getUuid(), version.getDomain(), version.getHeadingCode(), version.getRetentionCount(), version.getRetentionUnit(),
                version.getRetentionTrigger(), set(version.getWithdrawalChannels()), version.getWithdrawalEffect(), version.getReplyDays(),
                purposes, recipients, contact);
        return new Read(snapshot, labels, modified);
    }

    private static void putLabels(Map<String, String> labels, ConsentNoticeCodeCatalogue catalogue, String list, List<String> codes) {
        codes.forEach(code -> labels.put(list + "." + code, catalogue.label(list, code)));
    }

    private static PurposeSnapshot purposeOf(ConsentNoticePurpose purpose, List<ConsentNoticePurposeLink> links, ConsentNoticeCodeCatalogue catalogue) {
        Set<String> linkKeys = new LinkedHashSet<>();
        links.forEach(link -> linkKeys.add(ConsentNoticeTreeService.toContract(link).toString()));
        return new PurposeSnapshot(purpose.getUuid(), purpose.getName(), purpose.getCategoryCode(), printsConditions(purpose.getCategoryCode(), catalogue), purpose.getDetail(),
                set(purpose.getDataItemCodes()), set(purpose.getOrgDataItemUuids()), set(purpose.getConditionCodes()),
                set(purpose.getCollectionMethodCodes()), set(purpose.getInternalTagCodes()), linkKeys,
                purpose.getTranslations() == null ? Map.of() : purpose.getTranslations());
    }

    private static Boolean printsConditions(String category, ConsentNoticeCodeCatalogue catalogue) {
        if (!catalogue.has(CATEGORIES, category)) return null;
        return catalogue.englishText(NoticeText.CATEGORY_SENTENCE.key(category)).map(sentence -> sentence.contains("{{conditions}}")).orElse(null);
    }

    private static RecipientSnapshot recipientOf(ConsentNoticeRecipient recipient) {
        String names = recipient.getNames();
        return new RecipientSnapshot(recipient.getUuid(), recipient.getTypeCode(), names == null || names.isBlank() ? List.of() : List.of(names),
                set(recipient.getPurposeUuids()), recipient.getTranslations() == null ? Map.of() : recipient.getTranslations());
    }

    private static Set<String> set(Collection<String> values) {
        return values == null ? Set.of() : new LinkedHashSet<>(values);
    }
}
