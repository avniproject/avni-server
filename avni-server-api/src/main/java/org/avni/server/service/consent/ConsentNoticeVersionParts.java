package org.avni.server.service.consent;

import org.avni.server.domain.consent.ConsentNoticeVersion;

import java.util.List;

/**
 * The parts of a notice version kept in other tables (purposes, recipients, retention, data items and their
 * translations). avniproject/avni-server#1140 implements this as a Spring bean; ConsentNoticeVersionService calls
 * every implementation it finds, and none until then.
 */
public interface ConsentNoticeVersionParts {
    /**
     * Copies every part of {@code from} into {@code to}, a new draft cloned from it, in the clone's transaction.
     * {@code to} is already saved, so it has its id. {@code from} is published and must not be changed.
     */
    void copyParts(ConsentNoticeVersion from, ConsentNoticeVersion to);

    /**
     * Why {@code draft} can't be published yet, one plain sentence each (for example "Add at least one purpose").
     * Empty when its parts are ready.
     */
    List<String> publishProblems(ConsentNoticeVersion draft);
}
