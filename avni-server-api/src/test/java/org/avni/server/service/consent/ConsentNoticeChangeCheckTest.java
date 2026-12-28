package org.avni.server.service.consent;

import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.avni.server.service.consent.NoticeSnapshot.PurposeSnapshot;
import org.avni.server.service.consent.NoticeSnapshot.RecipientSnapshot;

import static org.junit.Assert.*;

public class ConsentNoticeChangeCheckTest {
    private static final Map<String, String> ENGLISH = Map.of(
            "dataItems.FULL_NAME", "Full name",
            "dataItems.FACE_PHOTO", "Photo of your face",
            "conditions.DIABETES", "Diabetes",
            "collectionMethods.HOME_VISITS", "Home visits",
            "internalTags.SURVEY", "Survey");

    private static String label(String key) {
        return ENGLISH.get(key);
    }

    private static PurposeSnapshot purpose(String uuid, String name) {
        return new PurposeSnapshot(uuid, name, "CARE", true, "detail", Set.of("FULL_NAME"), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Map.of());
    }

    private static PurposeSnapshot withItems(PurposeSnapshot p, Set<String> codes, Set<String> orgItems, Set<String> conditions, Set<String> methods, Set<String> internalTags) {
        return new PurposeSnapshot(p.uuid(), p.name(), p.categoryCode(), p.printsConditions(), p.detail(), codes, orgItems, conditions, methods, internalTags, p.links(), p.translations());
    }

    private static RecipientSnapshot recipient(String uuid) {
        return new RecipientSnapshot(uuid, "GOVERNMENT", List.of("Health department"), Set.of("p1"), Map.of());
    }

    private static NoticeSnapshot notice(List<PurposeSnapshot> purposes, List<RecipientSnapshot> recipients) {
        return new NoticeSnapshot("set1", "HEALTH", "BEFORE_WE_REGISTER_YOU", 12, "MONTHS", "AFTER_LAST_SERVICE", Set.of("PHONE"), "STOP_USING", 7,
                purposes, recipients, Map.of("name", "A Person"));
    }

    private static NoticeSnapshot base() {
        return notice(List.of(purpose("p1", "Care")), List.of(recipient("r1")));
    }

    private static NoticeSnapshot with(NoticeSnapshot n, String unit, Integer count, String trigger) {
        return new NoticeSnapshot(n.templateSetUuid(), n.domain(), n.headingCode(), count, unit, trigger, n.withdrawalChannels(), n.withdrawalEffect(),
                n.replyDays(), n.purposes(), n.recipients(), n.contact());
    }

    private static List<NoticeChange> compare(NoticeSnapshot live, NoticeSnapshot draft) {
        return NoticeChangeCheck.compare(live, draft, ConsentNoticeChangeCheckTest::label);
    }

    private static NoticeChange only(List<NoticeChange> changes, String kind, boolean fresh) {
        assertEquals(changes.toString(), 1, changes.size());
        assertEquals(kind, changes.get(0).kind());
        assertEquals(fresh, changes.get(0).needsFreshConsent());
        return changes.get(0);
    }

    @Test
    public void noChangesGivesAnEmptyList() {
        assertTrue(compare(base(), base()).isEmpty());
    }

    @Test
    public void renameIsARename() {
        NoticeSnapshot draft = notice(List.of(purpose("p1", "Health care")), List.of(recipient("r1")));
        NoticeChange change = only(compare(base(), draft), "purposeRenamed", false);
        assertEquals("p1", change.elementUuid());
        assertEquals("Purpose \"Care\" is now called \"Health care\"", change.text());
    }

    @Test
    public void purposeAddedNeedsFreshConsent() {
        NoticeSnapshot draft = notice(List.of(purpose("p1", "Care"), purpose("p2", "Research")), List.of(recipient("r1")));
        NoticeChange change = only(compare(base(), draft), "purposeAdded", true);
        assertEquals("p2", change.elementUuid());
        assertTrue(change.text().contains("Research"));
    }

    @Test
    public void dataItemAddedNeedsFreshConsent() {
        PurposeSnapshot p = withItems(purpose("p1", "Health care"), Set.of("FULL_NAME", "FACE_PHOTO"), Set.of(), Set.of(), Set.of(), Set.of());
        NoticeSnapshot draft = notice(List.of(p), List.of(recipient("r1")));
        NoticeSnapshot live = notice(List.of(purpose("p1", "Health care")), List.of(recipient("r1")));
        NoticeChange change = only(compare(live, draft), "dataItemAdded", true);
        assertEquals("p1", change.elementUuid());
        assertEquals("\"Health care\" now also collects: Photo of your face", change.text());
    }

