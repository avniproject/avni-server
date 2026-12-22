package org.avni.server.service.consent;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.consent.ConsentNoticeVersionRepository;
import org.avni.server.dao.consent.PublishedConsentNoticeRepository;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.UserContext;
import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.util.BadRequestError;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public class ConsentNoticeVersionServiceTest {
    private static final long ORG_ID = 7L;

    private ConsentNoticeVersionRepository versionRepository;
    private PublishedConsentNoticeRepository publishedRepository;
    private SubjectTypeRepository subjectTypeRepository;
    private ConsentTemplateSetService templateSetService;
    private AccessControlService accessControlService;
    private final List<ConsentNoticeVersionParts> parts = new ArrayList<>();
    private ConsentNoticeVersionService service;
    private SubjectType person;
    private ConsentTemplateSet latestWording;

    @Before
    public void setUp() {
        versionRepository = mock(ConsentNoticeVersionRepository.class);
        publishedRepository = mock(PublishedConsentNoticeRepository.class);
        subjectTypeRepository = mock(SubjectTypeRepository.class);
        templateSetService = mock(ConsentTemplateSetService.class);
        accessControlService = mock(AccessControlService.class);
        service = new ConsentNoticeVersionService(versionRepository, publishedRepository, subjectTypeRepository, templateSetService, accessControlService, parts);

        Organisation organisation = new Organisation();
        organisation.setId(ORG_ID);
        UserContext userContext = new UserContext();
        userContext.setOrganisation(organisation);
        UserContextHolder.create(userContext);

        person = new SubjectType();
        person.setId(11L);
        person.setUuid("person-uuid");
        person.setName("Person");
        latestWording = new ConsentTemplateSet();
        latestWording.setId(3L);
        latestWording.setName("notice.v2");
        when(templateSetService.getLatestReleased()).thenReturn(latestWording);
        when(versionRepository.save(any(ConsentNoticeVersion.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(subjectTypeRepository.findByUuid("person-uuid")).thenReturn(person);
    }

    @After
    public void tearDown() {
        UserContextHolder.clear();
    }

    @Test
    public void secondDraftForSameSubjectTypeIsRefused() {
        ConsentNoticeVersion existing = new ConsentNoticeVersion();
        existing.setVersionOrder(2);
        when(versionRepository.findByOrganisationIdAndSubjectTypeAndStatus(ORG_ID, person, ConsentNoticeVersion.Status.draft)).thenReturn(existing);

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.createDraft("person-uuid"));

        assertEquals("A draft already exists for Person (version 2). Open it, or publish it first", error.getMessage());
        verify(versionRepository, never()).save(any(ConsentNoticeVersion.class));
    }

    @Test
    public void createDraftTakesLatestReleasedWordingSet() {
        ConsentNoticeVersion draft = service.createDraft("person-uuid");

        assertSame(latestWording, draft.getTemplateSet());
        assertSame(person, draft.getSubjectType());
        assertEquals(ConsentNoticeVersion.Status.draft, draft.getStatus());
        assertEquals((Long) ORG_ID, draft.getOrganisationId());
        assertNotNull(draft.getUuid());
        assertNull(draft.getClonedFrom());
        assertNull(draft.getVersionLabel());
    }

    @Test
    public void createDraftNumbersAfterTheHighestVersion() {
        when(versionRepository.maxVersionOrder(ORG_ID, person)).thenReturn(3);

        assertEquals(Integer.valueOf(4), service.createDraft("person-uuid").getVersionOrder());
    }

    @Test
    public void createDraftWithNoReleasedWordingIsNotFound() {
        when(templateSetService.getLatestReleased()).thenThrow(new EntityNotFoundException("Avni's notice wording isn't set up on this server yet"));

        assertThrows(EntityNotFoundException.class, () -> service.createDraft("person-uuid"));
        verify(versionRepository, never()).save(any(ConsentNoticeVersion.class));
    }

    @Test
    public void unknownSubjectTypeIsNotFound() {
        EntityNotFoundException error = assertThrows(EntityNotFoundException.class, () -> service.list("nobody"));
        assertTrue(error.getMessage(), error.getMessage().contains("nobody"));
        assertThrows(EntityNotFoundException.class, () -> service.createDraft("nobody"));
    }

    @Test
    public void writeWithoutPrivilegeIsRefused() {
        doThrow(AvniAccessException.createNoPrivilegeException(PrivilegeType.EditConsentNotice))
                .when(accessControlService).checkPrivilege(PrivilegeType.EditConsentNotice);

        assertThrows(AvniAccessException.class, () -> service.createDraft("person-uuid"));

        verify(versionRepository, never()).save(any(ConsentNoticeVersion.class));
        verifyNoInteractions(templateSetService);
    }

    @Test
    public void aPublishedVersionIsNotEditable() {
        ConsentNoticeVersion published = new ConsentNoticeVersion();
        published.markPublished("2026.1.0");

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.assertEditable(published));

        assertEquals("Version 2026.1.0 is published and can't be changed. Clone it to make a new draft", error.getMessage());
    }
}
