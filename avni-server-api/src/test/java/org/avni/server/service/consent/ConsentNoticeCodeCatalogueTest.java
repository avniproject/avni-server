package org.avni.server.service.consent;

import org.avni.server.domain.JsonObject;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.junit.Before;
import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.Assert.*;

public class ConsentNoticeCodeCatalogueTest {
    private ConsentNoticeCodeCatalogue catalogue;

    @Before
    public void setUp() {
        JsonObject noticeV1 = TestConsentNoticeService.noticeV1();
        catalogue = ConsentNoticeCodeCatalogue.of("notice.v1", (Map<String, Object>) noticeV1.get("structure"),
                (Map<String, Object>) ((Map<?, ?>) noticeV1.get("languages")).get("en"));
    }

    @Test
    public void catalogueFindsTheAlwaysOnChannel() {
        assertEquals(Set.of("FIELD_WORKER"), catalogue.alwaysOnChannels());
    }

    @Test
    public void codesAndLabelsComeFromTheSet() {
        assertTrue(catalogue.has(ConsentNoticeCodeCatalogue.CATEGORIES, "SCREENING"));
        assertFalse(catalogue.has(ConsentNoticeCodeCatalogue.RECIPIENT_TYPES, "TECH_PROVIDER"));
        assertEquals("Health provider", catalogue.label(ConsentNoticeCodeCatalogue.RECIPIENT_TYPES, "HEALTH_PROVIDER"));
        assertEquals("MADE_UP", catalogue.label(ConsentNoticeCodeCatalogue.INTERNAL_TAGS, "MADE_UP"));
        assertTrue(catalogue.has(ConsentNoticeCodeCatalogue.HEADING, "BEFORE_WE_REGISTER_YOU"));
        assertFalse(catalogue.has(ConsentNoticeCodeCatalogue.HEADING, "MADE_UP"));
        assertEquals(List.of("conditions"), catalogue.placeholders("SCREENING"));
        assertTrue(catalogue.has(ConsentNoticeCodeCatalogue.CONDITIONS, "ORAL_CANCER"));
        assertEquals(Set.of("PROCESSING_METHOD", "CONTACT_METHOD"), catalogue.groups(ConsentNoticeCodeCatalogue.COLLECTION_METHODS));
        assertTrue(catalogue.dataItemGroups().contains("SOCIAL_AND_ECONOMIC"));
        assertTrue(catalogue.domainSample("HEALTH").isPresent());
    }

    @Test
    public void aRetiredCodeNamesItsReplacement() {
        Map<String, Object> structure = new LinkedHashMap<>();
        structure.put("internalTags", Map.of("OLD_TAG", Map.of("deprecatedIn", "notice.v2", "replacedBy", "NEW_TAG"), "NEW_TAG", Map.of()));
        ConsentNoticeCodeCatalogue retiring = ConsentNoticeCodeCatalogue.of("notice.v2", structure, Map.of("internalTags.OLD_TAG", "Old tag", "internalTags.NEW_TAG", "New tag"));

        assertTrue(retiring.retired("internalTags", "OLD_TAG"));
        assertFalse(retiring.retired("internalTags", "NEW_TAG"));
        assertEquals(Optional.of("NEW_TAG"), retiring.replacedBy("internalTags", "OLD_TAG"));
    }
}
