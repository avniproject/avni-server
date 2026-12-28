package org.avni.server.web.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.User;
import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.util.BadRequestError;
import org.avni.server.web.TestWebContextService;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentTemplateSetControllerIntegrationTest extends AbstractControllerIntegrationTest {
    @Autowired
    private ConsentTemplateSetController controller;
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestWebContextService testWebContextService;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private DataSource dataSource;

    private TestDataSetupService.TestOrganisationData organisationData;
    private User superAdmin;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        organisationData = testDataSetupService.setupOrganisation();
        superAdmin = userRepository.getDefaultSuperAdmin();
        testWebContextService.setUser(superAdmin);
    }

    /**
     * The super admin screen shows the server's reason for a refused release or save. It reads {message}; a stack
     * trace (or an empty body where avni.exception.in.response is off) would hide it, and a set name containing
     * " at " cut the message short.
     */
    @Test
    public void aRefusalAnswersWithItsReason() throws Exception {
        String uuid = controller.importSet(exported("notice at 2026", "ಹೆಸರು"), null).getString("uuid");

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/web/consentTemplateSet/" + uuid + "/release").param("version", "999"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("notice at 2026")));
    }

    @Test
    public void aReleaseWithMissingWordingAnswersWithWhatIsMissing() throws Exception {
        JsonObject set = exported("notice.v1", "ಹೆಸರು");
        ((JsonObject) set.get("languages")).put("hi_IN", Map.of());
        String uuid = controller.importSet(set, null).getString("uuid");

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/web/consentTemplateSet/" + uuid + "/release")
                        .param("version", String.valueOf(version(uuid))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("can't be released")))
                .andExpect(jsonPath("$.message", containsString("hi_IN has no wording for dataItems.NAME")));
    }

    @Test
    public void superAdminImportsReleasesAndCanNoLongerChangeTheSet() {
        String uuid = importAndRelease("notice.v1");

        assertEquals("released", controller.getOne(uuid).getString("status"));
        BadRequestError error = assertThrows(BadRequestError.class,
                () -> controller.saveLanguage(uuid, "en", version(uuid), new JsonObject().with("dataItems.NAME", "Full name")));
        assertTrue(error.getMessage(), error.getMessage().contains("is released and can't be changed"));
        assertThrows(BadRequestError.class, () -> controller.saveStructure(uuid, version(uuid), new JsonObject()));
    }

    @Test
    public void theDatabaseRefusesAChangeToAReleasedSetByAnyOtherRoute() {
        String uuid = importAndRelease("notice.v1");

        assertThrows(DataAccessException.class,
                () -> jdbcTemplate.update("update consent_template_set set name = 'changed' where uuid = ?", uuid));
        assertThrows(DataAccessException.class,
                () -> jdbcTemplate.update("update consent_template_set_language set content = '{}' where template_set_id = (select id from consent_template_set where uuid = ?)", uuid));
        assertThrows(DataAccessException.class,
                () -> jdbcTemplate.update("delete from consent_template_set_language where template_set_id = (select id from consent_template_set where uuid = ?)", uuid));
        assertEquals("released", jdbcTemplate.queryForObject("select status from consent_template_set where uuid = ?", String.class, uuid));
    }

    @Test
    public void aDraftStartedFromAReleasedSetIsEditableAndExportsForImportElsewhere() {
        String released = importAndRelease("notice.v1");

        JsonObject draft = controller.createDraft(released, new JsonObject().with("name", "notice.v2"));
        String draftUuid = draft.getString("uuid");
        assertEquals("draft", draft.getString("status"));
        assertEquals(List.of("en", "hi_IN", "ka_IN"), draft.get("locales"));

        controller.saveLanguage(draftUuid, "en", version(draftUuid), new JsonObject().with("dataItems.NAME", "Full name"));
        JsonObject exported = controller.export(draftUuid).getBody();
        assertEquals("notice.v2", exported.getString("name"));
        assertEquals("Full name", ((Map<?, ?>) ((Map<?, ?>) exported.get("languages")).get("en")).get("dataItems.NAME"));
        assertEquals("released", controller.getOne(released).getString("status"));
    }

    @Test
    public void releaseNamesTheGaps() {
        JsonObject set = controller.importSet(exported("notice.v1", "ಹೆಸರು"), null);
        controller.saveLanguage(set.getString("uuid"), "ka_IN", version(set.getString("uuid")), new JsonObject());

        BadRequestError error = assertThrows(BadRequestError.class, () -> controller.release(set.getString("uuid"), version(set.getString("uuid"))));
        assertTrue(error.getMessage(), error.getMessage().contains("ka_IN has no wording for dataItems.NAME"));
    }

    @Test
    public void anOrganisationAdminIsRefusedEveryChangeAndTheList() {
        String uuid = controller.importSet(exported("notice.v1", "ಹೆಸರು"), null).getString("uuid");
        testWebContextService.setUser(organisationData.getUser());

        assertThrows(AvniAccessException.class, controller::getAll);
        assertThrows(AvniAccessException.class, () -> controller.release(uuid, 0));
        assertThrows(AvniAccessException.class, () -> controller.importSet(exported("notice.v2", "ಹೆಸರು"), null));
    }

    @Test
    public void anAvniAdminWorkingInsideAnOrganisationIsRefusedWithAMessage() {
        String uuid = controller.importSet(exported("notice.v1", "ಹೆಸರು"), null).getString("uuid");
        Organisation organisation = organisationRepository.findOne(organisationData.getOrganisationId());
        UserContextHolder.getUserContext().setOrganisation(organisation);
        UserContextHolder.getUserContext().setOrganisationUUID(organisation.getUuid());

        AvniAccessException error = assertThrows(AvniAccessException.class, () -> controller.release(uuid, 0));
        assertTrue(error.getMessage(), error.getMessage().contains("working inside an organisation"));
        assertThrows(AvniAccessException.class, () -> controller.saveStructure(uuid, 0, new JsonObject()));
    }

    @Test
    public void anOrganisationUserReadsTheLatestReleasedOptionsInTheirLanguage() {
        importAndRelease("notice.v1");
        testWebContextService.setUser(organisationData.getUser());

        JsonObject options = controller.options("latest", "hi_IN");

        assertEquals("notice.v1", ((Map<?, ?>) options.get("templateSet")).get("name"));
        List<?> dataItems = (List<?>) ((Map<?, ?>) options.get("lists")).get("dataItems");
        assertEquals("नाम", ((Map<?, ?>) dataItems.get(0)).get("label"));
    }

    /**
     * What the Consent Notices page shows beside each choice and in "The notice will say", in the raw: its blanks are
     * the page's to fill.
     */
    @Test
    public void optionsCarryGroupNamesSentencesAndTheTextsThePageWritesWith() throws Exception {
        JsonObject noticeV1 = TestConsentNoticeService.noticeV1();
        String uuid = controller.importSet(noticeV1, null).getString("uuid");
        controller.release(uuid, version(uuid));
        testWebContextService.setUser(organisationData.getUser());

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/web/consentTemplateSet/latest/options"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.lists.tags").doesNotExist())
                .andExpect(jsonPath("$.lists.conditions[?(@.code == 'DIABETES')].label").value("Diabetes"))
                .andExpect(jsonPath("$.lists.conditions[?(@.code == 'DIABETES')].groupLabel").isEmpty())
                .andExpect(jsonPath("$.lists.collectionMethods[?(@.code == 'HOME_VISITS')].label").value("Home visits"))
                .andExpect(jsonPath("$.lists.collectionMethods[?(@.code == 'HOME_VISITS')].group").value("CONTACT_METHOD"))
                .andExpect(jsonPath("$.lists.collectionMethods[?(@.code == 'HOME_VISITS')].groupLabel").value("Contact method"))
                .andExpect(jsonPath("$.lists.collectionMethods[?(@.code == 'HOME_VISITS')].sentence").value("We may visit your home about this."))
                .andExpect(jsonPath("$.lists.internalTags[?(@.code == 'SURVEY')].groupLabel").value("Activity"))
                .andExpect(jsonPath("$.lists.internalTags[?(@.code == 'SURVEY')].sentence").isEmpty())
                .andExpect(jsonPath("$.lists.dataItems[?(@.code == 'FULL_NAME')].groupLabel").value("Identity"))
                .andExpect(jsonPath("$.lists.categories[?(@.code == 'SCREENING')].sentence").value("We check you for early signs of: {{conditions}}."))
                .andExpect(jsonPath("$.lists.withdrawalEffects[?(@.code == 'STOP_NEW_ONLY')].phrase").value("stop collecting new information about you"))
                .andExpect(jsonPath("$.lists.withdrawalChannels[?(@.code == 'FIELD_WORKER')].phrase").value("tell your {{staff}}"))
                .andExpect(jsonPath("$.wording.conditionsFallback").value("health problems"))
                .andExpect(jsonPath("$.wording.joinOr").value("{{first}} or {{last}}"))
                .andExpect(jsonPath("$.wording.joinAnd").value("{{first}} and {{last}}"))
                .andExpect(jsonPath("$.wording.separator").value(", "))
                .andExpect(jsonPath("$.wording.withdrawal").value(containsString("{{channels}}. If you withdraw, we will {{effect}}.")));
    }

    @Test
    public void latestOptionsBeforeAnySetIsReleasedSayWordingIsNotSetUp() {
        controller.importSet(exported("notice.v1", "ಹೆಸರು"), null);
        testWebContextService.setUser(organisationData.getUser());

        Exception error = assertThrows(Exception.class, () -> controller.options("latest", "en"));
        assertTrue(error.getMessage(), error.getMessage().contains("isn't set up on this server yet"));
    }

    private String importAndRelease(String name) {
        String uuid = controller.importSet(exported(name, "ಹೆಸರು"), null).getString("uuid");
        controller.release(uuid, version(uuid));
        return uuid;
    }

    private JsonObject exported(String name, String kannadaName) {
        return new JsonObject()
                .with("name", name)
                .with("structure", new JsonObject().with("dataItems", Map.of("NAME", Map.of("group", "IDENTITY", "sensitive", false))))
                .with("languages", new JsonObject()
                        .with("en", TestConsentNoticeService.wording("dataItems.NAME", "Name", "dataItemGroup.IDENTITY", "Identity"))
                        .with("hi_IN", TestConsentNoticeService.wording("dataItems.NAME", "नाम", "dataItemGroup.IDENTITY", "पहचान"))
                        .with("ka_IN", TestConsentNoticeService.wording("dataItems.NAME", kannadaName, "dataItemGroup.IDENTITY", "ಗುರುತು")));
    }

    /**
     * A language change made while a release of the same set is in flight waits for it, then sees the set
     * released and is refused, so the release can't end up holding wording it never checked.
     */
    @Test
    public void aLanguageChangeBesideAnInFlightReleaseWaitsAndIsThenRefused() throws SQLException {
        String uuid = controller.importSet(exported("notice.v1", "ಹೆಸರು"), null).getString("uuid");
        Long setId = jdbcTemplate.queryForObject("select id from consent_template_set where uuid = ?", Long.class, uuid);
        String insertMarathi = "insert into consent_template_set_language (uuid, template_set_id, locale, content, created_by_id, last_modified_by_id, created_date_time, last_modified_date_time)" +
                " values (gen_random_uuid()::text, " + setId + ", 'mr_IN', '{}', " + superAdmin.getId() + ", " + superAdmin.getId() + ", now(), now())";

        try (Connection releasing = dataSource.getConnection(); Connection editing = dataSource.getConnection()) {
            releasing.setAutoCommit(false);
            editing.setAutoCommit(false);
            try (Statement release = releasing.createStatement(); Statement edit = editing.createStatement()) {
                release.executeUpdate("update consent_template_set set status = 'released', released_date_time = now() where id = " + setId);

                edit.execute("set local lock_timeout = '1s'");
                SQLException waited = assertThrows(SQLException.class, () -> edit.executeUpdate(insertMarathi));
                assertEquals("the edit must wait for the release, not read the set as a draft", "55P03", waited.getSQLState());
                editing.rollback();

                releasing.commit();
                SQLException refused = assertThrows(SQLException.class, () -> edit.executeUpdate(insertMarathi));
                assertTrue(refused.getMessage(), refused.getMessage().contains("is released"));
                editing.rollback();
            }
        }
        assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject("select count(*)::int from consent_template_set_language where locale = 'mr_IN'", Integer.class));
    }

    @Test
    public void aSecondAdminSavingFromAnOlderCopyIsRefusedAndTheFirstSaveIsKept() {
        String uuid = controller.importSet(exported("notice.v1", "ಹೆಸರು"), null).getString("uuid");
        int openedAt = version(uuid);

        controller.saveLanguage(uuid, "en", openedAt, new JsonObject().with("dataItems.NAME", "Full name"));
        BadRequestError error = assertThrows(BadRequestError.class,
                () -> controller.saveLanguage(uuid, "en", openedAt, new JsonObject().with("dataItems.NAME", "Name of person")));

        assertTrue(error.getMessage(), error.getMessage().contains("changed by someone else"));
        assertEquals("Full name", jdbcTemplate.queryForObject(
                "select content ->> 'dataItems.NAME' from consent_template_set_language l join consent_template_set s on s.id = l.template_set_id where s.uuid = ? and l.locale = 'en'",
                String.class, uuid));
        assertEquals(openedAt + 1, version(uuid));
    }

    private int version(String uuid) {
        return (Integer) controller.getOne(uuid).get("version");
    }

    @Test
    public void importingTheNameOfAVoidedDraftBringsItBackWithTheImportedWording() {
        String uuid = controller.importSet(exported("notice.v2", "ಹೆಸರು"), null).getString("uuid");
        jdbcTemplate.update("update consent_template_set set is_voided = true where uuid = ?", uuid);

        JsonObject reimported = controller.importSet(exported("notice.v2", "ಪೂರ್ಣ ಹೆಸರು"), null);

        assertEquals(uuid, reimported.getString("uuid"));
        assertEquals(Boolean.FALSE, jdbcTemplate.queryForObject("select is_voided from consent_template_set where uuid = ?", Boolean.class, uuid));
        assertEquals("ಪೂರ್ಣ ಹೆಸರು", jdbcTemplate.queryForObject(
                "select content ->> 'dataItems.NAME' from consent_template_set_language l join consent_template_set s on s.id = l.template_set_id where s.uuid = ? and l.locale = 'ka_IN'",
                String.class, uuid));
    }

    @Test
    public void reImportingOverADraftInUseNeedsTheCurrentVersionSoAnOldFileCannotOverwriteAColleaguesEdits() {
        String uuid = controller.importSet(exported("notice.v2", "ಹೆಸರು"), null).getString("uuid");
        int opened = version(uuid);
        controller.saveLanguage(uuid, "ka_IN", opened, new JsonObject().with("dataItems.NAME", "ಪೂರ್ಣ ಹೆಸರು"));

        BadRequestError withoutVersion = assertThrows(BadRequestError.class, () -> controller.importSet(exported("notice.v2", "ಹಳೆಯ"), null));
        assertTrue(withoutVersion.getMessage(), withoutVersion.getMessage().contains("already exists"));
        BadRequestError stale = assertThrows(BadRequestError.class, () -> controller.importSet(exported("notice.v2", "ಹಳೆಯ"), opened));
        assertTrue(stale.getMessage(), stale.getMessage().contains("changed by someone else"));
        assertEquals("ಪೂರ್ಣ ಹೆಸರು", kannadaName(uuid));

        controller.importSet(exported("notice.v2", "ಹೊಸ"), version(uuid));
        assertEquals("ಹೊಸ", kannadaName(uuid));
    }

    private String kannadaName(String uuid) {
        return jdbcTemplate.queryForObject(
                "select content ->> 'dataItems.NAME' from consent_template_set_language l join consent_template_set s on s.id = l.template_set_id where s.uuid = ? and l.locale = 'ka_IN' and not l.is_voided",
                String.class, uuid);
    }
}
