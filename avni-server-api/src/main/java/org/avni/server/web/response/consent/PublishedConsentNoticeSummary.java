package org.avni.server.web.response.consent;

import org.avni.server.domain.consent.PublishedConsentNotice;
import org.joda.time.DateTime;

import java.util.List;

/**
 * One published notice in a list, without its text, so the list stays small.
 */
public record PublishedConsentNoticeSummary(String uuid, String versionLabel, String status, List<String> completeLanguages, DateTime publishedDateTime) {
    public static PublishedConsentNoticeSummary from(PublishedConsentNotice notice) {
        return new PublishedConsentNoticeSummary(notice.getUuid(), notice.getVersionLabel(), notice.getStatus().name(), notice.getCompleteLanguages(),
                notice.getPublishedDateTime());
    }
}
