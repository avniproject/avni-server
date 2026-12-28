package org.avni.server.service.consent;

import org.avni.server.service.consent.NoticeSnapshot.PurposeSnapshot;
import org.avni.server.service.consent.NoticeSnapshot.RecipientSnapshot;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What changed between the live notice and a draft, item by item. Purposes and recipients are matched by uuid, so a
 * rename is one change and not a removal plus an addition. Seven kinds need people to consent again: a purpose added, a
 * data item added (Avni's or the organisation's), an organisation data item edited after the live notice was published,
 * a condition the notice newly says, a collection method added, a recipient added, and a longer retention. Everything
 * else is wording only. An internal tag is listed too, but it never reaches the notice, so its text says so and it asks for nothing.
 *
 * The label function maps keys such as "dataItems.FULL_NAME", "orgDataItems.&lt;uuid&gt;", "conditions.DIABETES" to English;
 * a null answer shows the code itself.
 */
public final class NoticeChangeCheck {
    private static final int MONTHS_PER_YEAR = 12;

    private NoticeChangeCheck() {
    }

    public static List<NoticeChange> compare(NoticeSnapshot live, NoticeSnapshot draft, Function<String, String> label) {
        List<NoticeChange> changes = new ArrayList<>();
        if (!Objects.equals(live.domain(), draft.domain()) || !Objects.equals(live.headingCode(), draft.headingCode())) {
            changes.add(new NoticeChange("noticeEdited", null, false, "The notice's heading or the kind of work it describes was edited"));
        }
        comparePurposes(live, draft, label, changes);
        compareRecipients(live, draft, changes);
        compareRetention(live, draft, changes);
        if (!Objects.equals(live.withdrawalChannels(), draft.withdrawalChannels())
                || !Objects.equals(live.withdrawalEffect(), draft.withdrawalEffect())
                || !Objects.equals(live.replyDays(), draft.replyDays())) {
            changes.add(new NoticeChange("withdrawalChanged", null, false, "How people withdraw consent has changed"));
        }
        if (!Objects.equals(live.contact(), draft.contact())) {
            changes.add(new NoticeChange("contactChanged", null, false, "The data protection contact has changed"));
        }
        if (!Objects.equals(live.templateSetUuid(), draft.templateSetUuid())) {
            changes.add(new NoticeChange("wordingSetChanged", null, false, "The notice now uses a newer set of Avni's wording"));
        }
        return changes;
    }

    /**
     * The organisation's data items are edited in place, so both versions read an item's current name, group and
     * translations, and comparing them shows nothing. Each item the draft and the live notice both use, and that was
     * saved after the live notice was published, is listed as changed and asks people again: the snapshot can't tell
     * what the edit was.
     *
     * @param editedSinceLive the uuids of the organisation data items saved after the live notice was published
     */
    public static List<NoticeChange> dataItemsEditedSince(NoticeSnapshot live, NoticeSnapshot draft, Set<String> editedSinceLive,
                                                          Function<String, String> label) {
        Set<String> shared = new TreeSet<>(orgDataItems(draft));
        shared.retainAll(orgDataItems(live));
        shared.retainAll(editedSinceLive);
        return shared.stream().map(uuid -> new NoticeChange("dataItemChanged", uuid, true,
                String.format("Data item \"%s\" was edited", shown(label, "orgDataItems.", uuid)))).toList();
    }

    private static Set<String> orgDataItems(NoticeSnapshot notice) {
        return notice.purposes().stream().flatMap(purpose -> purpose.orgDataItemUuids().stream()).collect(Collectors.toSet());
    }

