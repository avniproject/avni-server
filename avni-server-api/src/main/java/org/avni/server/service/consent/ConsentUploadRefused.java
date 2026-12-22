package org.avni.server.service.consent;

/**
 * A consent or withdrawal from a phone that can't be stored, with the sentence the phone's sync error shows. Only a
 * record without its save time, or one naming a person, notice or consent the server doesn't have.
 */
public class ConsentUploadRefused extends RuntimeException {
    public ConsentUploadRefused(String message) {
        super(message);
    }
}
