package org.avni.server.service.consent;

import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Locale;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class NoticeDocumentComposerTest {
    private final NoticeDocumentComposer composer = new NoticeDocumentComposer();

    @Test
    public void hashIsStableForTheSameInput() {
        NoticeDocument first = NoticeDocument.of(List.of(section("A", "one")), List.of(section("W", "two")));
        NoticeDocument second = NoticeDocument.of(List.of(section("A", "one")), List.of(section("W", "two")));

        assertEquals(first.hash(), second.hash());
        assertTrue(first.hash(), first.hash().matches("^[0-9a-f]{64}$"));
    }

    @Test
    public void hashChangesWhenEitherPartChanges() {
        NoticeDocument original = NoticeDocument.of(List.of(section("A", "one")), List.of(section("W", "two")));

        assertNotEquals(original.hash(), NoticeDocument.of(List.of(section("A", "one!")), List.of(section("W", "two"))).hash());
        assertNotEquals(original.hash(), NoticeDocument.of(List.of(section("A", "one")), List.of(section("W", "two!"))).hash());
        assertNotEquals("a section moved from the notice to the withdrawal part is a change",
                original.hash(), NoticeDocument.of(List.of(), List.of(section("A", "one"), section("W", "two"))).hash());
    }

    @Test
    public void hashIgnoresKeyOrder() {
        NoticeDocument document = NoticeDocument.of(List.of(section("A", "one")), List.of(section("W", "two")));
        String reordered = NoticeDocument.canonicalJson(Map.of(
                "withdrawalSections", List.of(Map.of("items", List.of(), "paragraphs", List.of("two"), "heading", "W")),
                "sections", List.of(Map.of("paragraphs", List.of("one"), "heading", "A", "items", List.of()))));

        assertEquals(NoticeDocument.sha256(reordered), document.hash());
    }

    @Test
    public void everyDocumentHasWithdrawalSections() {
        for (Locale locale : List.of(Locale.en, Locale.hi_IN)) {
            NoticeDocument document = composer.compose(draft(), "2026.1.0", locale);
            assertFalse(document.withdrawalSections().isEmpty());
            assertFalse(document.sections().isEmpty());
        }
    }

    @Test
    public void documentJsonIsWhatThePhoneReads() {
        JsonObject json = composer.compose(draft(), "2026.1.0", Locale.en).toJson();

        assertEquals(List.of("hash", "sections", "withdrawalSections"), json.keySet().stream().sorted().toList());
        Map<?, ?> first = (Map<?, ?>) ((List<?>) json.get("sections")).get(0);
        assertEquals(List.of("heading", "items", "paragraphs"), first.keySet().stream().map(String::valueOf).sorted().toList());
        assertTrue(((List<?>) first.get("paragraphs")).contains("Version 2026.1.0"));
    }

    @Test
    public void aDraftWithoutALabelComposesForPreview() {
        NoticeDocument document = composer.compose(draft(), Locale.en);

        assertFalse(document.sections().isEmpty());
    }

    @Test
    public void documentIsPlainText() {
        NoticeDocument document = composer.compose(draft(), "2026.1.0", Locale.en);
        for (NoticeSection section : concat(document.sections(), document.withdrawalSections())) {
            for (String text : concatStrings(section)) {
                assertFalse(text, text.contains("<") || text.contains("*") || text.contains("#"));
            }
        }
    }

    private static List<NoticeSection> concat(List<NoticeSection> a, List<NoticeSection> b) {
        return java.util.stream.Stream.concat(a.stream(), b.stream()).toList();
    }

    private static List<String> concatStrings(NoticeSection section) {
        java.util.List<String> all = new java.util.ArrayList<>();
        if (section.heading() != null) all.add(section.heading());
        all.addAll(section.paragraphs());
        all.addAll(section.items());
        return all;
    }

    private static NoticeSection section(String heading, String paragraph) {
        return new NoticeSection(heading, List.of(paragraph), List.of());
    }

    private static ConsentNoticeVersion draft() {
        ConsentNoticeVersion version = new ConsentNoticeVersion();
        version.setVersionOrder(1);
        return version;
    }
}
