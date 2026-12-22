package org.avni.server.service.consent;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Suggests the next label (year.major.minor) and whether people should consent again. The suggestion is always later
 * than every label the subject type has used, so it passes the publish check.
 * First publish: the current year, .1.0, ask people to consent again. After that, a change that needs fresh consent
 * raises the middle number and resets the last; a wording-only change raises the last. A new year starts at .1.0.
 */
public final class NoticeLabelSuggester {
    public record Suggestion(String label, boolean reconsent) {
    }

    private NoticeLabelSuggester() {
    }

    public static Suggestion suggest(List<String> usedLabels, String liveLabel, boolean anyFreshConsent, int currentYear) {
        List<String> known = new ArrayList<>(usedLabels);
        known.add(liveLabel);
        Optional<int[]> latest = known.stream().map(NoticeLabel::parse).flatMap(Optional::stream).max(NoticeLabel.ORDER);
        if (latest.isEmpty()) return new Suggestion(currentYear + ".1.0", true);
        int[] last = latest.get();
        if (currentYear > last[0]) return new Suggestion(currentYear + ".1.0", anyFreshConsent);
        String label = anyFreshConsent
                ? last[0] + "." + (last[1] + 1) + ".0"
                : last[0] + "." + last[1] + "." + (last[2] + 1);
        return new Suggestion(label, anyFreshConsent);
    }
}
