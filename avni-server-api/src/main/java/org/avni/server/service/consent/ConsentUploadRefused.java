package org.avni.server.service.consent;

/**
 * A consent or withdrawal from a phone that can't be stored, with the sentence the phone's sync error shows. Only what
 * a phone can't send: a record without its save time, one naming a person, notice or consent the server doesn't have,
 * a withdrawal naming another person's consent, or a record for a subject that isn't a person.
 */
public class ConsentUploadRefused extends RuntimeException {
    public ConsentUploadRefused(String message) {
        super(message);
    }
}
