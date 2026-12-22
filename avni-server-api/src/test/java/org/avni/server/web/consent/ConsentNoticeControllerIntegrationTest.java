package org.avni.server.web.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.consent.ConsentNoticeVersionRepository;
import org.avni.server.dao.consent.PublishedConsentNoticeRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.consent.PublishedConsentNotice;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.joda.time.DateTime;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentNoticeControllerIntegrationTest extends AbstractControllerIntegrationTest {
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private ConsentNoticeVersionRepository versionRepository;
    @Autowired
    private PublishedConsentNoticeRepository publishedRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TestDataSetupService.TestOrganisationData organisationData;
    private SubjectType subjectType;
    private ConsentTemplateSet templateSet;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        organisationData = testDataSetupService.setupOrganisation();
        setUser(organisationData.getUser());
        subjectType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        templateSet = testConsentNoticeService.releaseWordingSet("notice.v1", organisationData.getUser());
    }

    @Test
    public void noticeRepositoriesAreNotExported() throws Exception {
        ConsentNoticeVersion version = versionRepository.save(version(1, ConsentNoticeVersion.Status.draft));
        PublishedConsentNotice notice = publishedRepository.save(notice(version, "2026.1.0"));

        mockMvc.perform(get("/consentNoticeVersion/" + version.getId())).andExpect(status().isNotFound());
        mockMvc.perform(get("/consentNoticeVersion")).andExpect(status().isNotFound());
        mockMvc.perform(get("/publishedConsentNotice/" + notice.getId())).andExpect(status().isNotFound());
        mockMvc.perform(get("/publishedConsentNotice")).andExpect(status().isNotFound());
    }

    @Test
    public void publishedNoticeCannotBeCreatedExceptByPublish() throws Exception {
        ConsentNoticeVersion version = versionRepository.save(version(1, ConsentNoticeVersion.Status.draft));
        String body = mapper.writeValueAsString(Map.of(
                "uuid", "a-notice", "subjectTypeUUID", subjectType.getUuid(), "consentNoticeVersion", "/consentNoticeVersion/" + version.getId(),
                "versionLabel", "2026.1.0", "versionOrder", 1, "status", "live", "documents", Map.of("en", Map.of("sections", List.of())),
                "completeLanguages", List.of("en"), "reconsentRequired", true, "voided", false));

        for (String path : List.of("/publishedConsentNotice", "/publishedConsentNotices", "/consentNoticeVersion")) {
            MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
            int answer = result.getResponse().getStatus();
            assertFalse(path + " answered " + answer, answer >= 200 && answer < 300);
        }
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from public.published_consent_notice", Integer.class));
        assertEquals(Integer.valueOf(1), jdbcTemplate.queryForObject("select count(*)::int from public.consent_notice_version", Integer.class));
    }

    @Test
    public void entitiesRoundTrip() {
        ConsentNoticeVersion version = versionRepository.save(version(1, ConsentNoticeVersion.Status.draft));
        PublishedConsentNotice saved = publishedRepository.save(notice(version, "2026.1.0"));

        PublishedConsentNotice read = publishedRepository.findByUuid(saved.getUuid());

        assertEquals((Long) organisationData.getOrganisationId(), read.getOrganisationId());
        assertEquals("h", ((Map<?, ?>) read.getDocuments().get("en")).get("hash"));
        assertEquals(List.of("en"), read.getCompleteLanguages());
        assertEquals("Asha", read.getContactSnapshot().get("name"));
        assertTrue(read.isLive());
        assertEquals(Integer.valueOf(1), versionRepository.findByUuid(version.getUuid()).getVersionOrder());
    }

    private ConsentNoticeVersion version(int order, ConsentNoticeVersion.Status status) {
        ConsentNoticeVersion version = new ConsentNoticeVersion();
        version.assignUUID();
        version.setSubjectType(subjectType);
        version.setVersionOrder(order);
        version.setTemplateSet(templateSet);
        if (status == ConsentNoticeVersion.Status.published) version.markPublished("2026." + order + ".0");
        return version;
    }

    private PublishedConsentNotice notice(ConsentNoticeVersion version, String label) {
        PublishedConsentNotice notice = new PublishedConsentNotice();
        notice.assignUUID();
        notice.setSubjectType(subjectType);
        notice.setConsentNoticeVersion(version);
        notice.setVersionLabel(label);
        notice.setVersionOrder(version.getVersionOrder());
        notice.setDocuments(new JsonObject().with("en", Map.of("sections", List.of(), "withdrawalSections", List.of(), "hash", "h")));
        notice.setCompleteLanguages(List.of("en"));
        notice.setContactSnapshot(new JsonObject().with("name", "Asha"));
        notice.setReconsentRequired(true);
        notice.setTemplateSet(templateSet);
        notice.setPublishedDateTime(DateTime.now());
        return notice;
    }
}
