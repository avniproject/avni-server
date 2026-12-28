package org.avni.server.service.consent;

import org.avni.server.domain.consent.ConsentNoticePurpose;
import org.avni.server.domain.consent.ConsentNoticePurposeLink;
import org.avni.server.domain.consent.ConsentNoticeRecipient;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.ConsentPersonalDataItem;
import org.avni.server.framework.security.UserContextHolder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.avni.server.service.consent.ConsentNoticeCodeCatalogue.RECIPIENT_TYPES;

/**
 * The notice's purposes, links, recipients and version-level fields, as ConsentNoticeVersionService's hook: a clone
 * copies them, and a publish is stopped until they are complete.
 */
@Component
public class ConsentNoticeElementParts implements ConsentNoticeVersionParts {
    private static final Set<String> FIELDS_WITH_PUBLISH_WORDING = Set.of("orgDataItemUuids", "links");
    private static final int MINIMUM_MONTHS = 12;

    private final ConsentNoticeTreeService treeService;
    private final ConsentNoticeTreeChecks checks;

    public ConsentNoticeElementParts(ConsentNoticeTreeService treeService, ConsentNoticeTreeChecks checks) {
        this.treeService = treeService;
        this.checks = checks;
    }

    /**
     * The version-level fields, and every purpose and recipient that isn't voided, with the same uuid and its
     * translations; links get new rows matched to their purpose's copy.
     */
    @Override
    public void copyParts(ConsentNoticeVersion from, ConsentNoticeVersion to) {
        treeService.write(to, ConsentNoticeTreeService.toContract(treeService.read(from)), true);
    }

    /**
     * In the order the page shows them: purposes, retention, withdrawal, reply days, recipients, then any code the
     * draft's wording set doesn't have. These match avni-webapp#1868's publish checks.
     */
    @Override
    public List<String> publishProblems(ConsentNoticeVersion draft) {
        ConsentNoticeTree tree = treeService.read(draft);
        ConsentNoticeCodeCatalogue catalogue = treeService.catalogue(draft);
        long organisationId = UserContextHolder.getUserContext().getOrganisationId();
        List<String> problems = new ArrayList<>();

        if (tree.purposes().isEmpty()) problems.add("Add at least one purpose");
        for (ConsentNoticePurpose purpose : tree.purposes()) {
            String label = String.format("Purpose \"%s\"", blank(purpose.getName()) ? purpose.getUuid() : purpose.getName());
            if (blank(purpose.getName())) problems.add(label + " needs a name");
            if (blank(purpose.getCategoryCode())) problems.add(label + " needs a category");
            if (tree.linksOf(purpose).isEmpty()) problems.add(label + " needs at least one form it covers");
            if (purpose.getDataItemCodes().isEmpty() && purpose.getOrgDataItemUuids().isEmpty()) problems.add(label + " needs at least one data item");
            for (String itemUuid : purpose.getOrgDataItemUuids()) {
                ConsentPersonalDataItem item = tree.orgDataItemsByUuid().get(itemUuid);
                if (item == null)
                    problems.add(String.format("%s uses \"%s\", which is not one of this organisation's data items", label, itemUuid));
                else if (item.isVoided())
                    problems.add(String.format("%s uses \"%s\", which has been voided", label, ConsentNoticeTreeChecks.nameBeforeVoiding(item.getName())));
            }
            for (ConsentNoticePurposeLink link : tree.linksOf(purpose)) {
                checks.problemOf(ConsentNoticeTreeService.toContract(link), organisationId)
                        .ifPresent(problem -> problems.add(String.format("%s covers a form that is not available here: %s", label, problem)));
            }
        }

        ConsentNoticeVersion version = tree.version();
        if (version.getRetentionCount() == null || blank(version.getRetentionUnit()) || blank(version.getRetentionTrigger()))
            problems.add("Choose how long information is kept");
        else if (version.getRetentionCount() * ("YEARS".equals(version.getRetentionUnit()) ? 12 : 1) < MINIMUM_MONTHS)
            problems.add("Information must be kept for at least 12 months");
        if (blank(version.getWithdrawalEffect())) problems.add("Choose what happens when someone withdraws");
        if (version.getReplyDays() == null) problems.add("Choose how many days you take to reply");

        for (ConsentNoticeRecipient recipient : tree.recipients()) {
            String label = String.format("Recipient \"%s\"", catalogue.label(RECIPIENT_TYPES, recipient.getTypeCode()));
            String sentence = catalogue.englishText(NoticeText.RECIPIENT_SENTENCE.key(recipient.getTypeCode())).orElse("");
            if (sentence.contains("{{recipientNames}}") && blank(recipient.getNames())) problems.add(label + " needs a name");
            if (sentence.contains("{{recipientPurposes}}") && recipient.getPurposeUuids().isEmpty()) problems.add(label + " needs at least one purpose");
        }

        NoticeSaveResult result = checks.check(ConsentNoticeTreeService.toContract(tree), catalogue, organisationId, Set.of());
        for (int i = 0; i < result.problems().size(); i++) {
            if (!FIELDS_WITH_PUBLISH_WORDING.contains(result.problems().get(i).field())) problems.add(result.problemSummaries().get(i));
        }
        return problems;
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
