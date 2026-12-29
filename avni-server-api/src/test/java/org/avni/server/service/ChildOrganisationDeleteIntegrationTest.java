package org.avni.server.service;

import org.avni.server.application.Subject;
import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.GroupRepository;
import org.avni.server.dao.UserGroupRepository;
import org.avni.server.domain.Group;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.factory.access.TestUserGroupBuilder;
import org.avni.server.domain.factory.txn.SubjectBuilder;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.service.builder.TestConceptService;
import org.avni.server.service.builder.TestDataSetupService;
import org.avni.server.service.builder.TestDataSetupService.TestOrganisationData;
import org.avni.server.service.builder.TestSubjectService;
import org.avni.server.service.builder.TestSubjectTypeService;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.jdbc.Sql;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A child organisation sees its parent's setup, but deleting the child's setup deletes only the child's own rows
 * (avniproject/avni-server#1162).
 */
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
public class ChildOrganisationDeleteIntegrationTest extends AbstractControllerIntegrationTest {
    private static final List<String> SETUP_TABLES = List.of("concept", "concept_answer", "subject_type", "operational_subject_type");
    private static final List<String> ADMIN_CONFIG_TABLES = List.of("address_level_type", "address_level", "catchment");
    private static final List<String> RECREATED_TABLES = List.of("gender", "dashboard", "organisation_config");

    @Autowired
    private ImplementationService implementationService;
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private TestConceptService testConceptService;
    @Autowired
    private TestSubjectTypeService testSubjectTypeService;
    @Autowired
    private TestSubjectService testSubjectService;
    @Autowired
    private GroupRepository groupRepository;
    @Autowired
    private UserGroupRepository userGroupRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TestOrganisationData parent;
    private TestOrganisationData child;
    private TestOrganisationData sibling;
    private SubjectType parentSubjectType;

    @Before
    public void setUp() throws Exception {
        super.setUp();
        parent = organisationWithSetup("deleteparent", "Parent");
        parentSubjectType = testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setType(Subject.Person).build());
        child = organisationWithSetup("deletechild", "Child");
        sibling = testDataSetupService.setupOrganisation("deletesibling");
        setParent(child, parent.getOrganisationId());
        setParent(sibling, parent.getOrganisationId());
        jdbcTemplate.update("update public.organisation set category_id = (select id from public.organisation_category where name = 'Dev') where id = ?", child.getOrganisationId());
    }

    @After
    public void detachTheParent() {
        setParent(child, null);
        setParent(sibling, null);
    }

    @Test
    public void deletingAChildsSetupLeavesItsParentsSetup() {
        Map<String, Integer> parentRowsBefore = rowsOf(parent);

        setUser(child.getUser());
        implementationService.deleteImplementationData(true, true);

        assertEquals(parentRowsBefore, rowsOf(parent));
        Map<String, Integer> childRows = rowsOf(child);
        SETUP_TABLES.forEach(table -> assertEquals(table, Integer.valueOf(0), childRows.get(table)));
        ADMIN_CONFIG_TABLES.forEach(table -> assertEquals(table, Integer.valueOf(0), childRows.get(table)));
        RECREATED_TABLES.forEach(table -> assertTrue(table, childRows.get(table) > 0));
    }

    @Test
    public void deletingAChildsSetupWorksWhenASiblingUsesTheParentsSetup() {
        setUser(sibling.getUser());
        testSubjectService.save(new SubjectBuilder().withMandatoryFieldsForNewEntity().withSubjectType(parentSubjectType).build());

        setUser(child.getUser());
        implementationService.deleteImplementationData(true, false);

        assertEquals(Integer.valueOf(0), rowsOf(child).get("subject_type"));
        assertEquals(1, count("individual", sibling));
    }

    private TestOrganisationData organisationWithSetup(String suffix, String prefix) {
        TestOrganisationData data = testDataSetupService.setupOrganisation(suffix);
        Group administrators = groupRepository.findByNameAndOrganisationId(Group.Administrators, data.getOrganisationId());
        userGroupRepository.save(new TestUserGroupBuilder().withGroup(administrators).withUser(data.getUser()).build());
        testConceptService.createCodedConcept(prefix + " concept", prefix + " answer");
        testSubjectTypeService.createWithDefaults(new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setType(Subject.Person).build());
        testDataSetupService.setupACatchment();
        return data;
    }

    private void setParent(TestOrganisationData organisation, Long parentId) {
        setUser(userRepository.getDefaultSuperAdmin());
        jdbcTemplate.update("update public.organisation set parent_organisation_id = ? where id = ?", parentId, organisation.getOrganisationId());
    }

    private Map<String, Integer> rowsOf(TestOrganisationData organisation) {
        Map<String, Integer> rows = new LinkedHashMap<>();
        for (List<String> tables : List.of(SETUP_TABLES, ADMIN_CONFIG_TABLES, RECREATED_TABLES))
            tables.forEach(table -> rows.put(table, count(table, organisation)));
        return rows;
    }

    private int count(String table, TestOrganisationData organisation) {
        setUser(userRepository.getDefaultSuperAdmin());
        return jdbcTemplate.queryForObject("select count(*)::int from public." + table + " where organisation_id = ?", Integer.class, organisation.getOrganisationId());
    }
}
