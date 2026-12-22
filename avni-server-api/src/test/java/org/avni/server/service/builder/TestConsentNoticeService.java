package org.avni.server.service.builder;

import org.avni.server.dao.UserRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.service.consent.ConsentTemplateSetService;
import org.avni.server.web.TestWebContextService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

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

    public ConsentTemplateSet releaseWordingSet(String name, User returnTo) {
        testWebContextService.setUser(userRepository.getDefaultSuperAdmin());
        ConsentTemplateSet imported = templateSetService.importSet(wordingSet(name), null);
        ConsentTemplateSet released = templateSetService.release(imported.getUuid(), imported.getVersion());
        if (returnTo != null) testWebContextService.setUser(returnTo);
        return released;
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
