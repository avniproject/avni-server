package org.avni.server.service.consent;

import java.util.*;
import java.util.function.Function;

import static org.avni.server.service.consent.ConsentNoticeCodeCatalogue.*;

/**
 * Every piece of an Avni wording set the notice is written from: its key (or one key per code), whether a set must have
 * it, and the blanks that can be filled in it. {@link NoticeWording} reads nothing else and fills nothing else, and
 * {@link NoticeWordingCheck} checks a set for exactly these before it is released, so a released set can always be
 * published from.
 */
public enum NoticeText {
    OPENING("notice.opening", Blanks.NOTICE),
    PURPOSES_HEADING("notice.heading.purposes", Blanks.NONE),
    RECIPIENTS_HEADING("notice.heading.recipients", Blanks.NONE),
    RECIPIENTS_INTRO("notice.recipients.intro", Blanks.NOTICE),
    RETENTION_HEADING("notice.heading.retention", Blanks.NONE),
    WITHDRAWAL_HEADING("notice.heading.withdrawal", Blanks.NONE),
    WITHDRAWAL("notice.withdrawal", Blanks.NOTICE),
    RIGHTS_HEADING("notice.heading.rights", Blanks.NONE),
    RIGHTS("notice.rights", Blanks.NOTICE),
    COMPLAINTS_HEADING("notice.heading.complaints", Blanks.NONE),
    COMPLAINTS("notice.complaints", Blanks.NOTICE),
    CONTACT_HEADING("notice.heading.contact", Blanks.NONE),
    INFORMATION("notice.information", Blanks.PURPOSE),
    CONDITIONS_FALLBACK("notice.conditionsFallback", Blanks.NOTICE),
    /**
     * Only a published notice has a label, so a preview could not fill it anywhere else.
     */
    VERSION("notice.version", Blanks.VERSION),
    /**
     * The words every retention sentence must contain, when the set has them.
     */
    LAW("notice.law", null, false, Blanks.NOTICE),
    JOIN_OR(NoticeTemplateRenderer.JOIN_OR, Blanks.JOIN),
    JOIN_AND(NoticeTemplateRenderer.JOIN_AND, Blanks.JOIN),
    SEPARATOR(NoticeTemplateRenderer.SEPARATOR, Blanks.NONE),
    WITHDRAWAL_NOTICE_HEADING("withdrawalNotice.heading", Blanks.NONE),
    WITHDRAWAL_NOTICE_STOPS("withdrawalNotice.stops", Blanks.NOTICE),
    WITHDRAWAL_NOTICE_NOT_AFFECTED("withdrawalNotice.notAffected", Blanks.NOTICE),
    WITHDRAWAL_NOTICE_CONSENT_AGAIN("withdrawalNotice.consentAgain", Blanks.NOTICE),
    WITHDRAWAL_NOTICE_COMPLAINTS("withdrawalNotice.complaints", Blanks.NOTICE),

    HEADING_LABEL(HEADING, set -> set.headings(), Blanks.NONE),
    CATEGORY_SENTENCE("categorySentence", set -> set.codesOf(CATEGORIES), Blanks.CATEGORY),
    CONDITION(CONDITIONS, set -> set.codesOf(CONDITIONS), Blanks.NONE),
    COLLECTION_METHOD_SENTENCE("collectionMethodSentence", set -> set.codesOf(COLLECTION_METHODS), Blanks.PURPOSE),
    DATA_ITEM(DATA_ITEMS, set -> set.codesOf(DATA_ITEMS), Blanks.NONE),
    RECIPIENT_SENTENCE("recipientSentence", set -> set.codesOf(RECIPIENT_TYPES), Blanks.RECIPIENT),
    RETENTION_SENTENCE("retentionSentence", set -> set.codesOf(RETENTION_TRIGGERS).stream()
            .flatMap(trigger -> set.codesOf(RETENTION_UNITS).stream().map(unit -> trigger + "." + unit)).toList(), Blanks.NOTICE),
    WITHDRAWAL_CHANNEL_PHRASE("withdrawalChannelPhrase", set -> set.codesOf(WITHDRAWAL_CHANNELS), Blanks.CHANNEL),
    /**
     * The effect as it reads inside a sentence. Without one, its label is used.
     */
    WITHDRAWAL_EFFECT_PHRASE("withdrawalEffectPhrase", set -> set.codesOf(WITHDRAWAL_EFFECTS), false, Blanks.EFFECT),
    WITHDRAWAL_EFFECT_LABEL(WITHDRAWAL_EFFECTS, set -> set.codesOf(WITHDRAWAL_EFFECTS), Blanks.EFFECT);

    private final String key;
    private final Function<ConsentNoticeCodeCatalogue, Collection<String>> codes;
    private final boolean required;
    private final Set<String> blanks;

    NoticeText(String key, Set<String> blanks) {
        this(key, null, true, blanks);
    }

    NoticeText(String prefix, Function<ConsentNoticeCodeCatalogue, Collection<String>> codes, Set<String> blanks) {
        this(prefix, codes, true, blanks);
    }

    NoticeText(String key, Function<ConsentNoticeCodeCatalogue, Collection<String>> codes, boolean required, Set<String> blanks) {
        this.key = key;
        this.codes = codes;
        this.required = required;
        this.blanks = blanks;
    }

    /**
     * The key, with the code's parts after it for a text that has one per code: {@code categorySentence.SCREENING},
     * {@code retentionSentence.LAST_VISIT.YEARS}.
     */
    public String key(String... codeParts) {
        return codeParts.length == 0 ? key : key + "." + String.join(".", codeParts);
    }

    /**
     * Every key of this text in a set: one, or one for each code in the set, retired codes included, since a notice
     * already using one can still be published again.
     */
    public List<String> keys(ConsentNoticeCodeCatalogue set) {
        return codes == null ? List.of(key) : codes.apply(set).stream().map(this::key).toList();
    }

    public boolean isRequired() {
        return required;
    }

    /**
     * The blanks that can be filled in this text.
     */
    public Set<String> blanks() {
        return blanks;
    }

    private static class Blanks {
        static final Set<String> NONE = Set.of();
        static final Set<String> CHANNEL = Set.of("org", "staff", "retentionPeriod", "replyDays");
        static final Set<String> EFFECT = plus(CHANNEL, "channels");
        static final Set<String> NOTICE = plus(EFFECT, "effect");
        static final Set<String> VERSION = plus(NOTICE, "label");
        static final Set<String> PURPOSE = plus(NOTICE, "forms", "dataItems");
        static final Set<String> CATEGORY = plus(PURPOSE, "conditions");
        static final Set<String> RECIPIENT = plus(NOTICE, "recipientNames", "recipientPurposes");
        static final Set<String> JOIN = Set.of("first", "last");

        private static Set<String> plus(Set<String> blanks, String... more) {
            Set<String> all = new TreeSet<>(blanks);
            all.addAll(List.of(more));
            return Collections.unmodifiableSet(all);
        }
    }
}
