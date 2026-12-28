package org.avni.server.service.consent;

import org.avni.server.domain.Locale;
import org.avni.server.util.BadRequestError;
import org.junit.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class NoticeTemplateRendererTest {
    private static final Map<String, Object> ENGLISH = Map.of("list.join.or", "{{first}} or {{last}}", "list.separator", ", ");
    private final NoticeTemplateRenderer renderer = new NoticeTemplateRenderer("notice.v1", Locale.en);

    @Test
    public void replacesEveryKnownToken() {
        assertEquals("Asha asks", renderer.render("notice.opening", "{{org}} asks", Map.of("org", "Asha")));
        assertEquals("Asha asks Asha", renderer.render("notice.opening", "{{org}} asks {{org}}", Map.of("org", "Asha")));
        assertEquals("Asha, 30 days", renderer.render("notice.rights", "{{org}}, {{replyDays}} days", Map.of("org", "Asha", "replyDays", "30")));
    }

    @Test
    public void textWithoutTokensIsUnchanged() {
        assertEquals("You can say no.", renderer.render("notice.opening", "You can say no.", Map.of()));
    }

    @Test
    public void aValueIsWrittenAsItIsWithoutBeingFilledAgain() {
        assertEquals("A $1 \\ {{org}} trust asks", renderer.render("notice.opening", "{{org}} asks", Map.of("org", "A $1 \\ {{org}} trust")));
    }

    @Test
    public void unknownTokenIsRefusedNamingItAndTheKey() {
        BadRequestError error = assertThrows(BadRequestError.class,
                () -> renderer.render("notice.opening", "{{foo}} asks", Map.of("org", "Asha")));
        assertTrue(error.getMessage(), error.getMessage().contains("{{foo}}"));
        assertTrue(error.getMessage(), error.getMessage().contains("notice.opening"));
        assertTrue(error.getMessage(), error.getMessage().contains("notice.v1"));
        assertTrue(error.getMessage(), error.getMessage().contains("doesn't know how to fill"));
    }

    @Test
    public void knownTokenWithoutAValueIsRefused() {
        BadRequestError error = assertThrows(BadRequestError.class,
                () -> renderer.render("notice.opening", "Reply in {{replyDays}} days", Map.of("org", "Asha")));
        assertTrue(error.getMessage(), error.getMessage().contains("{{replyDays}}"));
        assertTrue(error.getMessage(), error.getMessage().contains("notice.opening"));
        assertTrue(error.getMessage(), error.getMessage().contains("can't be filled there"));
    }

    @Test
    public void nullValueCountsAsMissing() {
        Map<String, String> values = new HashMap<>();
        values.put("recipientNames", null);
        BadRequestError error = assertThrows(BadRequestError.class,
                () -> renderer.render("recipientSentence.GOVERNMENT", "The department ({{recipientNames}})", values));
        assertTrue(error.getMessage(), error.getMessage().contains("{{recipientNames}}"));
    }

    @Test
    public void anUnclosedBlankIsRefused() {
        BadRequestError error = assertThrows(BadRequestError.class,
                () -> renderer.render("notice.opening", "{{org asks", Map.of("org", "Asha")));
        assertTrue(error.getMessage(), error.getMessage().contains("notice.opening"));
    }

    @Test
    public void joinOrOneTwoThree() {
        assertEquals("", renderer.joinOr(List.of(), ENGLISH));
        assertEquals("A", renderer.joinOr(List.of("A"), ENGLISH));
        assertEquals("A or B", renderer.joinOr(List.of("A", "B"), ENGLISH));
        assertEquals("A, B or C", renderer.joinOr(List.of("A", "B", "C"), ENGLISH));
    }

    @Test
    public void joinOrUsesTheLanguagesOwnWords() {
        NoticeTemplateRenderer hindi = new NoticeTemplateRenderer("notice.v1", Locale.hi_IN);
        Map<String, Object> content = Map.of("list.join.or", "{{first}} या {{last}}", "list.separator", "; ");

        assertEquals("A; B या C", hindi.joinOr(List.of("A", "B", "C"), content));
        assertEquals("A; B; C", hindi.joinList(List.of("A", "B", "C"), content));
    }

    @Test
    public void joinListUsesTheSeparatorOnly() {
        assertEquals("A, B, C", renderer.joinList(List.of("A", "B", "C"), ENGLISH));
        assertEquals("A", renderer.joinList(List.of("A"), ENGLISH));
        assertEquals("", renderer.joinList(List.of(), ENGLISH));
    }

    @Test
    public void aJoinWithoutTheLanguagesWordsIsRefusedNamingTheKey() {
        BadRequestError error = assertThrows(BadRequestError.class, () -> renderer.joinOr(List.of("A", "B"), Map.of("list.separator", ", ")));
        assertTrue(error.getMessage(), error.getMessage().contains("list.join.or"));
        assertTrue(error.getMessage(), error.getMessage().contains("notice.v1"));
    }

    @Test
    public void noTokenSurvives() {
        String text = renderer.render("notice.version", "Notice version {{label}} · {{type}} · {{org}}",
                Map.of("label", "2026.1.0", "type", "Person", "org", "Asha"));
        assertFalse(text, text.contains("{{"));
        assertFalse(text, text.contains("}}"));
    }
}
