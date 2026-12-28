package org.avni.server.service.consent;

import org.avni.server.dao.consent.ConsentPersonalDataItemRepository;
import org.avni.server.domain.consent.ConsentPersonalDataItem;
import org.avni.server.service.OperationalTypeCheck;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.LinkContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.PurposeContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.RecipientContract;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.avni.server.service.consent.ConsentNoticeCodeCatalogue.*;
import static org.avni.server.service.consent.NoticeSaveResult.*;

/**
 * Every check on a notice draft's parts, before anything is written: codes against the draft's wording set, the
 * organisation's own data items, the forms a purpose covers, lengths and ranges. Reads only and never throws, so it
 * runs inside the save's transaction without marking it for rollback; the caller decides what a problem means.
 * Retired codes and a category sentence with nothing to fill it are warnings, not problems.
 */
@Component
public class ConsentNoticeTreeChecks {
    public static final int MAX_DETAIL = 160;
    public static final int MAX_NAME = 255;
    /**
     * Why a save or bundle that still sends codes in the one list of tags is refused: 19.0 replaced it with three. An
     * empty one is accepted, as older exports write it for a purpose without tags.
     */
    static final String TAG_CODES_REPLACED = "This comes from an older version of Avni, so its tags can't be read. " +
            "For a bundle, export it again from an updated server; on the Consent Notices page, reload the page";

    private final ConsentPersonalDataItemRepository dataItemRepository;
    private final OperationalTypeCheck operationalTypeCheck;

    public ConsentNoticeTreeChecks(ConsentPersonalDataItemRepository dataItemRepository, OperationalTypeCheck operationalTypeCheck) {
        this.dataItemRepository = dataItemRepository;
        this.operationalTypeCheck = operationalTypeCheck;
    }

    /**
     * @param otherPurposeUuids purposes a recipient may name besides those in the contract (a bundle merge keeps
     *                          the draft's other purposes); empty for a whole-draft save
     */
    public NoticeSaveResult check(ConsentNoticeTreeContract contract, ConsentNoticeCodeCatalogue catalogue, long organisationId, Set<String> otherPurposeUuids) {
        NoticeSaveResult result = new NoticeSaveResult();
        checkNotice(contract, catalogue, result);

        Set<String> purposeUuids = new HashSet<>(otherPurposeUuids);
        Set<String> seen = new HashSet<>();
        Map<String, ConsentPersonalDataItem> dataItems = dataItemsOf(contract, organisationId);
        for (PurposeContract purpose : contract.purposes()) {
            String label = String.format("Purpose \"%s\"", purpose.name() == null || purpose.name().isBlank() ? purpose.uuid() : purpose.name());
            if (purpose.uuid() == null || purpose.uuid().isBlank()) {
                result.problem(PURPOSE, null, label, "uuid", "Each purpose needs a uuid");
                continue;
            }
            if (!seen.add(purpose.uuid())) result.problem(PURPOSE, purpose.uuid(), label, "uuid", String.format("Purpose %s is sent twice", purpose.uuid()));
            purposeUuids.add(purpose.uuid());
            checkPurpose(purpose, label, catalogue, dataItems, organisationId, result);
        }

        seen.clear();
        for (RecipientContract recipient : contract.recipients()) {
            String label = String.format("Recipient \"%s\"", recipient.typeCode() == null ? recipient.uuid() : catalogue.label(RECIPIENT_TYPES, recipient.typeCode()));
            if (recipient.uuid() == null || recipient.uuid().isBlank()) {
                result.problem(RECIPIENT, null, label, "uuid", "Each recipient needs a uuid");
                continue;
            }
            if (!seen.add(recipient.uuid())) result.problem(RECIPIENT, recipient.uuid(), label, "uuid", String.format("Recipient %s is sent twice", recipient.uuid()));
            if (recipient.typeCode() == null || recipient.typeCode().isBlank())
                result.problem(RECIPIENT, recipient.uuid(), label, "typeCode", "Choose a recipient type");
            else code(result, catalogue, RECIPIENT, recipient.uuid(), label, "typeCode", RECIPIENT_TYPES, recipient.typeCode(), "Recipient type");
            for (String purposeUuid : recipient.purposeUuids()) {
                if (!purposeUuids.contains(purposeUuid))
                    result.problem(RECIPIENT, recipient.uuid(), label, "purposeUuids", String.format("Names purpose %s, which isn't in this notice", purposeUuid));
            }
            if (!ConsentNoticeTranslations.valid(recipient.translations()))
                result.problem(RECIPIENT, recipient.uuid(), label, "translations", ConsentNoticeTranslations.PROBLEM);
        }
        return result;
    }

