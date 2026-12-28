package org.avni.server.service.consent;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A notice as it is compared: plain values, no entities. Retention is a count and a unit (MONTHS or YEARS) with a
 * trigger; a null count means no limit is set. Elements are matched by uuid, which a clone keeps.
 */
public record NoticeSnapshot(String templateSetUuid,
                             String domain,
                             String headingCode,
                             Integer retentionCount,
                             String retentionUnit,
                             String retentionTrigger,
                             Set<String> withdrawalChannels,
                             String withdrawalEffect,
                             Integer replyDays,
                             List<PurposeSnapshot> purposes,
                             List<RecipientSnapshot> recipients,
                             Map<String, Object> contact) {
    /**
     * @param printsConditions whether the category's sentence names the purpose's conditions, so that the notice says
     *                         them; null when the version's wording set doesn't tell
     */
    public record PurposeSnapshot(String uuid,
                                  String name,
                                  String categoryCode,
                                  Boolean printsConditions,
                                  String detail,
                                  Set<String> dataItemCodes,
                                  Set<String> orgDataItemUuids,
                                  Set<String> conditionCodes,
                                  Set<String> collectionMethodCodes,
                                  Set<String> internalTagCodes,
                                  Set<String> links,
                                  Map<String, Object> translations) {
    }

    public record RecipientSnapshot(String uuid,
                                    String typeCode,
                                    List<String> names,
                                    Set<String> purposeUuids,
                                    Map<String, Object> translations) {
    }
}
