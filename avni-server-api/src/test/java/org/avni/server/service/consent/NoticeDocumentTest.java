package org.avni.server.service.consent;

import org.junit.Test;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

/**
 * The fingerprint of a notice's text. Moved unchanged from NoticeDocumentComposerTest: they test the hash, not the text.
 */
public class NoticeDocumentTest {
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

    private static NoticeSection section(String heading, String paragraph) {
        return new NoticeSection(heading, List.of(paragraph), List.of());
    }
}
