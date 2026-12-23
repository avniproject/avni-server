package org.avni.server.service.abdm.hiu;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.service.abdm.hip.AbdmRequestException;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

// Whose records the HIU screens open, against Postgres. A consent request names an ABHA address and no patient, so the
// patient is whoever holds that address: every one who does, or ever did, must be of a subject type the user may view.
// Subject KNOWN is of a type the user may view; STAFF is not.
@Sql(scripts = {"/test-data.sql"})
@Transactional
public class AbdmHiuPatientAccessIntegrationTest extends AbstractControllerIntegrationTest {
    private static final String KNOWN = "4378dce3-247e-4393-8dd5-032c6eb0a655";
    private static final String STAFF = "8d1e6f2a-0b7c-4e5d-a3f9-2c4b6e8a1d07";
    private static final long STAFF_TYPE = 90002L;
    private static final String NUMBER = "91000000000044";

    @Autowired
    private AbdmHiuConsentService consents;
    @Autowired
    private AbdmHiuDataService data;
    @Autowired
    private NamedParameterJdbcTemplate namedJdbc;
    private JdbcOperations jdbc;
    private List<Long> viewable;

    @Override
    @Before
    public void setUp() throws Exception {
        super.setUp();
        setUser("demo-user");
        jdbc = namedJdbc.getJdbcOperations();
        jdbc.update("insert into subject_type (id, uuid, name, organisation_id, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) " +
                "values (?, '2f7f3a52-0f0e-4c7a-8f3e-6a1c5d9b7e20', 'Staff member', 2, 1, 1, now(), now())", STAFF_TYPE);
        jdbc.update("insert into individual (uuid, address_id, version, date_of_birth, date_of_birth_verified, first_name, last_name, gender_id, organisation_id, " +
                "subject_type_id, observations, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) " +
                "values (?, 1, 1, current_timestamp, false, 'Asha', 'Kumari', 2, 2, ?, '{}'::jsonb, 1, 1, now(), now())", STAFF, STAFF_TYPE);
        viewable = List.of(jdbc.queryForObject("select subject_type_id from individual where uuid = ?", Long.class, KNOWN));
    }

    @Test
    public void aPatientTheUserMayViewIsNamedAndTheirRecordsOpen() {
        link(KNOWN, "91000000000043", "known@sbx");
        String request = request("known@sbx");

        assertEquals(false, row(request).get("patientHidden"));
        assertEquals("xx-xxxx-xxxx-0043", row(request).get("abhaNumber"));
        assertEquals(List.of(), data.records(request, viewable));
    }

    @Test
    public void aPersonWhoWasNeverRegisteredIsNotHidden() {
        String request = request("nobody@sbx");

        assertEquals(false, row(request).get("patientHidden"));
        assertEquals("nobody@sbx", row(request).get("abhaAddress"));
        assertEquals(List.of(), data.records(request, viewable));
    }

    // An ABHA address is only an answer on a form: typed on a patient the user may view, it must not open another's records.
    @Test
    public void theAddressOnASecondPatientTheUserMayViewOpensNothing() {
        link(KNOWN, null, "asha@sbx");
        link(STAFF, NUMBER, "asha@sbx");

        assertHidden(request("asha@sbx"));
    }

    @Test
    public void deletingThePatientOpensNothing() {
        link(STAFF, NUMBER, "asha@sbx");
        String request = request("asha@sbx");
        jdbc.update("update individual set is_voided = true where uuid = ?", STAFF);
        jdbc.update("update abha_link set is_voided = true where abha_number = ?", NUMBER);

        assertHidden(request);
    }

    // The link then holds the new address; what is left of the old one is the record of the ABHA being found.
    @Test
    public void changingThePatientsAddressOpensNothing() {
        link(STAFF, NUMBER, "asha.new@sbx");
        jdbc.update("insert into abha_event (uuid, organisation_id, subject_uuid, user_id, hip_id, action, route, abha_number, abha_address, occurred_at, " +
                "created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) " +
                "values (?, 2, ?, 1, 'hip-1', 'linked', 'verify', ?, 'asha@sbx', now(), 1, 1, now(), now())", UUID.randomUUID().toString(), STAFF, NUMBER);

        assertHidden(request("asha@sbx"));
    }

    // Every ABHA number has a default address, its 14 digits; a patient linked by number alone is asked for by it.
    @Test
    public void theNumbersDefaultAddressIsThePatientHoldingTheNumber() {
        link(STAFF, NUMBER, null);

        assertHidden(request(NUMBER + "@sbx"));
    }

    @Test
    public void everySpellingOfTheAddressIsThePatients() {
        link(STAFF, NUMBER, "asha.k@sbx");

        assertHidden(request("Asha.K@sbx"));
        assertHidden(request("asha.k@sbx"));
    }

    private void assertHidden(String requestUuid) {
        Map<String, Object> row = row(requestUuid);
        assertEquals(true, row.get("patientHidden"));
        assertNull(row.get("patientName"));
        assertNull(row.get("abhaNumber"));
        assertNull(row.get("abhaAddress"));
        AbdmRequestException e = assertThrows(AbdmRequestException.class, () -> data.records(requestUuid, viewable));
        assertEquals(HttpStatus.FORBIDDEN, e.getStatus());
    }

    private Map<String, Object> row(String requestUuid) {
        return consents.list(viewable).stream().filter(r -> requestUuid.equals(r.get("uuid"))).findFirst().orElseThrow();
    }

    private String request(String abhaAddress) {
        String uuid = UUID.randomUUID().toString();
        jdbc.update("insert into abdm_consent (uuid, organisation_id, role, abha_address, status) values (?, 2, 'HIU', ?, 'GRANTED')", uuid, abhaAddress);
        return uuid;
    }

    private void link(String subjectUuid, String number, String address) {
        jdbc.update("insert into abha_link (uuid, organisation_id, individual_id, abha_number, abha_address, created_by_id, last_modified_by_id, " +
                        "created_date_time, last_modified_date_time) values (?, 2, (select id from individual where uuid = ?), ?, ?, 1, 1, now(), now())",
                UUID.randomUUID().toString(), subjectUuid, number, address);
    }
}
