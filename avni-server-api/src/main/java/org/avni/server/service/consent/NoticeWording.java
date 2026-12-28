package org.avni.server.service.consent;

import org.avni.server.domain.Locale;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * One language of an Avni wording set, as the notice is written from it: its texts by key, the set's structure, and
 * the renderer for that language. A missing or blank text refuses the notice, naming the set, the language and the key.
 */
public class NoticeWording {
    private final Map<String, Object> structure;
    private final Map<String, Object> content;
    private final NoticeTemplateRenderer renderer;

    private NoticeWording(String setName, Map<String, Object> structure, Map<String, Object> content, Locale locale) {
        this.structure = structure == null ? Map.of() : structure;
        this.content = content == null ? Map.of() : content;
        this.renderer = new NoticeTemplateRenderer(setName, locale);
    }

    public static NoticeWording of(String setName, Map<String, Object> structure, Map<String, Object> content, Locale locale) {
        return new NoticeWording(setName, structure, content, locale);
    }

    public String text(NoticeText text, String... codeParts) {
        return renderer.text(content, text.key(codeParts));
    }

    public boolean has(NoticeText text, String... codeParts) {
        return NoticeTemplateRenderer.isPresent(text.key(codeParts), content.get(text.key(codeParts)));
    }

    /**
     * The text with its blanks filled. Only the blanks {@link NoticeText} allows in it are, so a set that passed the
     * release check and one that didn't are told apart the same way here.
     */
    public String render(NoticeText text, Map<String, String> values, String... codeParts) {
        Map<String, String> fillable = new HashMap<>(values);
        fillable.keySet().retainAll(text.blanks());
        return renderer.render(text.key(codeParts), text(text, codeParts), fillable);
    }

    public String joinOr(List<String> parts) {
        return renderer.joinOr(parts, content);
    }

    public String joinAnd(List<String> parts) {
        return renderer.joinAnd(parts, content);
    }

    public String joinList(List<String> parts) {
        return renderer.joinList(parts, content);
    }

    /**
     * A category's attribute in the set's structure ({@code conditionsJoin}), or null.
     */
    public Object categoryAttribute(String category, String attribute) {
        if (!(structure.get(ConsentNoticeCodeCatalogue.CATEGORIES) instanceof Map<?, ?> categories)) return null;
        if (!(categories.get(category) instanceof Map<?, ?> attributes)) return null;
        return attributes.get(attribute);
    }

    public Locale locale() {
        return renderer.locale();
    }

    public String setName() {
        return renderer.setName();
    }
}
