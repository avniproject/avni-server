package org.avni.server.service.consent;

import org.avni.server.util.BadRequestError;

import java.util.List;

/**
 * A notice save refused item by item: the message lists every problem, and {@link #getProblems()} names the element
 * and field of each, for the screen to show beside the field.
 */
public class NoticeSaveRefused extends BadRequestError {
    private final List<NoticeSaveResult.NoticeProblem> problems;

    public NoticeSaveRefused(NoticeSaveResult result) {
        super("%s", "The notice can't be saved: " + String.join("; ", result.problemSummaries()));
        this.problems = result.problems();
    }

    public List<NoticeSaveResult.NoticeProblem> getProblems() {
        return problems;
    }
}