    private void checkNotice(ConsentNoticeTreeContract contract, ConsentNoticeCodeCatalogue catalogue, NoticeSaveResult result) {
        code(result, catalogue, NOTICE, null, null, "domain", DOMAIN_SAMPLES, contract.domain(), "Domain");
        code(result, catalogue, NOTICE, null, null, "headingCode", HEADING, contract.headingCode(), "Heading");
        code(result, catalogue, NOTICE, null, null, "retentionUnit", RETENTION_UNITS, contract.retentionUnit(), "Retention unit");
        code(result, catalogue, NOTICE, null, null, "retentionTrigger", RETENTION_TRIGGERS, contract.retentionTrigger(), "Retention trigger");
        code(result, catalogue, NOTICE, null, null, "withdrawalEffect", WITHDRAWAL_EFFECTS, contract.withdrawalEffect(), "Withdrawal effect");
        contract.withdrawalChannels().forEach(channel -> code(result, catalogue, NOTICE, null, null, "withdrawalChannels", WITHDRAWAL_CHANNELS, channel, "Withdrawal channel"));
        for (String channel : catalogue.alwaysOnChannels()) {
            if (!contract.withdrawalChannels().contains(channel))
                result.problem(NOTICE, null, null, "withdrawalChannels", String.format("%s must always be offered", catalogue.label(WITHDRAWAL_CHANNELS, channel)));
        }
        if (contract.retentionCount() != null && contract.retentionCount() < 1)
            result.problem(NOTICE, null, null, "retentionCount", "How long information is kept must be at least 1");
        if (contract.replyDays() != null && (contract.replyDays() < 1 || contract.replyDays() > 90))
            result.problem(NOTICE, null, null, "replyDays", "Reply days must be from 1 to 90");
    }

    private void checkPurpose(PurposeContract purpose, String label, ConsentNoticeCodeCatalogue catalogue,
                              Map<String, ConsentPersonalDataItem> dataItems, long organisationId, NoticeSaveResult result) {
        String uuid = purpose.uuid();
        if (purpose.name() != null && purpose.name().length() > MAX_NAME)
            result.problem(PURPOSE, uuid, label, "name", String.format("The name is longer than %d characters", MAX_NAME));
        if (purpose.detail() != null && purpose.detail().length() > MAX_DETAIL)
            result.problem(PURPOSE, uuid, label, "detail", String.format("The detail is longer than %d characters", MAX_DETAIL));
        code(result, catalogue, PURPOSE, uuid, label, "categoryCode", CATEGORIES, purpose.categoryCode(), "Category");
        if (purpose.tagCodes() != null && !List.of().equals(purpose.tagCodes())) result.problem(PURPOSE, uuid, label, "tagCodes", TAG_CODES_REPLACED);
        purpose.conditionCodes().forEach(condition -> code(result, catalogue, PURPOSE, uuid, label, "conditionCodes", CONDITIONS, condition, "Condition or topic"));
        purpose.collectionMethodCodes().forEach(method -> code(result, catalogue, PURPOSE, uuid, label, "collectionMethodCodes", COLLECTION_METHODS, method, "Collection or communication method"));
        purpose.internalTagCodes().forEach(tag -> code(result, catalogue, PURPOSE, uuid, label, "internalTagCodes", INTERNAL_TAGS, tag, "Internal tag"));
        purpose.dataItemCodes().forEach(item -> code(result, catalogue, PURPOSE, uuid, label, "dataItemCodes", DATA_ITEMS, item, "Data item"));
        for (String itemUuid : purpose.orgDataItemUuids()) {
            ConsentPersonalDataItem item = dataItems.get(itemUuid);
            if (item == null)
                result.problem(PURPOSE, uuid, label, "orgDataItemUuids", String.format("\"%s\" is not one of this organisation's data items", itemUuid));
            else if (item.isVoided())
                result.problem(PURPOSE, uuid, label, "orgDataItemUuids", String.format("\"%s\" has been voided", nameBeforeVoiding(item.getName())));
        }
        for (LinkContract link : purpose.links()) {
            problemOf(link, organisationId).ifPresent(problem -> result.problem(PURPOSE, uuid, label, "links", problem));
        }
        if (catalogue.has(CATEGORIES, purpose.categoryCode()) && catalogue.placeholders(purpose.categoryCode()).contains("conditions")
                && purpose.conditionCodes().isEmpty()) {
            String fallback = catalogue.englishText(NoticeText.CONDITIONS_FALLBACK.key()).orElse("the conditions in this purpose");
            result.warning(PURPOSE, uuid, label, "conditionCodes", purpose.categoryCode(), null,
                    String.format("choose at least one condition or topic, or the notice will say \"%s\"", fallback));
        }
        if (!ConsentNoticeTranslations.valid(purpose.translations()))
            result.problem(PURPOSE, uuid, label, "translations", ConsentNoticeTranslations.PROBLEM);
    }

