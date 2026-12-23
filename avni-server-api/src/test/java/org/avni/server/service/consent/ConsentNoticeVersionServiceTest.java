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
                completenessService, organisationConfigService, composer(), parts, mock(org.avni.server.service.OperationalTypeCheck.class));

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

    // Every write to a draft's parts (avniproject/avni-server#1140, the bundle import) goes through lockEditable, so it
    // waits for a publish in progress on the same version and then sees it published.
    @Test
    public void lockEditableLocksTheDraftBeforeCheckingIt() {
        ConsentNoticeVersion draft = new ConsentNoticeVersion();
        when(versionRepository.findByUuidAndOrganisationIdForUpdate("draft-uuid", ORG_ID)).thenReturn(draft);

        assertSame(draft, service.lockEditable("draft-uuid"));
        verify(versionRepository).findByUuidAndOrganisationIdForUpdate("draft-uuid", ORG_ID);
        verify(versionRepository, never()).findByUuidAndOrganisationId(any(), any());
    }

    @Test
    public void lockEditableRefusesAPublishedVersionAndAnUnknownOne() {
        ConsentNoticeVersion published = new ConsentNoticeVersion();
        published.markPublished("2026.1.0");
        when(versionRepository.findByUuidAndOrganisationIdForUpdate("published-uuid", ORG_ID)).thenReturn(published);

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.lockEditable("published-uuid"));
        assertTrue(error.getMessage(), error.getMessage().contains("2026.1.0 is published and can't be changed"));
        assertThrows(EntityNotFoundException.class, () -> service.lockEditable("nobody"));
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
    public void cloneCallsEveryPartsHookAndTakesTheLatestWording() {
        ConsentNoticeVersion source = publishedVersion("2026.1.0");
        ConsentTemplateSet olderWording = new ConsentTemplateSet();
        source.setTemplateSet(olderWording);
        when(versionRepository.maxVersionOrder(ORG_ID, person)).thenReturn(1);
        List<ConsentNoticeVersion[]> calls = new ArrayList<>();
        parts.add(new ConsentNoticeVersionParts() {
            public void copyParts(ConsentNoticeVersion from, ConsentNoticeVersion to) {
                calls.add(new ConsentNoticeVersion[]{from, to});
            }

            public List<String> publishProblems(ConsentNoticeVersion draft) {
                return List.of();
            }
        });

        ConsentNoticeVersion clone = service.cloneToDraft(source.getUuid());

        assertEquals(1, calls.size());
        assertSame(source, calls.get(0)[0]);
        assertSame(clone, calls.get(0)[1]);
        assertSame(source, clone.getClonedFrom());
        assertSame(latestWording, clone.getTemplateSet());
        assertEquals(Integer.valueOf(2), clone.getVersionOrder());
        assertFalse(clone.isPublished());
        assertNull(clone.getVersionLabel());
        assertNotEquals(source.getUuid(), clone.getUuid());
    }

    @Test
    public void cloneOfADraftIsRefused() {
        ConsentNoticeVersion draft = draftToPublish();
        when(versionRepository.findByUuidAndOrganisationId(draft.getUuid(), ORG_ID)).thenReturn(draft);

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.cloneToDraft(draft.getUuid()));

        assertEquals("Only a published version can be cloned. Version 2 is a draft", error.getMessage());
        verify(versionRepository, never()).save(any(ConsentNoticeVersion.class));
    }

    @Test
    public void cloneWhileADraftExistsIsRefused() {
        ConsentNoticeVersion source = publishedVersion("2026.1.0");
        ConsentNoticeVersion existing = new ConsentNoticeVersion();
        existing.setVersionOrder(3);
        when(versionRepository.findByOrganisationIdAndSubjectTypeAndStatus(ORG_ID, person, ConsentNoticeVersion.Status.draft)).thenReturn(existing);

        BadRequestError error = assertThrows(BadRequestError.class, () -> service.cloneToDraft(source.getUuid()));

        assertEquals("A draft already exists for Person (version 3). Open it, or publish it first", error.getMessage());
    }

    @Test
    public void cloneWithoutPrivilegeIsRefused() {
        ConsentNoticeVersion source = publishedVersion("2026.1.0");
        doThrow(AvniAccessException.createNoPrivilegeException(PrivilegeType.EditConsentNotice))
                .when(accessControlService).checkPrivilege(PrivilegeType.EditConsentNotice);

        assertThrows(AvniAccessException.class, () -> service.cloneToDraft(source.getUuid()));
        assertThrows(AvniAccessException.class, () -> service.draftForBundle(person));
        assertThrows(AvniAccessException.class, () -> service.publish(source.getUuid(), "2026.2.0", true));
        verify(versionRepository, never()).save(any(ConsentNoticeVersion.class));
    }

    @Test
    public void draftForBundleNeverReturnsPublished() {
        ConsentNoticeVersion existingDraft = new ConsentNoticeVersion();
        when(versionRepository.findByOrganisationIdAndSubjectTypeAndStatus(ORG_ID, person, ConsentNoticeVersion.Status.draft)).thenReturn(existingDraft);
        assertSame("a draft: that draft", existingDraft, service.draftForBundle(person));

        when(versionRepository.findByOrganisationIdAndSubjectTypeAndStatus(ORG_ID, person, ConsentNoticeVersion.Status.draft)).thenReturn(null);
        ConsentNoticeVersion liveVersion = publishedVersion("2026.1.0");
        PublishedConsentNotice live = publishedNotice("2026.1.0");
        live.setConsentNoticeVersion(liveVersion);
        when(publishedRepository.findByOrganisationIdAndSubjectTypeAndStatus(ORG_ID, person, PublishedConsentNotice.Status.live)).thenReturn(live);
        ConsentNoticeVersion cloned = service.draftForBundle(person);
        assertFalse(cloned.isPublished());
        assertSame("live only: a new draft cloned from live", liveVersion, cloned.getClonedFrom());

        when(publishedRepository.findByOrganisationIdAndSubjectTypeAndStatus(ORG_ID, person, PublishedConsentNotice.Status.live)).thenReturn(null);
        ConsentNoticeVersion first = service.draftForBundle(person);
        assertFalse(first.isPublished());
        assertNull("nothing: the first draft", first.getClonedFrom());
        assertSame(latestWording, first.getTemplateSet());
    }

    @Test
    public void unknownVersionIsNotFound() {
        assertThrows(EntityNotFoundException.class, () -> service.publish("nothing", "2026.1.0", true));
    }

    /**
     * The text itself is NoticeDocumentComposerTest's; here any version composes to one short document.
     */
    private static NoticeDocumentComposer composer() {
        NoticeDocumentComposer composer = mock(NoticeDocumentComposer.class);
        when(composer.compose(any(ConsentNoticeVersion.class), any(String.class), any(org.avni.server.domain.Locale.class)))
                .thenReturn(NoticeDocument.of(List.of(new NoticeSection("Notice", List.of("Text"), List.of())),
                        List.of(new NoticeSection("Withdrawing", List.of("Text"), List.of()))));
        return composer;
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

    private ConsentNoticeVersion publishedVersion(String label) {
        ConsentNoticeVersion version = new ConsentNoticeVersion();
        version.assignUUID();
        version.setOrganisationId(ORG_ID);
        version.setSubjectType(person);
        version.setTemplateSet(latestWording);
        version.setVersionOrder(1);
        version.markPublished(label);
        when(versionRepository.findByUuidAndOrganisationId(version.getUuid(), ORG_ID)).thenReturn(version);
        return version;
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
