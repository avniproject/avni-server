package org.avni.server.web.customimpl;

import com.fasterxml.jackson.databind.JsonNode;
import org.avni.server.common.AbstractControllerIntegrationTest;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlMergeMode;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

// Not covered here: a second page, a patient in a place below the chosen one, and multi-org isolation.
@Sql(value = {"/test-data.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class CustomImplControllerIntegrationTest extends AbstractControllerIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @Override
    public void setUp() throws Exception {
        super.setUp();
        setUser("demo-user");
    }

    @Test
    public void catchmentLocationsReturns200ForSignedInUser() {
        ResponseEntity<String> response = template.getForEntity(
                base + "api/impl/catchmentLocations", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("nodes").contains("rootUuids");
    }

    @Test
    public void encountersWithLocationReturns400ForInvalidStatus() {
        ResponseEntity<String> response = template.getForEntity(
                base + "api/impl/encountersWithLocation?encounterType=Anything&status=garbage",
                String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    // tanuh-webapp PE-391: the clinician web app shows health workers' names, read by login.
    @Test
    public void userNamesReturnsTheNamesOfTheCallersOwnOrganisationsUsers() {
        ResponseEntity<String> response = template.getForEntity(
                base + "api/impl/userNames?usernames=demouser@demo&usernames=demo-user-2", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo("{\"demouser@demo\":\"Demo User\",\"demo-user-2\":\"demo-user-2\"}");
    }

    @Test
    public void userNamesLeavesOutAnotherOrganisationsUserAndAnUnknownLogin() {
        ResponseEntity<String> response = template.getForEntity(
                base + "api/impl/userNames?usernames=a-demo-admin&usernames=nobody@demo&usernames=demouser@demo", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo("{\"demouser@demo\":\"Demo User\"}");
    }

    // Org 1 is org 2's parent, so the users policy shows its users to org 2's role: only the service's own
    // organisation filter leaves this one out. A voided worker still saved their screenings, so their name is kept.
    @Test
    @SqlMergeMode(SqlMergeMode.MergeMode.MERGE)
    @Sql(statements = {
            "INSERT INTO users (id, username, uuid, organisation_id, operating_individual_scope, is_org_admin, name) VALUES (900, 'parent-org-user', 'c3b4b0a6-5d2e-4a43-9a51-2f1f0f4e9a01', 1, 'None', false, 'Parent Org User')",
            "INSERT INTO users (id, username, uuid, organisation_id, operating_individual_scope, is_org_admin, name, is_voided, catchment_id) VALUES (901, 'left-worker@demo', 'c3b4b0a6-5d2e-4a43-9a51-2f1f0f4e9a02', 2, 'ByCatchment', false, 'Left Worker', true, 2)"
    }, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
    public void userNamesLeavesOutAParentOrganisationsUserAndKeepsAVoidedOne() {
        ResponseEntity<String> response = template.getForEntity(
                base + "api/impl/userNames?usernames=parent-org-user&usernames=left-worker@demo", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo("{\"left-worker@demo\":\"Left Worker\"}");
    }

    @Test
    public void userNamesReturns400ForMoreThan100Logins() {
        StringBuilder query = new StringBuilder("api/impl/userNames?usernames=u0");
        for (int i = 1; i <= 100; i++) query.append("&usernames=u").append(i);
        ResponseEntity<String> response = template.getForEntity(base + query.toString(), String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    public void userNamesReturns400WithoutLogins() {
        ResponseEntity<String> response = template.getForEntity(base + "api/impl/userNames", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    public void encountersWithLocationReturns404ForUnknownEncounterType() {
        ResponseEntity<String> response = template.getForEntity(
                base + "api/impl/encountersWithLocation?encounterType=DefinitelyDoesNotExist",
                String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // avniproject/avni-server#1159 (PE-412): deleting a patient voids only the individual, so its visits stay live.
    private static final String GP1 = "04c419a4-4fbe-4d54-b4d2-8e669f0e47a4";
    private static final String LIVE_PATIENT = "00000000-0000-4000-8000-1159000000a1";
    private static final String DELETED_PATIENT = "00000000-0000-4000-8000-1159000000a2";
    // test-data.sql gives GP1 no type, and the response keys a place by its type name.
    private static final String VILLAGE_TYPE_UUID = "00000000-0000-4000-8000-1159000000c1";
    private static final String VILLAGE_TYPE = "INSERT INTO address_level_type (uuid, name, organisation_id, version, level, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time) VALUES ('00000000-0000-4000-8000-1159000000c1', 'Village', 2, 1, 1, 1, 1, now(), now())";
    private static final String GP1_IS_A_VILLAGE = "UPDATE address_level SET type_id = (select id from address_level_type where uuid = '" + VILLAGE_TYPE_UUID + "') WHERE uuid = '" + GP1 + "'";
    private static final String LIVE_ENCOUNTER = "00000000-0000-4000-8000-1159000000b1";
    private static final String DELETED_PATIENTS_ENCOUNTER = "00000000-0000-4000-8000-1159000000b2";
    private static final String DELETED_ENCOUNTER = "00000000-0000-4000-8000-1159000000b3";
    private static final String PATIENT_PREFIX = "INSERT INTO individual (uuid, address_id, version, date_of_birth, date_of_birth_verified, first_name, last_name, gender_id, organisation_id, subject_type_id, observations, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time, is_voided) VALUES ('";
    private static final String PATIENT_SUFFIX = ", 3, 1, current_timestamp, FALSE, 'Patient', 'X', 2, 2, (select id from subject_type where name = 'Individual'), '{}'::jsonb, 1, 1, now(), now(), ";
    private static final String LIVE_PATIENT_ROW = PATIENT_PREFIX + LIVE_PATIENT + "'" + PATIENT_SUFFIX + "FALSE)";
    private static final String DELETED_PATIENT_ROW = PATIENT_PREFIX + DELETED_PATIENT + "'" + PATIENT_SUFFIX + "TRUE)";
    private static final String ENCOUNTER_PREFIX = "INSERT INTO encounter (organisation_id, individual_id, encounter_type_id, observations, encounter_date_time, earliest_visit_date_time, max_visit_date_time, uuid, version, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time, address_id, is_voided) VALUES (2, (select id from individual where uuid = '";
    private static final String ENCOUNTER_MIDDLE = "'), (select id from encounter_type where name = 'Sample Encounter Type'), '{}'::jsonb, ";
    private static final String SCHEDULED = "NULL, now(), now() + interval '7 days', '";
    private static final String COMPLETED = "now(), NULL, NULL, '";
    private static final String ENCOUNTER_END = "', 1, 1, 1, now(), now(), 3, ";
    private static final String SCHEDULED_ON_LIVE = ENCOUNTER_PREFIX + LIVE_PATIENT + ENCOUNTER_MIDDLE + SCHEDULED + LIVE_ENCOUNTER + ENCOUNTER_END + "FALSE)";
    private static final String SCHEDULED_ON_DELETED = ENCOUNTER_PREFIX + DELETED_PATIENT + ENCOUNTER_MIDDLE + SCHEDULED + DELETED_PATIENTS_ENCOUNTER + ENCOUNTER_END + "FALSE)";
    private static final String COMPLETED_ON_LIVE = ENCOUNTER_PREFIX + LIVE_PATIENT + ENCOUNTER_MIDDLE + COMPLETED + LIVE_ENCOUNTER + ENCOUNTER_END + "FALSE)";
    private static final String COMPLETED_ON_DELETED = ENCOUNTER_PREFIX + DELETED_PATIENT + ENCOUNTER_MIDDLE + COMPLETED + DELETED_PATIENTS_ENCOUNTER + ENCOUNTER_END + "FALSE)";
    private static final String DELETED_SCHEDULED_ON_LIVE = ENCOUNTER_PREFIX + LIVE_PATIENT + ENCOUNTER_MIDDLE + SCHEDULED + DELETED_ENCOUNTER + ENCOUNTER_END + "TRUE)";

    private static final String REFERRAL_CONCEPT = "00000000-0000-4000-8000-1159000000d1";
    private static final String LIVE_REFERRAL_ENCOUNTER = "00000000-0000-4000-8000-1159000000b4";
    private static final String DELETED_REFERRAL_ENCOUNTER = "00000000-0000-4000-8000-1159000000b5";
    // A completed visit whose observations name GP1 under REFERRAL_CONCEPT, the referral facility the filter goes by.
    private static String referredToGp1(String patient, String encounterUuid) {
        return ENCOUNTER_PREFIX + patient + "'), (select id from encounter_type where name = 'Sample Encounter Type'), '{\"" + REFERRAL_CONCEPT + "\": \"" + GP1 + "\"}'::jsonb, "
                + COMPLETED + encounterUuid + ENCOUNTER_END + "FALSE)";
    }

    private JsonNode getEncounters(String query) throws Exception {
        ResponseEntity<String> response = template.getForEntity(
                base + "api/impl/encountersWithLocation?encounterType=Sample Encounter Type&" + query, String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        return mapper.readTree(response.getBody());
    }

    private static List<String> encounterUuids(JsonNode page) {
        List<String> uuids = new ArrayList<>();
        page.get("content").forEach(row -> uuids.add(row.get("encounterUuid").asText()));
        return uuids;
    }

    private static boolean subjectVoided(JsonNode page, String encounterUuid) {
        for (JsonNode row : page.get("content")) {
            if (row.get("encounterUuid").asText().equals(encounterUuid)) return row.get("subject").get("voided").asBoolean();
        }
        throw new AssertionError("no row for " + encounterUuid);
    }

    @Test
    @SqlMergeMode(SqlMergeMode.MergeMode.MERGE)
    @Sql(statements = {VILLAGE_TYPE, GP1_IS_A_VILLAGE, LIVE_PATIENT_ROW, DELETED_PATIENT_ROW, SCHEDULED_ON_LIVE, SCHEDULED_ON_DELETED}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
    public void encountersWithLocationLeavesOutTheBookedReviewsOfADeletedPatient() throws Exception {
        JsonNode page = getEncounters("status=scheduled&size=1");
        assertThat(encounterUuids(page)).containsExactly(LIVE_ENCOUNTER);
        assertThat(page.get("totalElements").asInt()).isEqualTo(1);
        assertThat(subjectVoided(page, LIVE_ENCOUNTER)).isFalse();
    }

    @Test
    @SqlMergeMode(SqlMergeMode.MergeMode.MERGE)
    @Sql(statements = {VILLAGE_TYPE, GP1_IS_A_VILLAGE, LIVE_PATIENT_ROW, DELETED_PATIENT_ROW, COMPLETED_ON_LIVE, COMPLETED_ON_DELETED}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
    public void encountersWithLocationKeepsTheCompletedReviewsOfADeletedPatientAndMarksThem() throws Exception {
        JsonNode page = getEncounters("status=completed&locationUuid=" + GP1);
        assertThat(encounterUuids(page)).containsExactlyInAnyOrder(LIVE_ENCOUNTER, DELETED_PATIENTS_ENCOUNTER);
        assertThat(page.get("totalElements").asInt()).isEqualTo(2);
        assertThat(subjectVoided(page, DELETED_PATIENTS_ENCOUNTER)).isTrue();
        assertThat(subjectVoided(page, LIVE_ENCOUNTER)).isFalse();
    }

    @Test
    @SqlMergeMode(SqlMergeMode.MergeMode.MERGE)
    @Sql(statements = {VILLAGE_TYPE, GP1_IS_A_VILLAGE, LIVE_PATIENT_ROW, SCHEDULED_ON_LIVE, DELETED_SCHEDULED_ON_LIVE}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
    public void encountersWithLocationStillLeavesOutADeletedReview() throws Exception {
        JsonNode page = getEncounters("status=scheduled&locationUuid=" + GP1);
        assertThat(encounterUuids(page)).containsExactly(LIVE_ENCOUNTER);
    }

    @Test
    @SqlMergeMode(SqlMergeMode.MergeMode.MERGE)
    @Sql(statements = {VILLAGE_TYPE, GP1_IS_A_VILLAGE, LIVE_PATIENT_ROW, DELETED_PATIENT_ROW, SCHEDULED_ON_LIVE, SCHEDULED_ON_DELETED}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
    public void encountersWithLocationLeavesOutADeletedPatientsBookedReviewUnderAPlaceFilter() throws Exception {
        JsonNode page = getEncounters("status=scheduled&size=1&locationUuid=" + GP1);
        assertThat(encounterUuids(page)).containsExactly(LIVE_ENCOUNTER);
        assertThat(page.get("totalElements").asInt()).isEqualTo(1);
    }

    @Test
    @SqlMergeMode(SqlMergeMode.MergeMode.MERGE)
    @Sql(statements = {VILLAGE_TYPE, GP1_IS_A_VILLAGE, LIVE_PATIENT_ROW, DELETED_PATIENT_ROW, SCHEDULED_ON_LIVE, SCHEDULED_ON_DELETED}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
    public void encountersWithLocationListsARestoredPatientsBookedReviewAgain() throws Exception {
        assertThat(encounterUuids(getEncounters("status=scheduled"))).containsExactly(LIVE_ENCOUNTER);
        // JdbcTemplate (autowired above) commits at once, so the server thread sees it.
        jdbc.update("UPDATE individual SET is_voided = false WHERE uuid = ?", DELETED_PATIENT);
        JsonNode page = getEncounters("status=scheduled");
        assertThat(encounterUuids(page)).containsExactlyInAnyOrder(LIVE_ENCOUNTER, DELETED_PATIENTS_ENCOUNTER);
        assertThat(page.get("totalElements").asInt()).isEqualTo(2);
        assertThat(subjectVoided(page, DELETED_PATIENTS_ENCOUNTER)).isFalse();
    }

    @Test
    @SqlMergeMode(SqlMergeMode.MergeMode.MERGE)
    @Sql(statements = {VILLAGE_TYPE, GP1_IS_A_VILLAGE, LIVE_PATIENT_ROW, DELETED_PATIENT_ROW, SCHEDULED_ON_LIVE, SCHEDULED_ON_DELETED}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
    public void encountersWithLocationLeavesOutADeletedPatientsBookedReviewUnderTheReferralFilter() throws Exception {
        jdbc.update(referredToGp1(LIVE_PATIENT, LIVE_REFERRAL_ENCOUNTER));
        jdbc.update(referredToGp1(DELETED_PATIENT, DELETED_REFERRAL_ENCOUNTER));
        JsonNode page = getEncounters("status=scheduled&size=1&linkedEncounterType=Sample Encounter Type"
                + "&linkedObservationConceptUuid=" + REFERRAL_CONCEPT + "&linkedLocationUuid=" + GP1);
        assertThat(encounterUuids(page)).containsExactly(LIVE_ENCOUNTER);
        assertThat(page.get("totalElements").asInt()).isEqualTo(1);
    }

    @Test
    @SqlMergeMode(SqlMergeMode.MergeMode.MERGE)
    @Sql(statements = {VILLAGE_TYPE, GP1_IS_A_VILLAGE, LIVE_PATIENT_ROW, DELETED_PATIENT_ROW, SCHEDULED_ON_LIVE, SCHEDULED_ON_DELETED}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
    public void encountersWithLocationKeepsADeletedPatientsBookedReviewUnderStatusAll() throws Exception {
        JsonNode page = getEncounters("status=all&locationUuid=" + GP1);
        assertThat(encounterUuids(page)).containsExactlyInAnyOrder(LIVE_ENCOUNTER, DELETED_PATIENTS_ENCOUNTER);
        assertThat(subjectVoided(page, DELETED_PATIENTS_ENCOUNTER)).isTrue();
    }
}
