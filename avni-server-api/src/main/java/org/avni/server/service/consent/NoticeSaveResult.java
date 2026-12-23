package org.avni.server.service.consent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What the checks on a notice's parts found: problems stop a save; warnings (a retired code, a sentence with nothing
 * to fill it) are answered with the saved draft. Each names the element and the JSON field, so the screen can show it
 * beside the field.
 */
public class NoticeSaveResult {
    public static final String NOTICE = "notice";
    public static final String PURPOSE = "purpose";
    public static final String RECIPIENT = "recipient";

    public record NoticeProblem(String elementType, String elementUuid, String field, String message) {
    }

    public record NoticeWarning(String elementType, String elementUuid, String field, String code, String replacedBy, String message) {
    }

    private final List<NoticeProblem> problems = new ArrayList<>();
    private final List<String> problemSummaries = new ArrayList<>();
    private final List<NoticeWarning> warnings = new ArrayList<>();

    /**
     * @param elementLabel how the summary names the element, such as {@code Purpose "Screening"}; null for the notice
     */
    public void problem(String elementType, String elementUuid, String elementLabel, String field, String message) {
        problems.add(new NoticeProblem(elementType, elementUuid, field, message));
        problemSummaries.add(elementLabel == null ? message : elementLabel + ": " + lowerFirst(message));
    }

    public void warning(String elementType, String elementUuid, String elementLabel, String field, String code, String replacedBy, String message) {
        warnings.add(new NoticeWarning(elementType, elementUuid, field, code, replacedBy,
                elementLabel == null ? message : elementLabel + ": " + message));
    }

    public boolean hasProblems() {
        return !problems.isEmpty();
    }

    public List<NoticeProblem> problems() {
        return Collections.unmodifiableList(problems);
    }

    public List<String> problemSummaries() {
        return Collections.unmodifiableList(problemSummaries);
    }

    public List<NoticeWarning> warnings() {
        return Collections.unmodifiableList(warnings);
    }

    private static String lowerFirst(String message) {
        if (message == null || message.isEmpty() || message.startsWith("\"")) return message;
        // Keep a leading code or a proper noun as it is: only a plain sentence start is lowered.
        if (message.length() > 1 && Character.isUpperCase(message.charAt(1))) return message;
        return Character.toLowerCase(message.charAt(0)) + message.substring(1);
    }
}
