package org.avni.server.service.consent;

import org.avni.server.domain.Locale;
import org.avni.server.util.BadRequestError;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fills the named blanks ({@code {{org}}}) in one language of an Avni wording set, and joins lists with that language's
 * own words. Plain string work: no template engine, no markup. A blank the server doesn't know, or one it has no value
 * for in that piece of wording, refuses the whole notice with the set, the language, the blank and the key.
 */
public class NoticeTemplateRenderer {
    public static final Set<String> KNOWN = Set.of("org", "staff", "type", "label", "conditions", "forms", "dataItems",
            "recipientNames", "recipientPurposes", "retentionPeriod", "unit", "trigger", "channels", "effect", "replyDays", "first", "last");
    public static final String JOIN_OR = "list.join.or";
    public static final String JOIN_AND = "list.join.and";
    public static final String SEPARATOR = "list.separator";
    private static final Pattern BLANK = Pattern.compile("\\{\\{([^{}]*)}}");

    private final String setName;
    private final Locale locale;

    public NoticeTemplateRenderer(String setName, Locale locale) {
        this.setName = setName;
        this.locale = locale;
    }

    /**
     * The template with every blank filled from {@code values}. {@code key} is where the template comes from, for the
     * refusal. Values are written as they are: a value is never filled in turn.
     */
    public String render(String key, String template, Map<String, String> values) {
        Matcher matcher = BLANK.matcher(template);
        StringBuilder text = new StringBuilder();
        while (matcher.find()) {
            String name = matcher.group(1);
            if (!KNOWN.contains(name))
                throw new BadRequestError("Avni's wording set %s (%s) uses {{%s}} in %s, which the server doesn't know how to fill", setName, locale, name, key);
            String value = values.get(name);
            if (value == null)
                throw new BadRequestError("Avni's wording set %s (%s) uses {{%s}} in %s, which can't be filled there", setName, locale, name, key);
            matcher.appendReplacement(text, Matcher.quoteReplacement(value));
        }
        matcher.appendTail(text);
        String rest = BLANK.matcher(template).replaceAll("");
        if (rest.contains("{{") || rest.contains("}}"))
            throw new BadRequestError("Avni's wording set %s (%s) has a blank in %s that isn't written as {{name}}", setName, locale, key);
        return text.toString();
    }

    /**
     * "A", "A or B", "A, B or C", with the language's {@value #JOIN_OR} and {@value #SEPARATOR}. Empty for none.
     */
    public String joinOr(List<String> parts, Map<String, Object> content) {
        return joinLast(JOIN_OR, parts, content);
    }

    /**
     * "A", "A and B", "A, B and C", with the language's {@value #JOIN_AND} and {@value #SEPARATOR}. Empty for none.
     */
    public String joinAnd(List<String> parts, Map<String, Object> content) {
        return joinLast(JOIN_AND, parts, content);
    }

    private String joinLast(String joinKey, List<String> parts, Map<String, Object> content) {
        if (parts.isEmpty()) return "";
        if (parts.size() == 1) return parts.get(0);
        String first = String.join(text(content, SEPARATOR), parts.subList(0, parts.size() - 1));
        return render(joinKey, text(content, joinKey), Map.of("first", first, "last", parts.get(parts.size() - 1)));
    }

    /**
     * "A, B, C", with the language's {@value #SEPARATOR}: for lists where every item applies.
     */
    public String joinList(List<String> parts, Map<String, Object> content) {
        if (parts.size() < 2) return parts.isEmpty() ? "" : parts.get(0);
        return String.join(text(content, SEPARATOR), parts);
    }

    /**
     * The text under {@code key}; a missing or blank one refuses, naming it. A separator may be only spaces.
     */
    String text(Map<String, Object> content, String key) {
        Object value = content == null ? null : content.get(key);
        if (!isPresent(key, value)) throw new BadRequestError("Avni's wording set %s has no %s text for %s", setName, locale, key);
        return (String) value;
    }

    /**
     * Whether the value is a text for the key: a separator may be only spaces, anything else may not.
     */
    static boolean isPresent(String key, Object value) {
        return value instanceof String text && (SEPARATOR.equals(key) ? !text.isEmpty() : !text.isBlank());
    }

    public String setName() {
        return setName;
    }

    public Locale locale() {
        return locale;
    }
}