    private static void comparePurposes(NoticeSnapshot live, NoticeSnapshot draft, Function<String, String> label, List<NoticeChange> changes) {
        Map<String, PurposeSnapshot> before = byUuid(live.purposes(), PurposeSnapshot::uuid);
        Map<String, PurposeSnapshot> after = byUuid(draft.purposes(), PurposeSnapshot::uuid);
        after.forEach((uuid, now) -> {
            PurposeSnapshot was = before.get(uuid);
            if (was == null) {
                changes.add(new NoticeChange("purposeAdded", uuid, true, String.format("New purpose: \"%s\"", now.name())));
                return;
            }
            if (!Objects.equals(was.name(), now.name())) {
                changes.add(new NoticeChange("purposeRenamed", uuid, false,
                        String.format("Purpose \"%s\" is now called \"%s\"", was.name(), now.name())));
            }
            if (!Objects.equals(was.categoryCode(), now.categoryCode()) || !Objects.equals(was.detail(), now.detail())
                    || !Objects.equals(was.links(), now.links())) {
                changes.add(new NoticeChange("purposeEdited", uuid, false, String.format("Purpose \"%s\" was edited", now.name())));
            }
            compareItems(uuid, now.name(), was.dataItemCodes(), now.dataItemCodes(), "dataItems.", "dataItemAdded", "dataItemRemoved",
                    "\"%s\" now also collects: %s", "\"%s\" no longer collects: %s", label, changes);
            compareItems(uuid, now.name(), was.orgDataItemUuids(), now.orgDataItemUuids(), "orgDataItems.", "dataItemAdded", "dataItemRemoved",
                    "\"%s\" now also collects: %s", "\"%s\" no longer collects: %s", label, changes);
            compareConditions(uuid, was, now, label, changes);
            compareItems(uuid, now.name(), was.collectionMethodCodes(), now.collectionMethodCodes(), "collectionMethods.",
                    "collectionMethodAdded", "collectionMethodRemoved",
                    "\"%s\" now also uses: %s", "\"%s\" no longer uses: %s", label, changes);
            compareItems(uuid, now.name(), was.internalTagCodes(), now.internalTagCodes(), "internalTags.", false,
                    "internalTagAdded", "internalTagRemoved",
                    "\"%s\" has a new internal tag, which the notice doesn't show: %s",
                    "\"%s\" no longer has the internal tag, which the notice didn't show: %s", label, changes);
            if (!Objects.equals(was.translations(), now.translations())) {
                changes.add(new NoticeChange("translationChanged", uuid, false,
                        String.format("The translations of purpose \"%s\" were edited", now.name())));
            }
        });
        before.forEach((uuid, was) -> {
            if (!after.containsKey(uuid)) {
                changes.add(new NoticeChange("purposeRemoved", uuid, false, String.format("Purpose \"%s\" was removed", was.name())));
            }
        });
    }

    /**
     * A condition reaches the notice only through the category's sentence. One the notice newly says needs people to
     * consent again, whether it was added or a new category's sentence now says it; one it doesn't say is only listed.
     * When the wording set doesn't tell, it is taken as said: doubt resolves toward asking people again.
     */
    private static void compareConditions(String uuid, PurposeSnapshot was, PurposeSnapshot now, Function<String, String> label, List<NoticeChange> changes) {
        boolean saidBefore = !Boolean.FALSE.equals(was.printsConditions());
        boolean saidNow = !Boolean.FALSE.equals(now.printsConditions());
        boolean maybeUnsaidBefore = !saidBefore || (was.printsConditions() == null && !Objects.equals(was.categoryCode(), now.categoryCode()));
        Set<String> before = saidNow && maybeUnsaidBefore ? Set.of() : was.conditionCodes();
        for (String code : sorted(minus(now.conditionCodes(), before))) {
            changes.add(new NoticeChange("conditionAdded", uuid, saidNow, String.format(saidNow ? "\"%s\" now also covers: %s"
                    : "\"%s\" has a new condition or topic, which the notice doesn't show: %s", now.name(), shown(label, "conditions.", code))));
        }
        for (String code : sorted(minus(was.conditionCodes(), now.conditionCodes()))) {
            changes.add(new NoticeChange("conditionRemoved", uuid, false, String.format(saidBefore ? "\"%s\" no longer covers: %s"
                    : "\"%s\" no longer has the condition or topic, which the notice didn't show: %s", now.name(), shown(label, "conditions.", code))));
        }
    }

    private static void compareItems(String uuid, String purposeName, Collection<String> was, Collection<String> now, String keyPrefix,
                                     String addedKind, String removedKind, String addedText, String removedText,
                                     Function<String, String> label, List<NoticeChange> changes) {
        compareItems(uuid, purposeName, was, now, keyPrefix, true, addedKind, removedKind, addedText, removedText, label, changes);
    }

    private static void compareItems(String uuid, String purposeName, Collection<String> was, Collection<String> now, String keyPrefix,
                                     boolean addedNeedsFreshConsent, String addedKind, String removedKind, String addedText, String removedText,
                                     Function<String, String> label, List<NoticeChange> changes) {
        for (String code : sorted(minus(now, was))) {
            changes.add(new NoticeChange(addedKind, uuid, addedNeedsFreshConsent, String.format(addedText, purposeName, shown(label, keyPrefix, code))));
        }
        for (String code : sorted(minus(was, now))) {
            changes.add(new NoticeChange(removedKind, uuid, false, String.format(removedText, purposeName, shown(label, keyPrefix, code))));
        }
    }

