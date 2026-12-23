package org.avni.server.web.consent;

import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.*;
import org.avni.server.domain.factory.UserBuilder;
import org.avni.server.domain.factory.access.TestGroupBuilder;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.domain.factory.txn.SubjectBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.framework.security.AuthenticationFilter;
import org.avni.server.service.builder.*;
import org.avni.server.service.consent.ConsentNoticeVersionService;
import org.junit.Before;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.*;

import static org.junit.Assert.assertEquals;

/**
 * One organisation with a catchment holding address 1 (address 2 is outside it), a subject type with a published
 * notice, and a person in address 1. The first user is an organisation admin; the second shares the plain group, which
 * can view the subject type and nothing else. Everything goes over HTTP, as a phone calls it.
 */
public abstract class ConsentIntegrationTestBase extends AbstractControllerIntegrationTest {
    protected static final String BEGINNING = "1900-01-01T00:00:00.000Z";
    protected static final String FAR_FUTURE = "2100-01-01T00:00:00.000Z";

    @Autowired
    protected TestDataSetupService testDataSetupService;
    @Autowired
    protected TestSubjectTypeService testSubjectTypeService;
    @Autowired
    protected TestConsentNoticeService testConsentNoticeService;
    @Autowired
    protected TestSubjectService testSubjectService;
    @Autowired
    protected TestGroupService testGroupService;
    @Autowired
    protected ConsentNoticeVersionService versionService;
    @Autowired
    protected GroupRepository groupRepository;
    @Autowired
    protected UserGroupRepository userGroupRepository;
    @Autowired
    protected JdbcTemplate jdbcTemplate;

    protected TestDataSetupService.TestOrganisationData own;
    protected TestDataSetupService.TestCatchmentData catchment;
    protected SubjectType subjectType;
    protected String noticeUuid;
    protected Individual person;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        own = testDataSetupService.setupOrganisation("consentown");
        catchment = testDataSetupService.setupACatchment();
        testConsentNoticeService.releaseNoticeV1(null);
        subjectType = subjectTypeWithNotice(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setType(org.avni.server.application.Subject.Person));
        noticeUuid = publishedNoticeOf(subjectType);
        for (User user : List.of(own.getUser(), own.getUser2())) {
            userRepository.save(new UserBuilder(userRepository.findByUsername(user.getUsername())).withCatchment(catchment.getCatchment()).withOperatingIndividualScope(OperatingIndividualScope.ByCatchment).build());
        }
        person = personIn(subjectType, catchment.getAddressLevel1());
    }

    protected SubjectType subjectTypeWithNotice(SubjectTypeBuilder builder) {
        asAdmin();
        SubjectType created = testSubjectTypeService.createWithDefaults(builder.build());
        testConsentNoticeService.giveContact(organisationRepository.findOne(own.getOrganisationId()));
        testGroupService.giveViewSubjectPrivilegeTo(own.getGroup(), created);
        return created;
    }

    protected String publishedNoticeOf(SubjectType type) {
        asAdmin();
        return versionService.publish(testConsentNoticeService.publishableDraft(type).getUuid(), "2026.1.0", true).getUuid();
    }

    protected Individual personIn(SubjectType type, AddressLevel address) {
        asAdmin();
        return testSubjectService.save(new SubjectBuilder().withMandatoryFieldsForNewEntity().withSubjectType(type).withLocation(address).build());
    }

    protected void asAdmin() {
        User admin = own.getUser();
        setUser(admin);
        if (!userRepository.hasAllPrivileges(admin.getId())) {
            Group administrators = groupRepository.save(new TestGroupBuilder().withMandatoryFieldsForNewEntity().withAllPrivileges(true).build());
            userGroupRepository.save(new TestUserGroupBuilder().withGroup(administrators).withUser(admin).build());
        }
    }

    protected Map<String, Object> consentBody(String uuid, Individual individual, String notice) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("uuid", uuid);
        body.put("individualUUID", individual.getUuid());
        body.put("publishedNoticeUuid", notice);
        body.put("noticeLanguage", "en");
        body.put("consentDate", "2026-12-20");
        body.put("savedDateTime", "2026-12-20T15:42:10+05:30");
        body.put("signer", "PARENT_OR_GUARDIAN_OF_MINOR");
        body.put("guardianName", "Sita");
        body.put("guardianRelationship", "Mother");
        body.put("guardianPhone", "9000000000");
        body.put("guardianIdentifiedBy", "ID_SEEN");
        body.put("guardianIdentifiedByNote", null);
        body.put("guardianshipBasis", "NO_FORMAL_ORDER");
        body.put("reviewFlagged", false);
        body.put("fieldWorkerConfirmed", true);
        body.put("source", "app");
        body.put("voided", false);
        body.put("observations", new ArrayList<>());
        return body;
    }

    protected Map<String, Object> withdrawalBody(String uuid, Individual individual, String consentUuid, String notice) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("uuid", uuid);
        body.put("individualUUID", individual.getUuid());
        body.put("consentUuid", consentUuid);
        body.put("publishedNoticeUuid", notice);
        body.put("noticeLanguage", notice == null ? null : "en");
        body.put("withdrawalDate", "2026-12-21");
        body.put("savedDateTime", "2026-12-21T09:00:00+05:30");
        body.put("requestedBy", "Self");
        body.put("method", "Verbal");
        body.put("reason", "Moved away");
        body.put("source", "app");
        body.put("voided", false);
        body.put("observations", new ArrayList<>());
        return body;
    }

    protected ResponseEntity<String> postAs(User user, String path, Map<String, Object> body) {
        actAs(user);
        return template.postForEntity(path, body, String.class);
    }

    protected Map<String, Object> pull(User user, String path, String subjectTypeUuid, String lastModifiedDateTime) throws Exception {
        actAs(user);
        UriComponentsBuilder uri = UriComponentsBuilder.fromPath(path)
                .queryParam("lastModifiedDateTime", lastModifiedDateTime)
                .queryParam("now", FAR_FUTURE)
                .queryParam("size", "100")
                .queryParam("page", "0");
        if (subjectTypeUuid != null) uri.queryParam("subjectTypeUuid", subjectTypeUuid);
        ResponseEntity<String> response = template.getForEntity(uri.toUriString(), String.class);
        assertEquals(response.getBody(), 200, response.getStatusCode().value());
        return readMap(response.getBody());
    }

    @SuppressWarnings("unchecked")
    protected static List<Map<String, Object>> embedded(Map<String, Object> body, String key) {
        Map<String, Object> embedded = (Map<String, Object>) body.get("_embedded");
        if (embedded == null) return List.of();
        return (List<Map<String, Object>>) embedded.getOrDefault(key, List.of());
    }

    protected static List<Object> uuids(List<Map<String, Object>> records) {
        return records.stream().map(record -> record.get("uuid")).toList();
    }

    @SuppressWarnings("unchecked")
    protected static Map<String, Object> readMap(String json) throws Exception {
        return mapper.readValue(json, Map.class);
    }

    protected void actAs(User user) {
        String username = user.getUsername();
        template.getRestTemplate().setInterceptors(Collections.singletonList((request, body, execution) -> {
            request.getHeaders().add(AuthenticationFilter.USER_NAME_HEADER, username);
            return execution.execute(request, body);
        }));
    }

    protected Map<String, Object> row(String table, String uuid) {
        return jdbcTemplate.queryForMap("select * from " + table + " where uuid = ?", uuid);
    }

    protected int count(String table) {
        return jdbcTemplate.queryForObject("select count(*)::int from " + table + " where organisation_id = ?", Integer.class, own.getOrganisationId());
    }
}
