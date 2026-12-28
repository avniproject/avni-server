package org.avni.server.web.request.consent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.avni.server.domain.JsonObject;

import java.util.List;

/**
 * A notice draft's parts as the Consent Notices page sends them (PUT /web/consentNoticeVersion/{uuid}) and as the
 * metadata bundle carries them (consentNoticeElements.json, where subjectTypeUuid says which subject type's draft it
 * merges into). The summary fields the page sends back with it, and its warnings, are ignored.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ConsentNoticeTreeContract(Integer version,
                                        String subjectTypeUuid,
                                        String domain,
                                        String headingCode,
                                        Integer retentionCount,
                                        String retentionUnit,
                                        String retentionTrigger,
                                        List<String> withdrawalChannels,
                                        String withdrawalEffect,
                                        Integer replyDays,
                                        List<PurposeContract> purposes,
                                        List<RecipientContract> recipients) {
    public ConsentNoticeTreeContract {
        withdrawalChannels = withdrawalChannels == null ? List.of() : withdrawalChannels;
        purposes = purposes == null ? List.of() : purposes;
        recipients = recipients == null ? List.of() : recipients;
    }

    /**
     * translations null or absent keeps what is stored: 19.0 has no screen to edit them.
     *
     * @param tagCodes the one list the three code lists replaced. It is read only so a page or bundle that still sends
     *                 codes in it is refused (ConsentNoticeTreeChecks) and its codes aren't lost; it is never written.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PurposeContract(String uuid, String name, String categoryCode, String detail,
                                  List<String> dataItemCodes, List<String> orgDataItemUuids, List<String> conditionCodes,
                                  List<String> collectionMethodCodes, List<String> internalTagCodes,
                                  List<LinkContract> links, JsonObject translations, @JsonInclude(JsonInclude.Include.NON_NULL) Object tagCodes) {
        public PurposeContract {
            dataItemCodes = dataItemCodes == null ? List.of() : dataItemCodes;
            orgDataItemUuids = orgDataItemUuids == null ? List.of() : orgDataItemUuids;
            conditionCodes = conditionCodes == null ? List.of() : conditionCodes;
            collectionMethodCodes = collectionMethodCodes == null ? List.of() : collectionMethodCodes;
            internalTagCodes = internalTagCodes == null ? List.of() : internalTagCodes;
            links = links == null ? List.of() : links;
        }

        public PurposeContract(String uuid, String name, String categoryCode, String detail, List<String> dataItemCodes, List<String> orgDataItemUuids,
                               List<String> conditionCodes, List<String> collectionMethodCodes, List<String> internalTagCodes,
                               List<LinkContract> links, JsonObject translations) {
            this(uuid, name, categoryCode, detail, dataItemCodes, orgDataItemUuids, conditionCodes, collectionMethodCodes, internalTagCodes, links, translations, null);
        }
    }

    /**
     * Exactly one of the three. A link has no uuid of its own here: it is matched by what it points at.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record LinkContract(String subjectTypeUuid, String programUuid, String encounterTypeUuid) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RecipientContract(String uuid, String typeCode, String names, List<String> purposeUuids, JsonObject translations) {
        public RecipientContract {
            purposeUuids = purposeUuids == null ? List.of() : purposeUuids;
        }
    }
}
