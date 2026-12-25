package org.avni.server.service;

import org.avni.server.application.Subject;
import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.domain.User;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.builder.TestDataSetupService;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.Assert.assertTrue;

@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
@Transactional
public class FastSyncKeyServiceIntegrationTest extends AbstractControllerIntegrationTest {
    @Autowired
    private FastSyncKeyService fastSyncKeyService;
    @Autowired
    private SubjectTypeRepository subjectTypeRepository;
    @Autowired
    private TestDataSetupService testDataSetupService;

    // An uploaded bundle can leave an organisation with more than one non-voided User subject type.
    // That must read as "filters per user", not blow up the fast sync exists check with a 500.
    @Test
    public void twoUserSubjectTypesInAnOrganisationMeanPerUserWithoutThrowing() {
        User user = testDataSetupService.setupOrganisation().getUser();
        setUser(user);
        subjectTypeRepository.save(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity()
                .setType(Subject.User).setName("User one").build());
        subjectTypeRepository.save(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity()
                .setType(Subject.User).setName("User two").build());

        assertTrue(fastSyncKeyService.isPerUser(user));
    }
}
