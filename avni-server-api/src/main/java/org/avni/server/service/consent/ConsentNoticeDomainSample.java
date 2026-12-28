package org.avni.server.service.consent;

import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.util.BadRequestError;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.LinkContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.PurposeContract;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract.RecipientContract;
import org.springframework.stereotype.Component;

import java.util.*;

import static org.avni.server.service.consent.ConsentNoticeCodeCatalogue.*;

/**
 * Fills a new draft from one of the wording set's domain samples (such as HEALTH): its purposes, each named by its
 * category's English label and covering the draft's own registration form, its recipients with no names yet, its
 * retention, withdrawal channels (plus every channel that must always be offered), effect and reply days. A sample
 * notice opens with the heading "Before we register you" when the set has it. Retired codes in a sample are kept;
 * the draft's warnings name them.
 */
@Component
public class ConsentNoticeDomainSample {
    public static final String SAMPLE_HEADING = "BEFORE_WE_REGISTER_YOU";

    private final ConsentNoticeTreeService treeService;

    public ConsentNoticeDomainSample(ConsentNoticeTreeService treeService) {
        this.treeService = treeService;
    }

    public void fill(ConsentNoticeVersion draft, String domain) {
        ConsentNoticeCodeCatalogue catalogue = treeService.catalogue(draft);
        Map<String, Object> sample = catalogue.domainSample(domain)
                .orElseThrow(() -> new BadRequestError("%s is not one of Avni's domain samples in %s. Use one of: %s", domain, catalogue.setName(),
                        String.join(", ", catalogue.codesOf(DOMAIN_SAMPLES))));
        String subjectTypeUuid = draft.getSubjectType().getUuid();

        List<PurposeContract> purposes = new ArrayList<>();
        for (Map<?, ?> purpose : maps(sample.get("purposes"))) {
            String category = (String) purpose.get("category");
            purposes.add(new PurposeContract(UUID.randomUUID().toString(), catalogue.label(CATEGORIES, category), category, null,
                    strings(purpose.get(DATA_ITEMS)), List.of(), strings(purpose.get(CONDITIONS)),
                    strings(purpose.get(COLLECTION_METHODS)), strings(purpose.get(INTERNAL_TAGS)),
                    List.of(new LinkContract(subjectTypeUuid, null, null)), null));
        }
        List<RecipientContract> recipients = strings(sample.get("recipients")).stream()
                .map(type -> new RecipientContract(UUID.randomUUID().toString(), type, null, List.of(), null)).toList();
        Map<?, ?> retention = sample.get("retention") instanceof Map<?, ?> map ? map : Map.of();
        LinkedHashSet<String> channels = new LinkedHashSet<>(strings(sample.get("withdrawalChannels")));
        channels.addAll(catalogue.alwaysOnChannels());

        treeService.write(draft, new ConsentNoticeTreeContract(draft.getVersion(), subjectTypeUuid, domain,
                catalogue.has(HEADING, SAMPLE_HEADING) ? SAMPLE_HEADING : null,
                retention.get("count") instanceof Number n ? n.intValue() : null, (String) retention.get("unit"), (String) retention.get("trigger"),
                new ArrayList<>(channels), (String) sample.get("withdrawalEffect"),
                sample.get("replyDays") instanceof Number n ? n.intValue() : null, purposes, recipients), true);
    }

    private static List<Map<?, ?>> maps(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        List<Map<?, ?>> maps = new ArrayList<>();
        list.forEach(item -> {
            if (item instanceof Map<?, ?> map) maps.add(map);
        });
        return maps;
    }

    private static List<String> strings(Object value) {
        if (!(value instanceof List<?> list)) return List.of();
        return list.stream().map(String::valueOf).toList();
    }
}
