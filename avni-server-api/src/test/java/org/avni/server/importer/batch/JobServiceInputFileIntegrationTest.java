package org.avni.server.importer.batch;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.domain.User;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.builder.TestDataSetupService;
import org.junit.Before;
import org.junit.Test;
import org.springframework.batch.core.JobParametersBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.jdbc.Sql;

import java.util.UUID;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class JobServiceInputFileIntegrationTest extends AbstractControllerIntegrationTest {
    private static final String KEY = "bulkuploads/input/example/file.csv";

    @Autowired
    private JobService jobService;
    @Autowired
    private JobRepository jobRepository;
    @Autowired
    private TestDataSetupService testDataSetupService;

    private String organisationUuid;
    private User user;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        testDataSetupService.setupOrganisation();
        organisationUuid = UserContextHolder.getOrganisation().getUuid();
        user = UserContextHolder.getUser();
    }

    @Test
    public void findsAnUploadOfTheUserOrAColleague() throws Exception {
        assertEquals(KEY, jobService.getInputFileKey(createJob(organisationUuid, user.getId(), KEY)));
        assertEquals(KEY, jobService.getInputFileKey(createJob(organisationUuid, user.getId() + 1, KEY)));
    }

    @Test
    public void findsTheUsersOwnUploadMadeInAnotherOrganisation() throws Exception {
        assertEquals(KEY, jobService.getInputFileKey(createJob(UUID.randomUUID().toString(), user.getId(), KEY)));
    }

    @Test
    public void doesNotFindAnUploadOfAnotherOrganisation() throws Exception {
        String jobUuid = createJob(UUID.randomUUID().toString(), user.getId() + 1, KEY);
        assertThrows(EntityNotFoundException.class, () -> jobService.getInputFileKey(jobUuid));
    }

    @Test
    public void doesNotFindAJobWithoutAnInputFile() throws Exception {
        String jobUuid = createJob(organisationUuid, user.getId(), null);
        assertThrows(EntityNotFoundException.class, () -> jobService.getInputFileKey(jobUuid));
    }

    @Test
    public void doesNotFindAnUnknownJob() {
        assertThrows(EntityNotFoundException.class, () -> jobService.getInputFileKey(UUID.randomUUID().toString()));
    }

    private String createJob(String organisationUuid, Long userId, String s3Key) throws Exception {
        String jobUuid = UUID.randomUUID().toString();
        JobParametersBuilder parameters = new JobParametersBuilder()
                .addString("organisationUUID", organisationUuid)
                .addString("uuid", jobUuid)
                .addLong("userId", userId, false);
        if (s3Key != null) {
            parameters.addString("s3Key", s3Key, false);
        }
        jobRepository.createJobExecution("importJob", parameters.toJobParameters());
        return jobUuid;
    }
}
