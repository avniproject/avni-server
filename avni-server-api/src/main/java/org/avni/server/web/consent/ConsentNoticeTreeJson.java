package org.avni.server.web.consent;

import org.avni.server.domain.consent.ConsentNoticePurpose;
import org.avni.server.domain.consent.ConsentNoticeRecipient;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.service.consent.ConsentNoticeTree;
import org.avni.server.service.consent.ConsentNoticeTreeService;
import org.avni.server.service.consent.NoticeSaveResult;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The parts of a notice version as the Consent Notices page reads them, added after the version's summary.
 */
final class ConsentNoticeTreeJson {
    private ConsentNoticeTreeJson() {
    }

    static void addTo(Map<String, Object> answer, ConsentNoticeTree tree, List<NoticeSaveResult.NoticeWarning> warnings) {
        ConsentNoticeVersion version = tree.version();
        answer.put("domain", version.getDomain());
        answer.put("headingCode", version.getHeadingCode());
        answer.put("retentionCount", version.getRetentionCount());
        answer.put("retentionUnit", version.getRetentionUnit());
        answer.put("retentionTrigger", version.getRetentionTrigger());
        answer.put("withdrawalChannels", version.getWithdrawalChannels());
        answer.put("withdrawalEffect", version.getWithdrawalEffect());
        answer.put("replyDays", version.getReplyDays());
        answer.put("purposes", tree.purposes().stream().map(purpose -> purpose(purpose, tree)).toList());
        answer.put("recipients", tree.recipients().stream().map(ConsentNoticeTreeJson::recipient).toList());
        answer.put("warnings", warnings);
    }

    private static Map<String, Object> purpose(ConsentNoticePurpose purpose, ConsentNoticeTree tree) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("uuid", purpose.getUuid());
        json.put("name", purpose.getName());
        json.put("categoryCode", purpose.getCategoryCode());
        json.put("detail", purpose.getDetail());
        json.put("displayOrder", purpose.getDisplayOrder());
        json.put("dataItemCodes", purpose.getDataItemCodes());
        json.put("orgDataItemUuids", purpose.getOrgDataItemUuids());
        json.put("conditionCodes", purpose.getConditionCodes());
        json.put("collectionMethodCodes", purpose.getCollectionMethodCodes());
        json.put("internalTagCodes", purpose.getInternalTagCodes());
        json.put("links", tree.linksOf(purpose).stream().map(ConsentNoticeTreeService::toContract).toList());
        json.put("translations", purpose.getTranslations());
        return json;
    }

    private static Map<String, Object> recipient(ConsentNoticeRecipient recipient) {
        Map<String, Object> json = new LinkedHashMap<>();
        json.put("uuid", recipient.getUuid());
        json.put("typeCode", recipient.getTypeCode());
        json.put("names", recipient.getNames());
        json.put("purposeUuids", recipient.getPurposeUuids());
        json.put("displayOrder", recipient.getDisplayOrder());
        json.put("translations", recipient.getTranslations());
        return json;
    }
}
