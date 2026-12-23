package org.avni.server.service.consent;

import java.util.List;

/**
 * One section of a notice: an optional heading, its paragraphs, then its list items. Plain text only.
 */
public record NoticeSection(String heading, List<String> paragraphs, List<String> items) {
    public NoticeSection {
        paragraphs = paragraphs == null ? List.of() : List.copyOf(paragraphs);
        items = items == null ? List.of() : List.copyOf(items);
    }
}
