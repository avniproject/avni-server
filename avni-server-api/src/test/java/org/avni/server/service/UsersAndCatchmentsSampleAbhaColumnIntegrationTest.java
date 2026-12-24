package org.avni.server.service;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.OrganisationConfigRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.OrganisationConfig;
import org.avni.server.importer.batch.csv.writer.header.UsersAndCatchmentsHeaders;
import org.avni.server.service.builder.TestDataSetupService;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;

import java.io.StringReader;
import java.util.List;

import static org.junit.Assert.*;

// The Users and Catchments sample file shows the ABHA Health Facility ID column only to an organisation with ABHA on.
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
@Transactional
public class UsersAndCatchmentsSampleAbhaColumnIntegrationTest extends AbstractControllerIntegrationTest {
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private OrganisationConfigRepository organisationConfigRepository;
    @Autowired
    private ImportService importService;

    private List<CSVRecord> sampleFor(String organisationName, boolean abhaOn) throws Exception {
        TestDataSetupService.TestOrganisationData organisation = testDataSetupService.setupOrganisation(organisationName);
        OrganisationConfig config = organisationConfigRepository.findByOrganisationId(organisation.getOrganisationId());
        config.setSettings(new JsonObject().with("languages", List.of("en")).with("enableAbha", abhaOn));
        organisationConfigRepository.saveAndFlush(config);
        setUser(organisation.getUser());
        try (CSVParser parser = CSVFormat.DEFAULT.parse(new StringReader(importService.getSampleFile("usersAndCatchments")))) {
            return parser.getRecords();
        }
    }

    @Test
    public void withAbhaOffTheSampleHasNoAbhaColumn() throws Exception {
        List<CSVRecord> rows = sampleFor("sampleabhaoff", false);
        assertFalse(rows.get(0).toList().contains(UsersAndCatchmentsHeaders.ABHA_HEALTH_FACILITY_ID));
    }

    @Test
    public void withAbhaOnTheColumnIsLastAndEveryRowIsAsWideAsTheHeader() throws Exception {
        List<CSVRecord> rows = sampleFor("sampleabhaon", true);
        List<String> header = rows.get(0).toList();
        assertEquals(UsersAndCatchmentsHeaders.ABHA_HEALTH_FACILITY_ID, header.get(header.size() - 1));
        assertTrue(rows.get(1).get(header.size() - 1).contains("Eka health facility IDs"));
        for (CSVRecord row : rows) assertEquals("row " + row.getRecordNumber(), header.size(), row.size());
    }
}
