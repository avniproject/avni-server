package org.avni.server.service.consent;

import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.consent.PublishedConsentNoticeRepository;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.UserContext;
import org.avni.server.framework.security.UserContextHolder;
import org.joda.time.DateTime;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class PublishedConsentNoticeServiceTest {
    private static final long OWN = 11L;
    private static final long OTHER = 12L;

    private PublishedConsentNoticeRepository repository;
    private PublishedConsentNoticeService service;

    @Before
    public void setUp() {
        repository = mock(PublishedConsentNoticeRepository.class);
        service = new PublishedConsentNoticeService(repository, mock(SubjectTypeRepository.class));
        UserContext context = new UserContext();
        Organisation organisation = new Organisation();
        organisation.setId(OWN);
        context.setOrganisation(organisation);
        UserContextHolder.create(context);
    }

    @After
    public void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    public void isChangedOnlyForOwnOrganisationsNotices() {
        when(repository.existsByOrganisationIdAndLastModifiedDateTimeGreaterThan(eq(OTHER), any())).thenReturn(true);
        when(repository.existsByOrganisationIdAndLastModifiedDateTimeGreaterThan(eq(OWN), any())).thenReturn(false);

        assertFalse(service.isNonScopeEntityChanged(new DateTime().minusDays(1)));

        when(repository.existsByOrganisationIdAndLastModifiedDateTimeGreaterThan(eq(OWN), any())).thenReturn(true);
        assertTrue(service.isNonScopeEntityChanged(new DateTime().minusDays(1)));
    }
}
