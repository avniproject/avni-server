package org.avni.server.service.consent;

import org.springframework.http.HttpStatus;

/**
 * A refused change to a subject type's consent switch: the status to answer with, and the sentence App Designer shows.
 */
public class ConsentSwitchRefused extends RuntimeException {
    private final HttpStatus status;

    public ConsentSwitchRefused(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus getStatus() {
        return status;
    }
}
