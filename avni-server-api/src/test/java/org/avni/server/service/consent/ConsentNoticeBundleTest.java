package org.avni.server.service.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.Organisation;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.User;
import org.avni.server.domain.consent.ConsentNoticeVersion;
import org.avni.server.domain.factory.access.TestGroupBuilder;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.BundleService;
import org.avni.server.service.builder.TestConsentNoticeService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.avni.server.web.request.consent.ConsentPersonalDataItemContract;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.*;

/**
 * The metadata bundle's notice files: the organisation's data items and its notice drafts' parts, never a published
 * notice. Organisations A and B share an organisation group.
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ConsentNoticeBundleTest extends AbstractControllerIntegrationTest {
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestConsentNoticeService testConsentNoticeService;
    @Autowired
    private ConsentNoticeVersionService versionService;
    @Autowired
    private ConsentPersonalDataItemService dataItemService;
    @Autowired
    private BundleService bundleService;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TestDataSetupService.TestOrganisationData a;
    private TestDataSetupService.TestOrganisationData b;
    private SubjectType aPerson;
    private SubjectType aHousehold;
    private SubjectType bPerson;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        a = testDataSetupService.setupOrganisation("bundlea");
        b = testDataSetupService.setupOrganisation("bundleb");
        testConsentNoticeService.releaseNoticeV1(null);
        Long groupId = jdbcTemplate.queryForObject("insert into public.organisation_group (name, db_user, account_id) select 'Bundle group', 'bundle_group_login', account_id from public.organisation where id = ? returning id",
                Long.class, a.getOrganisationId());
        for (TestDataSetupService.TestOrganisationData member : List.of(a, b)) {
            jdbcTemplate.update("insert into public.organisation_group_organisation (name, organisation_group_id, organisation_id) values ('member', ?, ?)", groupId, member.getOrganisationId());
        }
        asAdmin(a);
        aPerson = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
        aHousehold = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Household").build());
        testConsentNoticeService.giveContact(organisationRepository.findOne(a.getOrganisationId()));
        asAdmin(b);
        bPerson = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setName("Person").build());
    }

    @After
    public void removeTheGroup() {
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("delete from public.organisation_group_organisation where organisation_group_id in (select id from public.organisation_group where db_user = 'bundle_group_login')");
        jdbcTemplate.update("delete from public.organisation_group where db_user = 'bundle_group_login'");
    }

    @Test
    public void exportCarriesOnlyThisOrganisationsItemsAndDraft() throws Exception {
        asAdmin(b);
        testConsentNoticeService.publishableDraft(bPerson);
        dataItemService.create(new ConsentPersonalDataItemContract("b-item", "Boat", "LIVELIHOODS", false, null, null));
        asAdmin(a);
        dataItemService.create(new ConsentPersonalDataItemContract("a-item", "Ration card", "ID_NUMBERS", false, null, null));
        dataItemService.voidItem(dataItemService.create(new ConsentPersonalDataItemContract("a-gone", "Old", "ID_NUMBERS", false, null, null)).getUuid());
        ConsentNoticeVersion live = testConsentNoticeService.publishableDraft(aPerson);
        versionService.publish(live.getUuid(), "2026.1.0", true);
        ConsentNoticeVersion draft = versionService.cloneToDraft(live.getUuid());

        Map<String, String> files = export(a);

        List<Map<?, ?>> items = mapper.readValue(files.get("consentPersonalDataItems.json"), List.class);
        assertEquals(List.of("a-item", "a-gone"), items.stream().map(item -> item.get("uuid")).toList());
        assertEquals(true, items.get(1).get("voided"));
        assertEquals(List.of("uuid", "name", "groupCode", "isSensitive", "translations", "voided"), List.copyOf(items.get(0).keySet()));
        List<Map<?, ?>> elements = mapper.readValue(files.get("consentNoticeElements.json"), List.class);
        assertEquals(1, elements.size());
        Map<?, ?> entry = elements.get(0);
        assertEquals(aPerson.getUuid(), entry.get("subjectTypeUuid"));
        assertEquals(List.of("version", "subjectTypeUuid", "domain", "headingCode", "retentionCount", "retentionUnit", "retentionTrigger",
                "withdrawalChannels", "withdrawalEffect", "replyDays", "purposes", "recipients"), List.copyOf(entry.keySet()));
        assertNull(entry.get("version"));
        List<?> draftPurposeUuids = jdbcTemplate.queryForList("select p.uuid from consent_notice_purpose p join consent_notice_version v on v.id = p.consent_notice_version_id where v.uuid = ?", String.class, draft.getUuid());
        assertEquals(draftPurposeUuids, ((List<?>) entry.get("purposes")).stream().map(p -> ((Map<?, ?>) p).get("uuid")).toList());
        assertFalse(files.get("consentNoticeElements.json").contains(draft.getUuid()));
    }

    /**
     * Himesh, 10 Dec: elements behind a published version stay behind, and nothing of a published notice leaves.
     */
    @Test
    public void publishedNoticeIsNeverExported() throws Exception {
        asAdmin(a);
        ConsentNoticeVersion live = testConsentNoticeService.publishableDraft(aPerson);
        versionService.publish(live.getUuid(), "2026.1.0", true);
        ConsentNoticeVersion householdDraft = versionService.createDraft(aHousehold);

        Map<String, String> files = export(a);

        List<Map<?, ?>> elements = mapper.readValue(files.get("consentNoticeElements.json"), List.class);
        assertEquals(List.of(aHousehold.getUuid()), elements.stream().map(e -> e.get("subjectTypeUuid")).toList());
        String everything = String.join("\n", files.values());
        assertFalse(everything.contains(live.getUuid()));
        assertFalse(everything.contains(householdDraft.getUuid()));
        assertFalse(everything.contains("publishedConsentNotice"));
        assertFalse(everything.contains("published_consent_notice"));
        assertFalse(everything.contains("2026.1.0"));
        assertFalse(files.keySet().stream().anyMatch(name -> name.toLowerCase().contains("published")));
    }

    private Map<String, String> export(TestDataSetupService.TestOrganisationData organisation) throws Exception {
        Organisation org = organisationRepository.findOne(organisation.getOrganisationId());
        byte[] zip = bundleService.createBundle(org, false).toByteArray();
        Map<String, String> files = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) files.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        return files;
    }

    private User asAdmin(TestDataSetupService.TestOrganisationData organisation) {
        User admin = organisation.getUser();
        setUser(admin);
        if (!userRepository.hasAllPrivileges(admin.getId())) {
            Group administrators = groupRepository.save(new TestGroupBuilder().withMandatoryFieldsForNewEntity().withAllPrivileges(true).build());
            userGroupRepository.save(new TestUserGroupBuilder().withGroup(administrators).withUser(admin).build());
        }
        return admin;
    }
}
