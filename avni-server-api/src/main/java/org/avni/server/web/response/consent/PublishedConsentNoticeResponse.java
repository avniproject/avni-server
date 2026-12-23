package org.avni.server.web.response.consent;

import org.avni.server.domain.JsonObject;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.joda.time.DateTime;

import java.util.List;

/**
 * A published notice whole, for the Data Entry App: the same fields a phone pulls, with the subject type as a field.
 */
public record PublishedConsentNoticeResponse(String uuid, String subjectTypeUUID, String versionLabel, Integer versionOrder, String status,
                                             boolean reconsentRequired, DateTime publishedDateTime, JsonObject documents,
                                             List<String> completeLanguages, boolean voided) {
    public static PublishedConsentNoticeResponse from(PublishedConsentNotice notice) {
        return new PublishedConsentNoticeResponse(notice.getUuid(), notice.getSubjectType().getUuid(), notice.getVersionLabel(), notice.getVersionOrder(),
                notice.getStatus().name(), notice.isReconsentRequired(), notice.getPublishedDateTime(), notice.getDocuments(),
                notice.getCompleteLanguages(), notice.isVoided());
    }
}
