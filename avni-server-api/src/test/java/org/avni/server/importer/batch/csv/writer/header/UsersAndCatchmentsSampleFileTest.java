package org.avni.server.importer.batch.csv.writer.header;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.junit.Test;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

// The stored sample file is the one every organisation had before ABHA: its header carries no ABHA column.
public class UsersAndCatchmentsSampleFileTest {
    private List<CSVRecord> sampleRows() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/bulkuploads/sample/usersAndCatchments.csv");
             CSVParser parser = CSVFormat.DEFAULT.parse(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            return parser.getRecords();
        }
    }

    // The ABHA column is added when the file is served, and only for an organisation with ABHA on (ImportService).
    @Test
    public void headerRowIsEveryHeaderButTheAbhaHealthFacilityColumn() throws Exception {
        CSVRecord header = sampleRows().get(0);
        List<String> expected = Arrays.stream(new UsersAndCatchmentsHeaders().getAllHeaders())
                .filter(name -> !name.equals(UsersAndCatchmentsHeaders.ABHA_HEALTH_FACILITY_ID)).toList();
        assertEquals(expected, header.toList());
    }
}
