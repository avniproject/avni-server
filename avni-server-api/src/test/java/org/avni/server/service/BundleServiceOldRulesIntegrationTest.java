package org.avni.server.service;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.avni.server.application.RuleType;
import org.avni.server.common.AbstractControllerIntegrationTest;
import org.avni.server.dao.DbRoleRepository;
import org.avni.server.dao.RuleDependencyRepository;
import org.avni.server.dao.RuleRepository;
import org.avni.server.domain.Rule;
import org.avni.server.domain.RuleData;
import org.avni.server.domain.RuleDependency;
import org.avni.server.domain.RuledEntity;
import org.avni.server.domain.RuledEntityType;
import org.avni.server.service.builder.TestDataSetupService;
import org.hibernate.engine.spi.EntityEntry;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.persister.entity.EntityPersister;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.BEFORE_TEST_METHOD)
@Sql(value = {"/tear-down.sql"}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
@Transactional
public class BundleServiceOldRulesIntegrationTest extends AbstractControllerIntegrationTest {
    @Autowired
    private TestDataSetupService testDataSetupService;
    @Autowired
    private RuleRepository ruleRepository;
    @Autowired
    private RuleDependencyRepository ruleDependencyRepository;
    @Autowired
    private BundleService bundleService;
    @PersistenceContext
    private EntityManager entityManager;

    private TestDataSetupService.TestOrganisationData templateOrg;
    private TestDataSetupService.TestOrganisationData trialOrg;
    private Rule rule;

    @Before
    public void setupData() {
        templateOrg = testDataSetupService.setupOrganisation("tmpl1117");
        trialOrg = testDataSetupService.setupOrganisation("trial1117");
        setUser(templateOrg.getUser());

        RuleDependency ruleDependency = new RuleDependency();
        ruleDependency.assignUUID();
        ruleDependency.setOrganisationId(templateOrg.getOrganisationId());
        ruleDependency.setCode("module.exports = {};");
        ruleDependency.setChecksum("checksum");
        ruleDependency = ruleDependencyRepository.save(ruleDependency);

        RuledEntity entity = new RuledEntity();
        entity.setUuid(UUID.randomUUID().toString());
        entity.setType(RuledEntityType.Form);
        RuleData data = new RuleData();
        data.put("formUUID", entity.getUuid());
        rule = new Rule();
        rule.assignUUID();
        rule.setOrganisationId(templateOrg.getOrganisationId());
        rule.setRuleDependency(ruleDependency);
        rule.setEntity(entity);
        rule.setType(RuleType.Decision);
        rule.setName("Old decision rule");
        rule.setFnName("decide");
        rule.setData(data);
        rule.setExecutionOrder(1.0);
        rule = ruleRepository.save(rule);
        entityManager.flush();
        entityManager.clear();
    }

    @After
    public void restoreDbRole() {
        DbRoleRepository.setDbRoleNone(entityManager);
    }

    @Test
    public void aLoadedOldRuleIsNotDirty() {
        Rule loaded = ruleRepository.findByUuid(rule.getUuid());
        assertEquals(List.of(), dirtyProperties(loaded));
    }

    @Test
    public void exportingAnotherOrgsOldRulesLeavesNothingToWriteAsTheApplyingOrg() throws Exception {
        setUser(trialOrg.getUser());

        ByteArrayOutputStream bundle = bundleService.generateBundleForOrg(templateOrg.getOrganisationId());

        assertTrue(zipEntryNames(bundle).contains(String.format("oldRules/%s.json", rule.getUuid())));
        assertTrue(entityManager.unwrap(SessionImplementor.class).getPersistenceContextInternal()
                .getEntitiesByKey().values().stream().noneMatch(entity -> entity instanceof Rule));
        entityManager.flush();
    }

    private List<String> zipEntryNames(ByteArrayOutputStream bundle) throws IOException {
        List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bundle.toByteArray()))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) names.add(entry.getName());
        }
        return names;
    }

    private List<String> dirtyProperties(Object entity) {
        SessionImplementor session = entityManager.unwrap(SessionImplementor.class);
        EntityEntry entry = session.getPersistenceContextInternal().getEntry(entity);
        EntityPersister persister = entry.getPersister();
        int[] dirty = persister.findDirty(persister.getValues(entity), entry.getLoadedState(), entity, session);
        if (dirty == null) return List.of();
        return Arrays.stream(dirty).mapToObj(index -> persister.getPropertyNames()[index]).toList();
    }
}
