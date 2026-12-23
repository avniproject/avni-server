package org.avni.server.service.consent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.avni.server.domain.JsonObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A published notice in one language: its sections, its withdrawal notice, and a fingerprint of both. The hash is
 * the lowercase hex SHA-256 of the canonical JSON of {sections, withdrawalSections} (keys sorted, no whitespace), so
 * anyone holding the stored document can check it is what was published.
 */
public record NoticeDocument(List<NoticeSection> sections, List<NoticeSection> withdrawalSections, String hash) {
    private static final ObjectMapper CANONICAL = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .enable(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)
            .disable(SerializationFeature.INDENT_OUTPUT)
            .build();

    public static NoticeDocument of(List<NoticeSection> sections, List<NoticeSection> withdrawalSections) {
        List<NoticeSection> copiedSections = List.copyOf(sections);
        List<NoticeSection> copiedWithdrawal = List.copyOf(withdrawalSections);
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("sections", toMaps(copiedSections));
        content.put("withdrawalSections", toMaps(copiedWithdrawal));
        return new NoticeDocument(copiedSections, copiedWithdrawal, sha256(canonicalJson(content)));
    }

    /**
     * {sections, withdrawalSections, hash}, each section {heading, paragraphs, items}: the shape stored in
     * published_consent_notice.documents under the locale name, and read by avni-models' PublishedConsentNotice.
     */
    public JsonObject toJson() {
        return new JsonObject()
                .with("sections", toMaps(sections))
                .with("withdrawalSections", toMaps(withdrawalSections))
                .with("hash", hash);
    }

    static String canonicalJson(Object content) {
        try {
            return CANONICAL.writeValueAsString(content);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A notice document could not be written as JSON", e);
        }
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<Map<String, Object>> toMaps(List<NoticeSection> sections) {
        return sections.stream().map(section -> {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("heading", section.heading());
            map.put("paragraphs", section.paragraphs());
            map.put("items", section.items());
            return map;
        }).toList();
    }
}
