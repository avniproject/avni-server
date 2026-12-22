package org.avni.server.service.consent;

/** One line of the change list. elementUuid is the purpose or recipient, or null for a notice-level change. */
public record NoticeChange(String kind, String elementUuid, boolean needsFreshConsent, String text) {
}
