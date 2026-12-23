package org.avni.server.service.consent;

import org.avni.server.application.Subject;
import org.avni.server.dao.IndividualRepository;
import org.avni.server.dao.consent.ConsentRepository;
import org.avni.server.dao.consent.ConsentWithdrawalRepository;
import org.avni.server.dao.consent.PublishedConsentNoticeRepository;
import org.avni.server.domain.Individual;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.UserContext;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.CatchmentService;
import org.avni.server.service.ObservationService;
import org.avni.server.web.request.consent.ConsentRequest;
import org.avni.server.web.request.consent.ConsentWithdrawalRequest;
import org.joda.time.DateTime;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.*;

/**
 * The parts of the phone's upload that need a setup the integration tests don't have (avniproject/avni-server#1146).
 */
public class ConsentServiceUnitTest {
    private final ConsentRepository consentRepository = mock(ConsentRepository.class);
    private final ConsentWithdrawalRepository withdrawalRepository = mock(ConsentWithdrawalRepository.class);
    private final PublishedConsentNoticeRepository noticeRepository = mock(PublishedConsentNoticeRepository.class);
    private final IndividualRepository individualRepository = mock(IndividualRepository.class);
    private final ObservationService observationService = mock(ObservationService.class);
    private final CatchmentService catchmentService = mock(CatchmentService.class);

    @Before
    public void callerOfOrganisationOne() {
        Organisation organisation = new Organisation();
        organisation.setId(1L);
        UserContext context = new UserContext();
        context.setOrganisation(organisation);
        UserContextHolder.create(context);
    }

    @After
    public void clearCaller() {
        UserContextHolder.clear();
    }

    @Test
    public void personOfAnotherOrganisationIsRefusedLikeAnUnknownPerson() {
        Individual visibleThroughGroup = new Individual();
        visibleThroughGroup.setUuid("p-other-org");
        visibleThroughGroup.setOrganisationId(2L);
        SubjectType person = new SubjectType();
        person.setType(Subject.Person);
        visibleThroughGroup.setSubjectType(person);
        when(individualRepository.findByUuid("p-other-org")).thenReturn(visibleThroughGroup);

        ConsentRequest consent = new ConsentRequest();
        consent.setUuid("c-1");
        consent.setIndividualUUID("p-other-org");
        consent.setPublishedNoticeUuid("n-1");
        consent.setSavedDateTime(DateTime.now());
        ConsentWithdrawalRequest withdrawal = new ConsentWithdrawalRequest();
        withdrawal.setUuid("w-1");
        withdrawal.setIndividualUUID("p-other-org");
        withdrawal.setSavedDateTime(DateTime.now());

        assertEquals("Person p-other-org is not on the server.", assertThrows(ConsentUploadRefused.class, () -> service().saveFromPhone(consent)).getMessage());
        assertEquals("Person p-other-org is not on the server.", assertThrows(ConsentUploadRefused.class, () -> service().saveFromPhone(withdrawal)).getMessage());
        verify(consentRepository, never()).save(any());
        verify(withdrawalRepository, never()).save(any());
    }

    private ConsentService service() {
        return new ConsentService(consentRepository, withdrawalRepository, noticeRepository, individualRepository, observationService, catchmentService);
    }
}
