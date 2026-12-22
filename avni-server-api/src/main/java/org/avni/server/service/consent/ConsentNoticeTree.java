package org.avni.server.service.consent;

import org.avni.server.domain.consent.ConsentNoticePurpose;
import org.avni.server.domain.consent.ConsentNoticePurposeLink;
import org.avni.server.domain.consent.ConsentNoticeRecipient;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.ConsentPersonalDataItem;

import java.util.List;
import java.util.Map;

/**
 * A notice version with all its parts, as {@link ConsentNoticeTreeService#read(ConsentNoticeVersion)} reads them: the
 * one way to read a version's parts (the composer, the change check and the routes all use it). Voided purposes,
 * links and recipients are left out; every list is in display order.
 *
 * @param version            the version, with its own fields (domain, heading, retention, withdrawal, reply days)
 * @param purposes           not voided, by display order then id
 * @param linksByPurposeUuid each purpose's form links, not voided, by display order then id
 * @param recipients         not voided, by display order then id
 * @param orgDataItemsByUuid every organisation data item a purpose names, voided ones included
 */
public record ConsentNoticeTree(ConsentNoticeVersion version,
                                List<ConsentNoticePurpose> purposes,
                                Map<String, List<ConsentNoticePurposeLink>> linksByPurposeUuid,
                                List<ConsentNoticeRecipient> recipients,
                                Map<String, ConsentPersonalDataItem> orgDataItemsByUuid) {
    public List<ConsentNoticePurposeLink> linksOf(ConsentNoticePurpose purpose) {
        return linksByPurposeUuid.getOrDefault(purpose.getUuid(), List.of());
    }
}
