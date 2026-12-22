package org.avni.server.service.consent;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.dao.consent.ConsentNoticeVersionRepository;
import org.avni.server.dao.consent.PublishedConsentNoticeRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.UserContext;
import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.OrganisationConfigService;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.util.BadRequestError;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
    private NoticeCompletenessService completenessService;
    private OrganisationConfigService organisationConfigService;
    private Organisation organisation;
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
        completenessService = mock(NoticeCompletenessService.class);
        organisationConfigService = mock(OrganisationConfigService.class);
        service = new ConsentNoticeVersionService(versionRepository, publishedRepository, subjectTypeRepository, templateSetService, accessControlService,
                completenessService, organisationConfigService, new NoticeDocumentComposer(), parts);

        organisation = new Organisation();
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
        when(versionRepository.saveAndFlush(any(ConsentNoticeVersion.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(publishedRepository.saveAndFlush(any(PublishedConsentNotice.class))).thenAnswer(invocation -> invocation.getArgument(0));
        when(completenessService.completeLanguages(any())).thenReturn(List.of("en"));
        when(organisationConfigService.getDataProtectionContact(organisation)).thenReturn(contact());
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

    @Test
    public void publishComposesEveryCompleteLanguage() {
        ConsentNoticeVersion draft = draftToPublish();
        when(completenessService.completeLanguages(latestWording)).thenReturn(List.of("en", "hi_IN"));

        PublishedConsentNotice notice = service.publish(draft.getUuid(), " 2026.1.0 ", true);

        assertEquals(List.of("en", "hi_IN"), notice.getDocuments().keySet().stream().sorted().toList());
        assertEquals(List.of("en", "hi_IN"), notice.getCompleteLanguages());
        assertEquals("2026.1.0", notice.getVersionLabel());
        assertTrue(notice.isLive());
        assertTrue(notice.isReconsentRequired());
        assertSame(latestWording, notice.getTemplateSet());
        assertEquals("Example Trust", notice.getContactSnapshot().get("publicName"));
        assertTrue(draft.isPublished());
        assertEquals("2026.1.0", draft.getVersionLabel());
    }

    @Test
    public void publishRefusesWithNoCompleteLanguage() {
        ConsentNoticeVersion draft = draftToPublish();
        when(completenessService.completeLanguages(latestWording)).thenReturn(List.of());
        Map<String, Object> contact = contact();
        contact.remove("phone");
        contact.remove("website");
        when(organisationConfigService.getDataProtectionContact(organisation)).thenReturn(contact);

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.publish(draft.getUuid(), "2026.1.0", true));

        assertEquals("The notice can't be published yet: The data protection contact is missing: phone, website", error.getMessage());
        assertFalse(draft.isPublished());
        verify(publishedRepository, never()).saveAndFlush(any(PublishedConsentNotice.class));
    }

    @Test
    public void publishWithTheContactCompleteButNoEnglishWordingNamesTheWordingSet() {
        ConsentNoticeVersion draft = draftToPublish();
        when(completenessService.completeLanguages(latestWording)).thenReturn(List.of());

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.publish(draft.getUuid(), "2026.1.0", true));

        assertEquals("The notice can't be published yet: Avni's English wording is missing from notice.v2", error.getMessage());
    }

    @Test
    public void publishRefusesWithAPartsProblem() {
        ConsentNoticeVersion draft = draftToPublish();
        parts.add(new ConsentNoticeVersionParts() {
            public void copyParts(ConsentNoticeVersion from, ConsentNoticeVersion to) {
            }

            public List<String> publishProblems(ConsentNoticeVersion version) {
                return List.of("Add at least one purpose");
            }
        });

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.publish(draft.getUuid(), "2026.1.0", true));

        assertTrue(error.getMessage(), error.getMessage().contains("Add at least one purpose"));
        verify(publishedRepository, never()).saveAndFlush(any(PublishedConsentNotice.class));
    }

    @Test
    public void duplicateVersionLabelIsRefused() {
        ConsentNoticeVersion draft = draftToPublish();
        when(publishedRepository.findAllByOrganisationIdAndSubjectType(ORG_ID, person)).thenReturn(List.of(publishedNotice("2026.1.0")));

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.publish(draft.getUuid(), "2026.1.0", true));

        assertEquals("Version 2026.1.0 is already used for Person. Choose another label", error.getMessage());
    }

    @Test
    public void aLabelNotInTheYearMajorMinorFormIsRefused() {
        ConsentNoticeVersion draft = draftToPublish();
        for (String label : List.of("v1", "2026.1", "26.1.0", "2026.1.0-beta")) {
            BadRequestError error = assertThrows(BadRequestError.class, () -> service.publish(draft.getUuid(), label, true));
            assertEquals(String.format("Version label %s isn't in the form year.major.minor, such as 2026.1.0", label), error.getMessage());
        }
        assertEquals("Enter a version label, such as 2026.1.0",
                assertThrows(BadRequestError.class, () -> service.publish(draft.getUuid(), "  ", true)).getMessage());
    }

    @Test
    public void aLabelNotLaterThanEveryEarlierOneIsRefusedComparingEachNumber() {
        ConsentNoticeVersion draft = draftToPublish();
        when(publishedRepository.findAllByOrganisationIdAndSubjectType(ORG_ID, person)).thenReturn(List.of(publishedNotice("2026.9.0"), publishedNotice("2025.12.3")));

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.publish(draft.getUuid(), "2026.8.5", true));
        assertEquals("Version 2026.8.5 must be later than 2026.9.0, the latest version of Person", error.getMessage());

        assertEquals("2026.10.0", service.publish(draft.getUuid(), "2026.10.0", false).getVersionLabel());
    }

    @Test
    public void publishedVersionRefusesEdit() {
        ConsentNoticeVersion draft = draftToPublish();
        draft.markPublished("2026.1.0");

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.publish(draft.getUuid(), "2026.2.0", true));

        assertTrue(error.getMessage(), error.getMessage().contains("is published and can't be changed"));
    }

    @Test
    public void publishReplacesTheLiveNoticeBeforeWritingTheNewOneAndMarksTheVersionLast() {
        ConsentNoticeVersion draft = draftToPublish();
        PublishedConsentNotice live = publishedNotice("2026.1.0");
        when(publishedRepository.findByOrganisationIdAndSubjectTypeAndStatus(ORG_ID, person, PublishedConsentNotice.Status.live)).thenReturn(live);
        when(publishedRepository.findAllByOrganisationIdAndSubjectType(ORG_ID, person)).thenReturn(List.of(live));

        service.publish(draft.getUuid(), "2026.2.0", true);

        org.mockito.InOrder order = inOrder(publishedRepository, versionRepository);
        order.verify(publishedRepository).saveAndFlush(live);
        order.verify(publishedRepository).saveAndFlush(argThat((PublishedConsentNotice n) -> n != live && n.isLive()));
        order.verify(versionRepository).saveAndFlush(draft);
        assertEquals(PublishedConsentNotice.Status.superseded, live.getStatus());
        assertEquals(1, live.getVersion());
    }

    @Test
    public void unknownVersionIsNotFound() {
        assertThrows(EntityNotFoundException.class, () -> service.publish("nothing", "2026.1.0", true));
    }

    private ConsentNoticeVersion draftToPublish() {
        ConsentNoticeVersion draft = new ConsentNoticeVersion();
        draft.assignUUID();
        draft.setId(21L);
        draft.setOrganisationId(ORG_ID);
        draft.setSubjectType(person);
        draft.setTemplateSet(latestWording);
        draft.setVersionOrder(2);
        when(versionRepository.findByUuidAndOrganisationIdForUpdate(draft.getUuid(), ORG_ID)).thenReturn(draft);
        return draft;
    }

    private PublishedConsentNotice publishedNotice(String label) {
        PublishedConsentNotice notice = new PublishedConsentNotice();
        notice.setVersionLabel(label);
        return notice;
    }

    private static Map<String, Object> contact() {
        Map<String, Object> contact = new LinkedHashMap<>();
        contact.put("publicName", "Example Trust");
        contact.put("role", "Data Protection Officer");
        contact.put("name", "A. Person");
        contact.put("phone", "9876543210");
        contact.put("email", "dpo@example.org");
        contact.put("staffTerm", "our team");
        contact.put("website", "https://example.org");
        return contact;
    }
}
