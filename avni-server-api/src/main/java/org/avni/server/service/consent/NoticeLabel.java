package org.avni.server.service.consent;

import java.util.Comparator;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** A notice version label, year.major.minor, such as 2026.1.0. One parser for publishing and for suggesting. */
final class NoticeLabel {
    private static final Pattern LABEL = Pattern.compile("^(\\d{4})\\.(\\d+)\\.(\\d+)$");
    /** Orders parsed labels (year, major, minor), each number compared as a number. */
    static final Comparator<int[]> ORDER = Comparator.<int[]>comparingInt(label -> label[0])
            .thenComparingInt(label -> label[1]).thenComparingInt(label -> label[2]);

    private NoticeLabel() {
    }

    static Optional<int[]> parse(String label) {
        Matcher matcher = label == null ? null : LABEL.matcher(label);
        if (matcher == null || !matcher.matches()) return Optional.empty();
        try {
            return Optional.of(new int[]{Integer.parseInt(matcher.group(1)), Integer.parseInt(matcher.group(2)), Integer.parseInt(matcher.group(3))});
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
