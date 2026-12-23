package org.avni.server.service.abdm;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.domain.Individual;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.domain.factory.txn.SubjectBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.abdm.hip.AbdmRequestException;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestGroupService;
import org.avni.server.service.builder.TestSubjectService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

// Which patients the signed-in user may see on the ABDM screens, against Postgres: those of the subject types their groups
// may view. The list's rule and the one patient's rule are the same.
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
@Transactional
public class AbdmSubjectAccessIntegrationTest extends AbstractControllerIntegrationTest {
    @Autowired
    private AbdmSubjectAccess subjectAccess;
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestGroupService testGroupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestSubjectService testSubjectService;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TestDataSetupService.TestOrganisationData organisation;
    private TestDataSetupService.TestCatchmentData catchment;
    private SubjectType viewable;
    private SubjectType other;

    @Override
    @Before
    public void setUp() throws Exception {
        super.setUp();
        organisation = testDataSetupService.setupOrganisation("abdmsubjectaccess");
        catchment = testDataSetupService.setupACatchment();
        viewable = subjectType("Patient");
        other = subjectType("Family member");
        setUser(organisation.getUser2().getUsername());
    }

    @Test
    public void onlyTheSubjectTypesTheUserMayViewAreListed_andAPatientOfAnotherIsRefused() {
        testGroupService.giveViewSubjectPrivilegeTo(organisation.getGroup(), viewable);
        Individual patient = subject(viewable);
        Individual hidden = subject(other);

        assertEquals(Set.of(viewable.getId()), subjectAccess.viewableSubjectTypeIds());
        subjectAccess.requireViewable(patient.getUuid());
        assertThrows(AvniAccessException.class, () -> subjectAccess.requireViewable(hidden.getUuid()));
    }

    @Test
    public void aUserWhoMayViewNoSubjectTypeSeesNone() {
        Individual patient = subject(viewable);

        assertEquals(Set.of(), subjectAccess.viewableSubjectTypeIds());
        assertThrows(AvniAccessException.class, () -> subjectAccess.requireViewable(patient.getUuid()));
    }

    // A deleted group's grants no longer count, in the list as for one patient.
    @Test
    public void aGrantOfADeletedGroupCountsForNeither() {
        testGroupService.giveViewSubjectPrivilegeTo(organisation.getGroup(), viewable);
        Individual patient = subject(viewable);
        jdbcTemplate.update("update groups set is_voided = true where id = ?", organisation.getGroup().getId());

        assertEquals(Set.of(), subjectAccess.viewableSubjectTypeIds());
        assertThrows(AvniAccessException.class, () -> subjectAccess.requireViewable(patient.getUuid()));
    }

    @Test
    public void aGroupWithEveryPrivilegeSeesEverySubjectType() {
        jdbcTemplate.update("update groups set has_all_privileges = true where id = ?", organisation.getGroup().getId());

        assertTrue(subjectAccess.viewableSubjectTypeIds().containsAll(List.of(viewable.getId(), other.getId())));
        subjectAccess.requireViewable(subject(other).getUuid());
    }

    @Test
    public void aPatientWhoIsNotThereIsNotFound() {
        AbdmRequestException e = assertThrows(AbdmRequestException.class, () -> subjectAccess.requireViewable("no-such-subject"));

        assertEquals(HttpStatus.NOT_FOUND, e.getStatus());
    }

    private SubjectType subjectType(String name) {
        return testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setUuid(name).setName(name).build());
    }

    private Individual subject(SubjectType type) {
        return testSubjectService.save(new SubjectBuilder().withMandatoryFieldsForNewEntity().withSubjectType(type)
                .withLocation(catchment.getAddressLevel1()).build());
    }
}
