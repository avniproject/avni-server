package org.avni.server.web.request.consent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.consent.ConsentPersonalDataItem;

/**
 * One of the organisation's own personal data items, as /web/consentPersonalDataItem answers and takes it, and as
 * the metadata bundle carries it (consentPersonalDataItems.json).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonPropertyOrder({"uuid", "name", "groupCode", "isSensitive", "translations", "voided"})
public record ConsentPersonalDataItemContract(String uuid,
                                              String name,
                                              String groupCode,
                                              @JsonProperty("isSensitive") Boolean isSensitive,
                                              JsonObject translations,
                                              Boolean voided) {
    public static ConsentPersonalDataItemContract fromEntity(ConsentPersonalDataItem item) {
        return new ConsentPersonalDataItemContract(item.getUuid(), item.getName(), item.getGroupCode(), item.isSensitive(),
                item.getTranslations(), item.isVoided());
    }
}
