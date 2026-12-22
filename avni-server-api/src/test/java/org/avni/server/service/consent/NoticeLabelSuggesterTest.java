package org.avni.server.service.consent;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NoticeLabelSuggesterTest {
    @Test
    public void firstNoticeIsYearOneZeroWithReconsent() {
        NoticeLabelSuggester.Suggestion s = NoticeLabelSuggester.suggest(List.of(), null, false, 2026);
        assertEquals("2026.1.0", s.label());
        assertTrue(s.reconsent());
    }

    @Test
    public void freshConsentBumpsTheMiddleNumber() {
        NoticeLabelSuggester.Suggestion s = NoticeLabelSuggester.suggest(List.of("2026.1.0"), "2026.1.0", true, 2026);
        assertEquals("2026.2.0", s.label());
        assertTrue(s.reconsent());
    }

    @Test
    public void wordingOnlyBumpsTheLastNumber() {
        NoticeLabelSuggester.Suggestion s = NoticeLabelSuggester.suggest(List.of("2026.1.0"), "2026.1.0", false, 2026);
        assertEquals("2026.1.1", s.label());
        assertFalse(s.reconsent());
    }

    @Test
    public void newYearStartsAtOne() {
        assertEquals("2027.1.0", NoticeLabelSuggester.suggest(List.of("2026.2.0", "2026.2.1"), "2026.2.1", false, 2027).label());
        assertEquals("2027.1.0", NoticeLabelSuggester.suggest(List.of("2026.2.1"), "2026.2.1", true, 2027).label());
    }

    @Test
    public void neverSuggestsAUsedLabel() {
        assertEquals("2026.3.0", NoticeLabelSuggester.suggest(List.of("2026.1.0", "2026.2.0"), "2026.1.0", true, 2026).label());
    }

    @Test
    public void suggestsOneLaterThanEveryUsedLabelComparingNumbers() {
        assertEquals("2026.11.0", NoticeLabelSuggester.suggest(List.of("2026.10.0", "2026.9.0", "2026.2.0"), "2026.2.0", true, 2026).label());
        assertEquals("2026.2.1", NoticeLabelSuggester.suggest(List.of("2026.2.0", "2026.1.9"), "2026.1.9", false, 2026).label());
    }

    @Test
    public void aLaterYearThanTheCurrentOneIsStillLater() {
        assertEquals("2028.1.1", NoticeLabelSuggester.suggest(List.of("2028.1.0"), "2028.1.0", false, 2027).label());
    }

    @Test
    public void unparseableLiveLabelFallsBackToYearOneZero() {
        NoticeLabelSuggester.Suggestion s = NoticeLabelSuggester.suggest(List.of("v1"), "v1", false, 2026);
        assertEquals("2026.1.0", s.label());
        assertTrue(s.reconsent());
    }
}
