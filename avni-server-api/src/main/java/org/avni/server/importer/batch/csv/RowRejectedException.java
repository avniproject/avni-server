package org.avni.server.importer.batch.csv;

/*
Throw this exception when a row cannot be uploaded because of what is in the file. The uploader sees the message in the error file and it is not sent to Bugsnag.
It is unchecked because the writers run in their own transactions, which Spring commits rather than rolls back on a checked exception.
 */
public class RowRejectedException extends RuntimeException {
    public RowRejectedException(String message) {
        super(message);
    }
}
