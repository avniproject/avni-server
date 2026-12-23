package org.avni.server.service.consent;

import org.avni.server.domain.Locale;

import java.util.List;
import java.util.Map;
import java.util.Optional;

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

    public String text(String key) {
        return renderer.text(content, key);
    }

    public Optional<String> optionalText(String key) {
        Object value = content.get(key);
        return value instanceof String text && !text.isBlank() ? Optional.of(text) : Optional.empty();
    }

    /**
     * The text under {@code key} with its blanks filled.
     */
    public String render(String key, Map<String, String> values) {
        return renderer.render(key, text(key), values);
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
     * A tag's attribute in the set's structure ({@code group}, {@code disclosure}), or null.
     */
    public Object tagAttribute(String tag, String attribute) {
        if (!(structure.get(ConsentNoticeCodeCatalogue.TAGS) instanceof Map<?, ?> tags)) return null;
        if (!(tags.get(tag) instanceof Map<?, ?> attributes)) return null;
        return attributes.get(attribute);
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
