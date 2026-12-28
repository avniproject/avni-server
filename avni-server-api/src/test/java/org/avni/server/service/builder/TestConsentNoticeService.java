package org.avni.server.service.builder;

import org.avni.server.dao.UserRepository;
import org.avni.server.dao.consent.ConsentTemplateSetRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.service.OrganisationConfigService;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.service.consent.ConsentNoticeTreeService;
import org.avni.server.service.consent.ConsentNoticeVersionService;
import org.avni.server.service.consent.ConsentTemplateSetService;
import org.avni.server.web.request.consent.ConsentNoticeTreeContract;
import org.avni.server.web.TestWebContextService;
import org.avni.server.util.ObjectMapperSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;
import java.util.Map;

/**
 * Seeds what a consent notice needs: a released Avni wording set. Wording sets are shared tables that only the
 * super admin's connection may write, so this switches to the super admin and back to the given user.
 */
@Component
public class TestConsentNoticeService {
    @Autowired
    private ConsentTemplateSetService templateSetService;
    @Autowired
    private ConsentTemplateSetRepository templateSetRepository;
    @Autowired
    private TestWebContextService testWebContextService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private OrganisationConfigService organisationConfigService;
    @Autowired
    private ConsentNoticeVersionService versionService;
    @Autowired
    private ConsentNoticeTreeService treeService;

    /**
     * A new draft for the subject type with every part a publish needs, saved through the whole-draft save. The
     * caller is an organisation admin and notice.v1 is released.
     */
    public ConsentNoticeVersion publishableDraft(SubjectType subjectType) {
        return complete(versionService.createDraft(subjectType));
    }

    /**
     * Fills an existing draft with every part a publish needs.
     */
    public ConsentNoticeVersion complete(ConsentNoticeVersion draft) {
        treeService.save(draft.getUuid(), completeTree(versionService.get(draft.getUuid()).getVersion(), draft.getSubjectType().getUuid()));
        return versionService.get(draft.getUuid());
    }

    /**
     * One screening purpose covering the subject type's registration, a health provider serving it, five years after
     * the last visit, the field worker and phone channels, and a 30-day reply.
     */
    public static ConsentNoticeTreeContract completeTree(int version, String subjectTypeUuid) {
        String purposeUuid = UUID.randomUUID().toString();
        return new ConsentNoticeTreeContract(version, null, "HEALTH", "BEFORE_WE_REGISTER_YOU", 5, "YEARS", "LAST_VISIT",
                List.of("FIELD_WORKER", "PHONE"), "STOP_NEW_AND_SERVICES", 30,
                List.of(new ConsentNoticeTreeContract.PurposeContract(purposeUuid, "Screening and early detection", "SCREENING", null,
                        List.of("FULL_NAME", "PHONE_NUMBER"), List.of(), List.of("ORAL_CANCER"), List.of(), List.of("SCREENING"),
                        List.of(new ConsentNoticeTreeContract.LinkContract(subjectTypeUuid, null, null)), null)),
                List.of(new ConsentNoticeTreeContract.RecipientContract(UUID.randomUUID().toString(), "HEALTH_PROVIDER", "District hospital",
                        List.of(purposeUuid), null)));
    }

    public ConsentTemplateSet releaseWordingSet(String name, User returnTo) {
        testWebContextService.setUser(userRepository.getDefaultSuperAdmin());
        ConsentTemplateSet imported = templateSetService.importSet(wordingSet(name), null);
        ConsentTemplateSet released = templateSetService.release(imported.getUuid(), imported.getVersion());
        if (returnTo != null) testWebContextService.setUser(returnTo);
        return released;
    }

    /**
     * Releases notice.v1 as committed in avni-product-ops (analysis/consent-management/notice-v1-draft.json), copied to
     * src/test/resources/consent/notice-v1-test.json. Test data only: the real set is imported per server.
     */
    public ConsentTemplateSet releaseNoticeV1(User returnTo) {
        return releaseSet(noticeV1(), returnTo);
    }

    /**
     * Imports and releases the given set, such as a changed copy of {@link #noticeV1()} under another name.
     */
    public ConsentTemplateSet releaseSet(JsonObject set, User returnTo) {
        testWebContextService.setUser(userRepository.getDefaultSuperAdmin());
        ConsentTemplateSet imported = templateSetService.importSet(set, null);
        ConsentTemplateSet released = templateSetService.release(imported.getUuid(), imported.getVersion());
        if (returnTo != null) testWebContextService.setUser(returnTo);
        return released;
    }

    public static JsonObject noticeV1() {
        try (InputStream in = new ClassPathResource("consent/notice-v1-test.json").getInputStream()) {
            return ObjectMapperSingleton.getObjectMapper().readValue(in, JsonObject.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Stores a complete data protection contact for the organisation, so its notice is complete in English.
     */
    public void giveContact(Organisation organisation) {
        organisationConfigService.restoreDataProtectionContact(organisation, contact());
    }

    public static Map<String, Object> contact() {
        Map<String, Object> contact = new LinkedHashMap<>();
        contact.put("publicName", "Example Trust");
        contact.put("role", "Data Protection Officer");
        contact.put("name", "A. Person");
        contact.put("phone", "9876543210");
        contact.put("email", "dpo@example.org");
        contact.put("staffTerm", "our team");
        contact.put("website", "https://example.org");
        return contact;
    }

    /**
     * The smallest set that can be released: one data item, in two languages.
     */
    public static JsonObject wordingSet(String name) {
        return new JsonObject()
                .with("name", name)
                .with("structure", new JsonObject().with("dataItems", Map.of("NAME", Map.of("group", "IDENTITY", "sensitive", false))))
                .with("languages", new JsonObject()
                        .with("en", wording("dataItems.NAME", "Name", "dataItemGroup.IDENTITY", "Identity"))
                        .with("hi_IN", wording("dataItems.NAME", "नाम", "dataItemGroup.IDENTITY", "पहचान")));
    }

    /**
     * The texts every notice is written from whatever its codes, taken from notice.v1, plus the given keys and texts.
     */
    public static JsonObject wording(String... keysAndTexts) {
        JsonObject wording = new JsonObject();
        ((Map<?, ?>) ((Map<?, ?>) noticeV1().get("languages")).get("en")).forEach((key, text) -> {
            if (String.valueOf(key).matches("(notice|withdrawalNotice|list)\\..*")) wording.put(String.valueOf(key), text);
        });
        for (int i = 0; i < keysAndTexts.length; i += 2) wording.put(keysAndTexts[i], keysAndTexts[i + 1]);
        return wording;
    }

    /**
     * A set released before the release check covered everything a publish needs, so what publishing itself refuses can
     * still be tested.
     */
    public ConsentTemplateSet releaseUnchecked(JsonObject set, User returnTo) {
        testWebContextService.setUser(userRepository.getDefaultSuperAdmin());
        ConsentTemplateSet imported = templateSetService.importSet(set, null);
        imported.release();
        ConsentTemplateSet released = templateSetRepository.save(imported);
        if (returnTo != null) testWebContextService.setUser(returnTo);
        return released;
    }
}