    @Test
    public void organisationDataItemAddedNeedsFreshConsent() {
        PurposeSnapshot p = withItems(purpose("p1", "Care"), Set.of("FULL_NAME"), Set.of("org-item-1"), Set.of(), Set.of(), Set.of());
        only(compare(base(), notice(List.of(p), List.of(recipient("r1")))), "dataItemAdded", true);
    }

    @Test
    public void aCodeMissingFromTheWordingSetIsShownAsTheCode() {
        PurposeSnapshot p = withItems(purpose("p1", "Care"), Set.of("FULL_NAME", "NEW_CODE"), Set.of(), Set.of(), Set.of(), Set.of());
        NoticeChange change = only(compare(base(), notice(List.of(p), List.of(recipient("r1")))), "dataItemAdded", true);
        assertTrue(change.text().endsWith("NEW_CODE"));
    }

    @Test
    public void conditionAddedNeedsFreshConsent() {
        PurposeSnapshot p = withItems(purpose("p1", "Care"), Set.of("FULL_NAME"), Set.of(), Set.of("DIABETES"), Set.of(), Set.of());
        NoticeChange change = only(compare(base(), notice(List.of(p), List.of(recipient("r1")))), "conditionAdded", true);
        assertEquals("\"Care\" now also covers: Diabetes", change.text());
    }

    @Test
    public void aConditionTheCategorysSentenceDoesNotSayIsListedWithoutAskingPeopleAgain() {
        NoticeSnapshot without = purposeIn("NUTRITION", false);
        NoticeSnapshot with = purposeIn("NUTRITION", false, "DIABETES");

        NoticeChange added = only(compare(without, with), "conditionAdded", false);
        assertEquals("\"Care\" has a new condition or topic, which the notice doesn't show: Diabetes", added.text());
        NoticeChange removed = only(compare(with, without), "conditionRemoved", false);
        assertEquals("\"Care\" no longer has the condition or topic, which the notice didn't show: Diabetes", removed.text());
    }

    @Test
    public void aConditionAddedUnderACategoryTheSetDoesNotHaveNeedsFreshConsent() {
        only(compare(purposeIn("GONE", null), purposeIn("GONE", null, "DIABETES")), "conditionAdded", true);
    }

    /**
     * The condition was there, unsaid; the new category's sentence says it, so the notice does now.
     */
    @Test
    public void aCategoryChangeThatStartsSayingAConditionNeedsFreshConsent() {
        List<NoticeChange> changes = compare(purposeIn("NUTRITION", false, "DIABETES"), purposeIn("SCREENING", true, "DIABETES"));

        assertEquals(changes.toString(), List.of("purposeEdited", "conditionAdded"), changes.stream().map(NoticeChange::kind).toList());
        assertTrue(changes.get(1).needsFreshConsent());
        assertEquals("\"Care\" now also covers: Diabetes", changes.get(1).text());
    }

    @Test
    public void aConditionAddedWithACategoryChangeGoesByTheNewCategorysSentence() {
        List<NoticeChange> toSilent = compare(purposeIn("SCREENING", true), purposeIn("NUTRITION", false, "DIABETES"));
        assertEquals(List.of(false, false), toSilent.stream().map(NoticeChange::needsFreshConsent).toList());
        List<NoticeChange> toSaying = compare(purposeIn("NUTRITION", false), purposeIn("SCREENING", true, "DIABETES"));
        assertEquals(List.of(false, true), toSaying.stream().map(NoticeChange::needsFreshConsent).toList());
        List<NoticeChange> toUnknown = compare(purposeIn("NUTRITION", false, "DIABETES"), purposeIn("GONE", null, "DIABETES"));
        List<NoticeChange> fromUnknown = compare(purposeIn("GONE", null, "DIABETES"), purposeIn("SCREENING", true, "DIABETES"));
        assertEquals(List.of(false, true), fromUnknown.stream().map(NoticeChange::needsFreshConsent).toList());
        assertEquals(List.of(false, true), toUnknown.stream().map(NoticeChange::needsFreshConsent).toList());
    }

