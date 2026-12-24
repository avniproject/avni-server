package org.avni.server.importer.batch.csv;

import org.avni.server.domain.ValidationException;
import org.avni.server.importer.batch.model.Row;
import org.avni.server.service.BulkUploadS3Service;
import org.avni.server.util.BugsnagReporter;
import org.junit.Before;
import org.junit.Test;
import org.springframework.batch.item.file.FlatFileParseException;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.File;
import java.nio.file.Files;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.*;

public class ErrorFileWriterListenerTest {
    private ErrorFileWriterListener listener;
    private BugsnagReporter bugsnagReporter;
    private File errorFile;

    @Before
    public void setUp() throws Exception {
        errorFile = File.createTempFile("errorFileWriterListenerTest", ".csv");
        errorFile.deleteOnExit();
        BulkUploadS3Service bulkUploadS3Service = mock(BulkUploadS3Service.class);
        when(bulkUploadS3Service.getLocalErrorFile("job-uuid")).thenReturn(errorFile);
        bugsnagReporter = mock(BugsnagReporter.class);
        listener = new ErrorFileWriterListener(bulkUploadS3Service, bugsnagReporter);
        ReflectionTestUtils.setField(listener, "uuid", "job-uuid");
    }

    @Test
    public void readSkipWritesTheRawLineAndUnwrappedCauseToTheErrorFile() throws Exception {
        FlatFileParseException parseException = new FlatFileParseException("Parsing error at line: 3",
                new RuntimeException("Column(s) 2 have values but no header"), "v1,v2,v3", 3);

        listener.onSkipInRead(parseException);

        List<String> lines = Files.readAllLines(errorFile.toPath());
        assertEquals(1, lines.size());
        assertEquals("v1,v2,v3,\"Column(s) 2 have values but no header\"", lines.get(0));
    }

    @Test
    public void aQuoteInTheFailureMessageIsEscapedSoTheRowDoesNotShift() throws Exception {
        FlatFileParseException parseException = new FlatFileParseException("Parsing error at line: 3",
                new RuntimeException("Unknown header \"School Name\" in file"), "v1,v2,v3", 3);

        listener.onSkipInRead(parseException);

        List<String> lines = Files.readAllLines(errorFile.toPath());
        assertEquals("v1,v2,v3,\"Unknown header \"\"School Name\"\" in file\"", lines.get(0));
    }

    @Test
    public void aFailureWithNoMessageLeavesTheCellEmptyRatherThanSayingNull() throws Exception {
        FlatFileParseException parseException = new FlatFileParseException("Parsing error at line: 3",
                new RuntimeException((String) null), "v1,v2,v3", 3);

        listener.onSkipInRead(parseException);

        List<String> lines = Files.readAllLines(errorFile.toPath());
        assertEquals("v1,v2,v3,\"\"", lines.get(0));
    }

    @Test
    public void readSkipsReportToBugsnagOncePerExecution() {
        FlatFileParseException parseException = new FlatFileParseException("Parsing error",
                new RuntimeException("Column(s) 2 have values but no header"), "v1,v2", 3);

        listener.onSkipInRead(parseException);
        listener.onSkipInRead(parseException);

        verify(bugsnagReporter, times(1)).logAndReportToBugsnag(any());
    }

    @Test
    public void aRowRejectedForWhatIsInTheFileIsWrittenToTheErrorFileAndNotSentToBugsnag() throws Exception {
        listener.onSkipInWrite(row("v1"), new ValidationException("'Address' not found"));
        listener.onSkipInWrite(row("v2"), new org.avni.server.web.validation.ValidationException("Invalid phone number"));
        listener.onSkipInWrite(row("v3"), new RowRejectedException("Unknown headers"));

        List<String> lines = Files.readAllLines(errorFile.toPath());
        assertEquals(3, lines.size());
        assertTrue(lines.get(0).endsWith(",\"'Address' not found\""));
        assertTrue(lines.get(1).endsWith(",\"Invalid phone number\""));
        assertTrue(lines.get(2).endsWith(",\"Unknown headers\""));
        verifyNoInteractions(bugsnagReporter);
    }

    @Test
    public void unexpectedErrorsAreSentToBugsnagOncePerExecutionAndAllWrittenToTheErrorFile() throws Exception {
        NullPointerException first = new NullPointerException("first");

        listener.onSkipInWrite(row("v1"), first);
        listener.onSkipInWrite(row("v2"), new IllegalStateException("second"));

        assertEquals(2, Files.readAllLines(errorFile.toPath()).size());
        verify(bugsnagReporter, times(1)).logAndReportToBugsnag(any());
        verify(bugsnagReporter).logAndReportToBugsnag(first);
    }

    @Test
    public void aRejectedRowDoesNotUseUpTheReportForALaterUnexpectedError() {
        NullPointerException unexpected = new NullPointerException("unexpected");

        listener.onSkipInWrite(row("v1"), new ValidationException("'Address' not found"));
        listener.onSkipInWrite(row("v2"), unexpected);

        verify(bugsnagReporter, times(1)).logAndReportToBugsnag(unexpected);
    }

    @Test
    public void aRejectedReadLineDoesNotUseUpTheReportForALaterUnexpectedError() {
        NullPointerException unexpected = new NullPointerException("unexpected");

        listener.onSkipInRead(new FlatFileParseException("Parsing error", new RuntimeException("no header"), "v1,v2", 3));
        listener.onSkipInWrite(row("v2"), unexpected);

        verify(bugsnagReporter).logAndReportToBugsnag(unexpected);
    }

    private Row row(String value) {
        return new Row(new String[]{"header"}, new String[]{value});
    }
}
