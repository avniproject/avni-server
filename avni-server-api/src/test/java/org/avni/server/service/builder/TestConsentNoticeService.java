package org.avni.server.service.builder;

import org.avni.server.dao.UserRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.service.OrganisationConfigService;
import org.avni.server.service.consent.ConsentTemplateSetService;
import org.avni.server.web.TestWebContextService;
import org.avni.server.util.ObjectMapperSingleton;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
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
    private TestWebContextService testWebContextService;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private OrganisationConfigService organisationConfigService;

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

    public static JsonObject wordingSet(String name) {
        return new JsonObject()
                .with("name", name)
                .with("structure", new JsonObject().with("dataItems", Map.of("NAME", Map.of("group", "IDENTITY", "sensitive", false))))
                .with("languages", new JsonObject()
                        .with("en", Map.of("dataItems.NAME", "Name"))
                        .with("hi_IN", Map.of("dataItems.NAME", "नाम")));
    }
}