    private static NoticeSnapshot purposeIn(String category, Boolean printsConditions, String... conditions) {
        PurposeSnapshot p = new PurposeSnapshot("p1", "Care", category, printsConditions, "detail", Set.of("FULL_NAME"), Set.of(), Set.of(conditions),
                Set.of(), Set.of(), Set.of(), Map.of());
        return notice(List.of(p), List.of(recipient("r1")));
    }

    @Test
    public void collectionMethodAddedNeedsFreshConsent() {
        PurposeSnapshot p = withItems(purpose("p1", "Care"), Set.of("FULL_NAME"), Set.of(), Set.of(), Set.of("HOME_VISITS"), Set.of());
        NoticeChange change = only(compare(base(), notice(List.of(p), List.of(recipient("r1")))), "collectionMethodAdded", true);
        assertEquals("\"Care\" now also uses: Home visits", change.text());
    }

    @Test
    public void internalTagsAreListedWithoutAskingPeopleAgain() {
        PurposeSnapshot tagged = withItems(purpose("p1", "Care"), Set.of("FULL_NAME"), Set.of(), Set.of(), Set.of(), Set.of("SURVEY"));
        NoticeSnapshot with = notice(List.of(tagged), List.of(recipient("r1")));

        NoticeChange added = only(compare(base(), with), "internalTagAdded", false);
        assertEquals("\"Care\" has a new internal tag, which the notice doesn't show: Survey", added.text());
        NoticeChange removed = only(compare(with, base()), "internalTagRemoved", false);
        assertEquals("\"Care\" no longer has the internal tag, which the notice didn't show: Survey", removed.text());
    }

    @Test
    public void recipientAddedNeedsFreshConsent() {
        NoticeSnapshot draft = notice(List.of(purpose("p1", "Care")), List.of(recipient("r1"), recipient("r2")));
        NoticeChange change = only(compare(base(), draft), "recipientAdded", true);
        assertEquals("r2", change.elementUuid());
    }

    @Test
    public void retentionLongerNeedsFreshConsent() {
        only(compare(base(), with(base(), "YEARS", 2, "AFTER_LAST_SERVICE")), "retentionLonger", true);
    }

    @Test
    public void retentionShorterIsWordingOnly() {
        NoticeSnapshot live = with(base(), "YEARS", 2, "AFTER_LAST_SERVICE");
        only(compare(live, with(base(), "MONTHS", 18, "AFTER_LAST_SERVICE")), "retentionShorter", false);
    }

    @Test
    public void sameRetentionInOtherUnitsIsNoChange() {
        assertTrue(compare(base(), with(base(), "YEARS", 1, "AFTER_LAST_SERVICE")).isEmpty());
    }

    @Test
    public void retentionTriggerChangeIsWordingOnly() {
        only(compare(base(), with(base(), "MONTHS", 12, "AFTER_ENROLMENT")), "retentionTriggerChanged", false);
    }

    @Test
    public void newTriggerWithALongerPeriodAlsoNeedsFreshConsent() {
        NoticeSnapshot live = with(base(), "MONTHS", 12, "AFTER_EXIT");
        List<NoticeChange> changes = compare(live, with(base(), "YEARS", 10, "AFTER_REGISTRATION"));
        assertEquals(changes.toString(), List.of("retentionTriggerChanged", "retentionLonger"), changes.stream().map(NoticeChange::kind).toList());
        assertTrue(changes.get(1).needsFreshConsent());
    }

    @Test
    public void newTriggerWithAShorterPeriodIsWordingOnly() {
        NoticeSnapshot live = with(base(), "YEARS", 10, "AFTER_EXIT");
        List<NoticeChange> changes = compare(live, with(base(), "MONTHS", 12, "AFTER_REGISTRATION"));
        assertEquals(changes.toString(), List.of("retentionTriggerChanged", "retentionShorter"), changes.stream().map(NoticeChange::kind).toList());
        assertTrue(changes.stream().noneMatch(NoticeChange::needsFreshConsent));
    }

