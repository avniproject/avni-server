package org.avni.server.web.customimpl;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.junit.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlMergeMode;

import static org.assertj.core.api.Assertions.assertThat;

// Happy-path smoke tests only. TODO: cover status filter, locationUuid subtree,
// pagination, 4xx responses, multi-org RLS isolation, and voided exclusion once
// AddressLevel/Catchment/Encounter fixtures are in place.
@Sql(value = {"/test-data.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class CustomImplControllerIntegrationTest extends AbstractControllerIntegrationTest {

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
}
