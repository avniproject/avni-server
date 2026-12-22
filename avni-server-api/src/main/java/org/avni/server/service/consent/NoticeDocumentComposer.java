package org.avni.server.service.consent;

import org.avni.server.domain.Locale;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Writes a notice version's text in one language, with its withdrawal notice.
 * <p>
 * Placeholder text: this writes one section naming the version and one withdrawal section, nothing more.
 * avniproject/avni-server#1142 replaces the body of {@link #compose(ConsentNoticeVersion, String, Locale)} with the
 * real notice; the signatures, the {@link NoticeDocument} shape and its hash stay.
 */
@Service
public class NoticeDocumentComposer {
    /**
     * The version's text under its own label; a draft has none (a preview).
     */
    public NoticeDocument compose(ConsentNoticeVersion version, Locale locale) {
        return compose(version, version.getVersionLabel(), locale);
    }

    /**
     * The version's text under the given label. Publishing calls this with the label being published, before the
     * version row is marked published: once stored as published the row can't change, so it is written last.
     */
    public NoticeDocument compose(ConsentNoticeVersion version, String versionLabel, Locale locale) {
        String versionLine = versionLabel == null ? "Draft" : "Version " + versionLabel;
        return NoticeDocument.of(
                List.of(new NoticeSection("Consent notice", List.of(versionLine), List.of())),
                List.of(new NoticeSection("Withdrawing consent", List.of(versionLine), List.of())));
    }
}