    @Test
    public void removalsAreWordingOnly() {
        PurposeSnapshot rich = withItems(purpose("p1", "Care"), Set.of("FULL_NAME", "FACE_PHOTO"), Set.of("o1"), Set.of("DIABETES"), Set.of("HOME_VISITS"), Set.of());
        NoticeSnapshot live = notice(List.of(rich, purpose("p2", "Research")), List.of(recipient("r1"), recipient("r2")));
        NoticeSnapshot draft = notice(List.of(purpose("p1", "Care")), List.of(recipient("r1")));
        List<NoticeChange> changes = compare(live, draft);
        assertEquals(List.of("purposeRemoved", "dataItemRemoved", "dataItemRemoved", "conditionRemoved", "collectionMethodRemoved", "recipientRemoved"),
                changes.stream().map(NoticeChange::kind).sorted(java.util.Comparator.comparingInt(
                        k -> List.of("purposeRemoved", "dataItemRemoved", "conditionRemoved", "collectionMethodRemoved", "recipientRemoved").indexOf(k))).toList());
        assertTrue(changes.stream().noneMatch(NoticeChange::needsFreshConsent));
    }

    @Test
    public void translationEditIsWordingOnly() {
        PurposeSnapshot p = new PurposeSnapshot("p1", "Care", "CARE", true, "detail", Set.of("FULL_NAME"), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Map.of("hi_IN.name", "देखभाल"));
        NoticeChange change = only(compare(base(), notice(List.of(p), List.of(recipient("r1")))), "translationChanged", false);
        assertEquals("p1", change.elementUuid());
    }

    @Test
    public void contactChangeIsWordingOnly() {
        NoticeSnapshot b = base();
        NoticeSnapshot draft = new NoticeSnapshot(b.templateSetUuid(), b.domain(), b.headingCode(), 12, "MONTHS", "AFTER_LAST_SERVICE", b.withdrawalChannels(),
                b.withdrawalEffect(), b.replyDays(), b.purposes(), b.recipients(), Map.of("name", "Someone Else"));
        NoticeChange change = only(compare(b, draft), "contactChanged", false);
        assertNull(change.elementUuid());
    }

    @Test
    public void wordingSetChangeIsWordingOnly() {
        NoticeSnapshot b = base();
        NoticeSnapshot draft = new NoticeSnapshot("set2", b.domain(), b.headingCode(), 12, "MONTHS", "AFTER_LAST_SERVICE", b.withdrawalChannels(),
                b.withdrawalEffect(), b.replyDays(), b.purposes(), b.recipients(), b.contact());
        only(compare(b, draft), "wordingSetChanged", false);
    }

    @Test
    public void withdrawalChangeIsWordingOnly() {
        NoticeSnapshot b = base();
        NoticeSnapshot draft = new NoticeSnapshot(b.templateSetUuid(), b.domain(), b.headingCode(), 12, "MONTHS", "AFTER_LAST_SERVICE", Set.of("PHONE", "EMAIL"),
                b.withdrawalEffect(), 14, b.purposes(), b.recipients(), b.contact());
        only(compare(b, draft), "withdrawalChanged", false);
    }

    @Test
    public void domainOrHeadingEditIsWordingOnly() {
        NoticeSnapshot b = base();
        NoticeSnapshot newDomain = new NoticeSnapshot(b.templateSetUuid(), "EDUCATION", b.headingCode(), 12, "MONTHS", "AFTER_LAST_SERVICE",
                b.withdrawalChannels(), b.withdrawalEffect(), b.replyDays(), b.purposes(), b.recipients(), b.contact());
        NoticeChange change = only(compare(b, newDomain), "noticeEdited", false);
        assertNull(change.elementUuid());
        assertEquals("The notice's heading or the kind of work it describes was edited", change.text());
        NoticeSnapshot newHeading = new NoticeSnapshot(b.templateSetUuid(), b.domain(), "BEFORE_WE_ENROL_YOU", 12, "MONTHS", "AFTER_LAST_SERVICE",
                b.withdrawalChannels(), b.withdrawalEffect(), b.replyDays(), b.purposes(), b.recipients(), b.contact());
        only(compare(b, newHeading), "noticeEdited", false);
    }

    @Test
    public void categoryOrDetailEditIsWordingOnly() {
        PurposeSnapshot p = new PurposeSnapshot("p1", "Care", "RESEARCH", true, "new detail", Set.of("FULL_NAME"), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Map.of());
        only(compare(base(), notice(List.of(p), List.of(recipient("r1")))), "purposeEdited", false);
    }

    @Test
    public void recipientEditIsWordingOnly() {
        RecipientSnapshot r = new RecipientSnapshot("r1", "GOVERNMENT", List.of("Health department"), Set.of("p1", "p2"), Map.of());
        only(compare(base(), notice(List.of(purpose("p1", "Care")), List.of(r))), "recipientEdited", false);
    }
}