    private static void compareRecipients(NoticeSnapshot live, NoticeSnapshot draft, List<NoticeChange> changes) {
        Map<String, RecipientSnapshot> before = byUuid(live.recipients(), RecipientSnapshot::uuid);
        Map<String, RecipientSnapshot> after = byUuid(draft.recipients(), RecipientSnapshot::uuid);
        after.forEach((uuid, now) -> {
            RecipientSnapshot was = before.get(uuid);
            if (was == null) {
                changes.add(new NoticeChange("recipientAdded", uuid, true, String.format("New recipient: %s", named(now))));
                return;
            }
            if (!Objects.equals(was.typeCode(), now.typeCode()) || !Objects.equals(new HashSet<>(was.names()), new HashSet<>(now.names()))
                    || !Objects.equals(was.purposeUuids(), now.purposeUuids())) {
                changes.add(new NoticeChange("recipientEdited", uuid, false, String.format("Recipient %s was edited", named(now))));
            }
            if (!Objects.equals(was.translations(), now.translations())) {
                changes.add(new NoticeChange("translationChanged", uuid, false,
                        String.format("The translations of recipient %s were edited", named(now))));
            }
        });
        before.forEach((uuid, was) -> {
            if (!after.containsKey(uuid)) {
                changes.add(new NoticeChange("recipientRemoved", uuid, false, String.format("Recipient %s was removed", named(was))));
            }
        });
    }

    /**
     * Retention is compared in months. A changed trigger is listed on its own, and the period is still compared, so a
     * new trigger with a longer period also asks people again. A count of null means no limit is set, which is the
     * longest. When the units can't be compared, the change is treated as longer: doubt resolves toward asking people
     * again.
     */
    private static void compareRetention(NoticeSnapshot live, NoticeSnapshot draft, List<NoticeChange> changes) {
        if (!Objects.equals(live.retentionTrigger(), draft.retentionTrigger())) {
            changes.add(new NoticeChange("retentionTriggerChanged", null, false, "What starts the retention period has changed"));
        }
        Long was = months(live.retentionCount(), live.retentionUnit());
        Long now = months(draft.retentionCount(), draft.retentionUnit());
        boolean sameUnitsAndCount = Objects.equals(live.retentionCount(), draft.retentionCount())
                && Objects.equals(live.retentionUnit(), draft.retentionUnit());
        if (sameUnitsAndCount) return;
        if (was != null && now != null) {
            if (was.equals(now)) return;
            boolean longer = now > was;
            changes.add(new NoticeChange(longer ? "retentionLonger" : "retentionShorter", null, longer,
                    String.format("Data is now kept for %s, not %s", period(draft), period(live))));
            return;
        }
        boolean noLimitBefore = live.retentionCount() == null;
        boolean longer = !(noLimitBefore && draft.retentionCount() != null);
        changes.add(new NoticeChange(longer ? "retentionLonger" : "retentionShorter", null, longer,
                String.format("Data is now kept for %s, not %s", period(draft), period(live))));
    }

    private static Long months(Integer count, String unit) {
        if (count == null || unit == null) return null;
        if ("MONTHS".equals(unit)) return (long) count;
        if ("YEARS".equals(unit)) return (long) count * MONTHS_PER_YEAR;
        return null;
    }

    private static String period(NoticeSnapshot s) {
        if (s.retentionCount() == null) return "no set limit";
        return String.format("%d %s", s.retentionCount(), s.retentionUnit() == null ? "" : s.retentionUnit().toLowerCase());
    }

    private static String named(RecipientSnapshot r) {
        return r.names().isEmpty() ? r.typeCode() : String.join(", ", r.names());
    }

    private static String shown(Function<String, String> label, String keyPrefix, String code) {
        String text = label.apply(keyPrefix + code);
        return text == null ? code : text;
    }

    private static <T> Map<String, T> byUuid(List<T> items, Function<T, String> uuid) {
        Map<String, T> map = new LinkedHashMap<>();
        items.forEach(item -> map.put(uuid.apply(item), item));
        return map;
    }

    private static Set<String> minus(Collection<String> a, Collection<String> b) {
        Set<String> result = new HashSet<>(a);
        result.removeAll(b);
        return result;
    }

    private static List<String> sorted(Set<String> codes) {
        return new TreeSet<>(codes).stream().collect(Collectors.toList());
    }
}
