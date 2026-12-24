package org.avni.server.service.builder;

import org.avni.server.dao.ImplementationRepository;
import org.avni.server.dao.OrganisationRepository;
import org.avni.server.dao.UserRepository;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.User;
import org.avni.server.service.OrganisationService;
import org.avni.server.web.TestWebContextService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class TestOrganisationService {
    private final ImplementationRepository implementationRepository;
    private final OrganisationRepository organisationRepository;
    private final UserRepository userRepository;
    private final TestWebContextService testWebContextService;
    private final OrganisationService organisationService;
    /**
     * Logins already created and granted in this test run. Granting a login every table, view, sequence and function
     * takes about a tenth of a second, and tests set up the same few organisations hundreds of times. Nothing in the
     * suite takes those grants away, so one committed grant per login per run is enough.
     */
    private static final Set<String> grantedDbUsers = ConcurrentHashMap.newKeySet();
    @Value("${avni.default.org.user.db.password}")
    private String AVNI_DEFAULT_ORG_USER_DB_PASSWORD;

    @Autowired
    public TestOrganisationService(ImplementationRepository implementationRepository, OrganisationRepository organisationRepository, UserRepository userRepository, TestWebContextService testWebContextService, OrganisationService organisationService) {
        this.implementationRepository = implementationRepository;
        this.organisationRepository = organisationRepository;
        this.userRepository = userRepository;
        this.testWebContextService = testWebContextService;
        this.organisationService = organisationService;
    }

    public void createOrganisation(Organisation organisation, User adminUser) {
        organisationRepository.save(organisation);
        User orgUser = createUser(organisation, adminUser);
        createDBUserOncePerRun(organisation.getDbUser());
        testWebContextService.setUser(orgUser);
        organisationService.setupBaseOrganisationMetadata(organisation);
    }

    private void createDBUserOncePerRun(String dbUser) {
        if (grantedDbUsers.contains(dbUser)) return;
        implementationRepository.createDBUser(dbUser, AVNI_DEFAULT_ORG_USER_DB_PASSWORD);
        // A test that rolls back its transaction rolls back the login too, so remember it only once it is committed.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    grantedDbUsers.add(dbUser);
                }
            });
        } else {
            grantedDbUsers.add(dbUser);
        }
    }

    public User createUser(Organisation organisation, User user) {
        user.setOrganisationId(organisation.getId());
        return userRepository.save(user);
    }
}
