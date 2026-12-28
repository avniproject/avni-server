package org.avni.server.dao.consent;

import jakarta.persistence.EntityManager;
import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Locale;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.factory.access.TestGroupBuilder;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.avni.server.service.consent.ConsentNoticeVersionService;
import org.avni.server.service.consent.ConsentTemplateSetService;
import org.avni.server.service.consent.NoticeDocumentComposer;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.StatementCallback;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static org.junit.Assert.*;

/**
 * V1_428 on real data. Each test writes notices in today's shape, puts the tables back into the shape V1_426 left them
 * in, runs the migration file and rolls everything back, so the test database keeps its own schema. The connection is
 * the server's own login, which owns the tables, as on RDS. (On CircleCI that login is also a superuser.)
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class SplitConsentTagsMigrationTest extends AbstractControllerIntegrationTest {
    private static final String MIGRATION = "db/migration/V1_428__split_consent_tags_into_three_lists.sql";
    private static final List<String> LOCKS = List.of("consent_notice_purpose_freeze", "consent_template_set_language_lock", "consent_template_set_lock");
    private static final Map<String, String> OLD_BLANKS = Map.of("{{dataItems}}", "{{items}}", "{{recipientNames}}", "{{names}}",
            "{{recipientPurposes}}", "{{purposes}}", "{{retentionPeriod}}", "{{count}}", "{{replyDays}}", "{{days}}");

    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private ConsentNoticeVersionService versionService;
    @Autowired
    private ConsentNoticeVersionRepository versionRepository;
    @Autowired
    private ConsentTemplateSetService templateSetService;
    @Autowired
    private NoticeDocumentComposer composer;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private TestDataSetupService.TestOrganisationData organisationA;
    private TestDataSetupService.TestOrganisationData organisationB;
    private String publishedVersion;
    private String draftVersion;

    @Before
    public void setUp() throws Exception {
        super.setUp();
    }

    @Test
    public void releasedAndDraftWordingSetsAreConvertedWhole() {
        aPublishedNoticeAndAnotherOrganisationsDraft();
        JsonObject now = TestConsentNoticeService.noticeV1();

        inTheOldShape(() -> {
            assertTrue(structure("notice.v1").containsKey("tags"));
            assertEquals("Information: {{items}}.", english("notice.v1").get("notice.information"));

            migrate();

            for (String set : List.of("notice.v1", "notice.v2")) {
                assertEquals(set, now.get("structure"), structure(set));
                assertEquals(set, ((Map<?, ?>) now.get("languages")).get("en"), english(set));
            }
            assertEquals("released", jdbcTemplate.queryForObject("select status from consent_template_set where name = 'notice.v1'", String.class));
        });
    }

    @Test
    public void everyOrganisationsPurposesAreSortedIntoTheThreeLists() {
        aPublishedNoticeAndAnotherOrganisationsDraft();

        inTheOldShape(() -> {
            setTagCodes(publishedVersion, "SCREENING", "ORAL_CANCER", "PHOTOS_TAKEN", "BREAST_CANCER", "HOME_VISITS");
            setTagCodes(draftVersion, "DOCUMENT_SCANNED", "NOT_IN_THE_SET", "DIABETES", "PHONE_CALLS");
            assertTrue("the login the server migrates with owns the table, so row level security hides no organisation from it",
                    jdbcTemplate.queryForObject("select tableowner = current_user from pg_tables where schemaname = 'public' and tablename = 'consent_notice_purpose'", Boolean.class));

            migrate();

            assertEquals(List.of("[\"ORAL_CANCER\", \"BREAST_CANCER\"]", "[\"PHOTOS_TAKEN\", \"HOME_VISITS\"]", "[\"SCREENING\"]"), codes(publishedVersion));
            assertEquals("a code its set doesn't have is kept as an internal tag",
                    List.of("[\"DIABETES\"]", "[\"PHONE_CALLS\"]", "[\"DOCUMENT_SCANNED\", \"NOT_IN_THE_SET\"]"), codes(draftVersion));
            assertEquals(Integer.valueOf(0), jdbcTemplate.queryForObject(
                    "select count(*)::int from information_schema.columns where table_schema = 'public' and column_name = 'tag_codes'", Integer.class));
        });
    }

    @Test
    public void aPublishedNoticeKeepsItsTextAndStillComposesToIt() {
        aPublishedNoticeAndAnotherOrganisationsDraft();
        String frozen = documents();

        inTheOldShape(() -> {
            setTagCodes(publishedVersion, "SCREENING", "ORAL_CANCER");

            migrate();

            assertEquals(frozen, documents());
            entityManager.clear();
            asAdmin(organisationA);
            ConsentNoticeVersion version = versionRepository.findByUuid(publishedVersion);
            try {
                assertEquals(mapper.readTree(frozen).get("en"), mapper.readTree(mapper.writeValueAsString(composer.compose(version, Locale.en))));
            } catch (IOException e) {
                throw new AssertionError(e);
            }
        });
    }

    /**
     * A code whose old flags gave it two jobs keeps both: it fills the conditions and adds its sentence.
     */
    @Test
    public void aCodeThatDidTwoJobsGoesIntoBothLists() {
        aPublishedNoticeAndAnotherOrganisationsDraft();

        inTheOldShape(() -> {
            withTriggersOff(() -> jdbcTemplate.update("update consent_template_set set structure = jsonb_set(structure, '{tags,DIABETES}', " +
                    "'{\"group\": \"DOMAIN\", \"disclosure\": true, \"deprecatedIn\": \"notice.v2\"}')"));
            setTagCodes(draftVersion, "DIABETES");

            migrate();

            assertEquals(List.of("[\"DIABETES\"]", "[\"DIABETES\"]", "[]"), codes(draftVersion));
            assertEquals(Map.of("deprecatedIn", "notice.v2"), ((Map<?, ?>) structure("notice.v1").get("conditions")).get("DIABETES"));
            assertEquals(Map.of("group", "DOMAIN", "deprecatedIn", "notice.v2"), ((Map<?, ?>) structure("notice.v1").get("collectionMethods")).get("DIABETES"));
        });
    }

    @Test
    public void theLocksAreBackOnAfterwards() {
        aPublishedNoticeAndAnotherOrganisationsDraft();

        inTheOldShape(() -> {
            migrate();

            assertEquals(LOCKS, locksOn());
            assertTrue(refusal("update consent_template_set set name = 'changed' where name = 'notice.v1'").contains("is released"));
            assertTrue(refusal("update consent_template_set_language set content = '{}'").contains("is released"));
            assertTrue(refusal("update consent_notice_purpose set name = 'changed' where consent_notice_version_id = " +
                    "(select id from consent_notice_version where status = 'published')").contains("published"));
        });
    }

    @Test
    public void aFailedMigrationChangesNothingAndLeavesTheLocksOn() {
        aPublishedNoticeAndAnotherOrganisationsDraft();

        inTheOldShape(() -> {
            withTriggersOff(() -> jdbcTemplate.update("update consent_notice_purpose set tag_codes = '5'"));
            jdbcTemplate.execute("savepoint before_migration");

            assertThrows(DataAccessException.class, this::migrate);

            jdbcTemplate.execute("rollback to savepoint before_migration");
            assertEquals(LOCKS, locksOn());
            assertTrue(structure("notice.v1").containsKey("tags"));
        });
    }

    @Test
    public void aServerWithNoConsentDataOnlyGetsTheColumns() {
        inTheOldShape(() -> {
            migrate();

            assertEquals(LOCKS, locksOn());
            assertEquals(List.of("collection_method_codes", "condition_codes", "internal_tag_codes"), jdbcTemplate.queryForList(
                    "select column_name from information_schema.columns where table_name = 'consent_notice_purpose' and table_schema = 'public'" +
                            " and column_name in ('tag_codes', 'condition_codes', 'collection_method_codes', 'internal_tag_codes')" +
                            " and is_nullable = 'NO' and column_default = '''[]''::jsonb' order by 1", String.class));
        });
    }

    // ---- today's data ----

    private void aPublishedNoticeAndAnotherOrganisationsDraft() {
        organisationA = testDataSetupService.setupOrganisation("splittagsa");
        organisationB = testDataSetupService.setupOrganisation("splittagsb");
        testConsentNoticeService.releaseNoticeV1(null);
        String releasedSet = templateSetService.getLatestReleased().getUuid();
        templateSetService.createDraftFrom(releasedSet, "notice.v2");

        SubjectType personA = person(organisationA);
        ConsentNoticeVersion published = testConsentNoticeService.publishableDraft(personA);
        versionService.publish(published.getUuid(), "2026.1.0", true);
        publishedVersion = published.getUuid();
        draftVersion = testConsentNoticeService.publishableDraft(person(organisationB)).getUuid();
        // The server's own login, as a migration runs: no organisation, so no organisation login either
        setUser(userRepository.getDefaultSuperAdmin());
    }

    private SubjectType person(TestDataSetupService.TestOrganisationData organisation) {
        asAdmin(organisation);
        testConsentNoticeService.giveContact(organisationRepository.findOne(organisation.getOrganisationId()));
        return testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
    }

    private void asAdmin(TestDataSetupService.TestOrganisationData organisation) {
        User admin = organisation.getUser();
        setUser(admin);
        if (!userRepository.hasAllPrivileges(admin.getId())) {
            Group administrators = groupRepository.save(new TestGroupBuilder().withMandatoryFieldsForNewEntity().withAllPrivileges(true).build());
            userGroupRepository.save(new TestUserGroupBuilder().withGroup(administrators).withUser(admin).build());
        }
    }

    // ---- the old shape, and the migration ----

    /**
     * Runs the test in one transaction, over tables put back into the old shape, and rolls it back.
     */
    private void inTheOldShape(Runnable test) {
        new TransactionTemplate(transactionManager).executeWithoutResult(transaction -> {
            transaction.setRollbackOnly();
            jdbcTemplate.execute("alter table consent_notice_purpose add column tag_codes jsonb not null default '[]'::jsonb");
            withTriggersOff(() -> {
                jdbcTemplate.update("update consent_notice_purpose set tag_codes = condition_codes || collection_method_codes || internal_tag_codes");
                for (Map<String, Object> set : jdbcTemplate.queryForList("select id, structure::text as structure from consent_template_set")) {
                    jdbcTemplate.update("update consent_template_set set structure = ?::jsonb where id = ?", json(oldStructure(parse(set.get("structure")))), set.get("id"));
                }
                for (Map<String, Object> language : jdbcTemplate.queryForList("select id, content::text as content from consent_template_set_language")) {
                    jdbcTemplate.update("update consent_template_set_language set content = ?::jsonb where id = ?", json(oldContent(parse(language.get("content")))), language.get("id"));
                }
            });
            jdbcTemplate.execute("alter table consent_notice_purpose drop column condition_codes, drop column collection_method_codes, drop column internal_tag_codes");
            test.run();
        });
    }

    private void migrate() {
        String sql;
        try {
            sql = new ClassPathResource(MIGRATION).getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        jdbcTemplate.execute((StatementCallback<Boolean>) statement -> statement.execute(sql));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> oldStructure(Map<String, Object> structure) {
        Map<String, Object> tags = new LinkedHashMap<>();
        ((Map<String, Object>) structure.remove("conditions")).forEach((code, attributes) -> tags.put(code, tag(attributes, "DOMAIN", false)));
        ((Map<String, Object>) structure.remove("collectionMethods")).forEach((code, attributes) -> tags.put(code, tag(attributes, null, true)));
        ((Map<String, Object>) structure.remove("internalTags")).forEach((code, attributes) -> tags.put(code, tag(attributes, null, false)));
        structure.put("tags", tags);
        ((Map<String, Map<String, List<Map<String, Object>>>>) structure.get("domainSamples")).values().forEach(sample -> sample.get("purposes").forEach(purpose -> {
            List<Object> codes = new ArrayList<>((List<Object>) purpose.remove("conditions"));
            codes.addAll((List<Object>) purpose.remove("collectionMethods"));
            codes.addAll((List<Object>) purpose.remove("internalTags"));
            purpose.put("tags", codes);
        }));
        return structure;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> tag(Object attributes, String group, boolean disclosure) {
        Map<String, Object> tag = new LinkedHashMap<>((Map<String, Object>) attributes);
        if (group != null) tag.put("group", group);
        tag.put("disclosure", disclosure);
        return tag;
    }

    private static Map<String, Object> oldContent(Map<String, Object> content) {
        Map<String, Object> old = new LinkedHashMap<>();
        content.forEach((key, value) -> {
            String text = (String) value;
            for (Map.Entry<String, String> blank : OLD_BLANKS.entrySet()) text = text.replace(blank.getKey(), blank.getValue());
            old.put(key.replaceFirst("^(conditions|collectionMethods|internalTags)\\.", "tags.")
                    .replaceFirst("^(collectionMethodGroup|internalTagGroup)\\.", "tagGroup.")
                    .replaceFirst("^collectionMethodSentence\\.", "disclosureSentence."), text);
        });
        old.put("tagGroup.DOMAIN", "Domain");
        return old;
    }

    private void withTriggersOff(Runnable change) {
        for (String state : List.of("disable", "enable")) {
            jdbcTemplate.execute("alter table consent_template_set " + state + " trigger consent_template_set_lock");
            jdbcTemplate.execute("alter table consent_template_set_language " + state + " trigger consent_template_set_language_lock");
            jdbcTemplate.execute("alter table consent_notice_purpose " + state + " trigger consent_notice_purpose_freeze");
            if ("disable".equals(state)) change.run();
        }
    }

    private void setTagCodes(String versionUuid, String... codes) {
        withTriggersOff(() -> assertEquals(1, jdbcTemplate.update("update consent_notice_purpose set tag_codes = ?::jsonb where consent_notice_version_id = " +
                "(select id from consent_notice_version where uuid = ?)", json(List.of(codes)), versionUuid)));
    }

    // ---- what is there now ----

    private List<String> codes(String versionUuid) {
        Map<String, Object> row = jdbcTemplate.queryForMap("select condition_codes::text c, collection_method_codes::text m, internal_tag_codes::text i from consent_notice_purpose" +
                " where consent_notice_version_id = (select id from consent_notice_version where uuid = ?)", versionUuid);
        return List.of((String) row.get("c"), (String) row.get("m"), (String) row.get("i"));
    }

    private Map<String, Object> structure(String set) {
        return parse(jdbcTemplate.queryForObject("select structure::text from consent_template_set where name = ?", String.class, set));
    }

    private Map<String, Object> english(String set) {
        return parse(jdbcTemplate.queryForObject("select l.content::text from consent_template_set_language l join consent_template_set s on s.id = l.template_set_id" +
                " where s.name = ? and l.locale = 'en'", String.class, set));
    }

    private String documents() {
        return jdbcTemplate.queryForObject("select documents::text from published_consent_notice", String.class);
    }

    private List<String> locksOn() {
        return jdbcTemplate.queryForList("select tgname::text from pg_trigger where tgname in ('consent_notice_purpose_freeze', " +
                "'consent_template_set_language_lock', 'consent_template_set_lock') and tgenabled = 'O' order by 1", String.class);
    }

    private String refusal(String sql) {
        jdbcTemplate.execute("savepoint attempt");
        String message = assertThrows(DataAccessException.class, () -> jdbcTemplate.update(sql)).getMostSpecificCause().getMessage();
        jdbcTemplate.execute("rollback to savepoint attempt");
        return message;
    }

    private Map<String, Object> parse(Object json) {
        try {
            return mapper.readValue((String) json, JsonObject.class);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private String json(Object value) {
        try {
            return mapper.writeValueAsString(value);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }
}