    /**
     * The problem with one form link, if any: it must point at exactly one form type, in use in this organisation.
     */
    public Optional<String> problemOf(LinkContract link, long organisationId) {
        int targets = (link.subjectTypeUuid() == null ? 0 : 1) + (link.programUuid() == null ? 0 : 1) + (link.encounterTypeUuid() == null ? 0 : 1);
        if (targets != 1) return Optional.of("Each form link needs exactly one of a registration, a programme or an encounter type");
        if (link.subjectTypeUuid() != null) return operationalTypeCheck.subjectType(link.subjectTypeUuid(), organisationId);
        if (link.programUuid() != null) return operationalTypeCheck.program(link.programUuid(), organisationId);
        return operationalTypeCheck.encounterType(link.encounterTypeUuid(), organisationId);
    }

    /**
     * A code not in the set is a problem; a retired one is a warning naming its replacement.
     */
    static void code(NoticeSaveResult result, ConsentNoticeCodeCatalogue catalogue, String elementType, String elementUuid, String elementLabel,
                     String field, String list, String code, String fieldLabel) {
        if (code == null) return;
        if (!catalogue.has(list, code)) {
            result.problem(elementType, elementUuid, elementLabel, field, String.format("%s: %s isn't in Avni's wording set %s", fieldLabel, code, catalogue.setName()));
            return;
        }
        if (!HEADING.equals(list) && catalogue.retired(list, code)) {
            Optional<String> replacement = catalogue.replacedBy(list, code);
            String message = replacement
                    .map(r -> String.format("\"%s\" is retired; use \"%s\" instead", catalogue.label(list, code), catalogue.label(list, r)))
                    .orElse(String.format("\"%s\" is retired", catalogue.label(list, code)));
            result.warning(elementType, elementUuid, elementLabel, field, code, replacement.orElse(null), message);
        }
    }

    private Map<String, ConsentPersonalDataItem> dataItemsOf(ConsentNoticeTreeContract contract, long organisationId) {
        Set<String> uuids = contract.purposes().stream().flatMap(p -> p.orgDataItemUuids().stream()).collect(Collectors.toSet());
        if (uuids.isEmpty()) return Map.of();
        return dataItemRepository.findAllByOrganisationIdAndUuidIn(organisationId, uuids).stream()
                .collect(Collectors.toMap(ConsentPersonalDataItem::getUuid, Function.identity()));
    }

    public static String nameBeforeVoiding(String name) {
        return name == null ? null : name.replaceFirst(" \\(voided~\\d+\\)$", "");
    }
}
