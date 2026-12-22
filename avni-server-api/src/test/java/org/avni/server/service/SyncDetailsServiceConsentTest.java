package org.avni.server.service;

import org.avni.server.application.Subject;
import org.avni.server.dao.ChecklistDetailRepository;
import org.avni.server.dao.EncounterTypeRepository;
import org.avni.server.dao.OperationalSubjectTypeRepository;
import org.avni.server.dao.application.FormMappingRepository;
import org.avni.server.domain.OperationalSubjectType;
import org.avni.server.domain.SubjectType;
import org.avni.server.domain.SyncableItem;
import org.avni.server.domain.accessControl.GroupPrivileges;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.domain.metadata.SubjectTypeBuilder;
import org.avni.server.domain.sync.SyncEntityName;
import org.avni.server.service.accessControl.GroupPrivilegeService;
import org.junit.Test;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A phone is offered consents and withdrawals for each Person and Individual subject type it can view, and for no
 * other: no other subject type can have consent on (avniproject/avni-server#1145), so none costs a count query.
 */
public class SyncDetailsServiceConsentTest {
    @Test
    public void syncDetailsOfferConsentPerViewableSubjectTypeOnly() {
        SubjectType person = subjectType("person", Subject.Person);
        SubjectType individual = subjectType("individual", Subject.Individual);
        SubjectType notViewable = subjectType("not-viewable", Subject.Person);
        SubjectType household = subjectType("household", Subject.Household);
        SubjectType group = subjectType("group", Subject.Group);
        SubjectType user = subjectType("user", Subject.User);
        OperationalSubjectTypeRepository subjectTypes = mock(OperationalSubjectTypeRepository.class);
        when(subjectTypes.findAll()).thenReturn(List.of(person, individual, notViewable, household, group, user).stream().map(SyncDetailsServiceConsentTest::operational).toList());
        GroupPrivileges privileges = mock(GroupPrivileges.class);
        when(privileges.hasPrivilege(eq(PrivilegeType.ViewSubject), any(), any(), any(), any())).thenAnswer(call -> call.getArgument(1) != notViewable);
        GroupPrivilegeService groupPrivilegeService = mock(GroupPrivilegeService.class);
        when(groupPrivilegeService.getGroupPrivileges()).thenReturn(privileges);
        SyncDetailsService service = new SyncDetailsService(subjectTypes, mock(EncounterTypeRepository.class),
                mock(FormMappingRepository.class), mock(ChecklistDetailRepository.class), mock(OrganisationConfigService.class), groupPrivilegeService);

        Set<SyncableItem> items = service.getAllSyncableItems(true, true);

        assertEquals(Set.of("person", "individual"), typesOffered(items, SyncEntityName.Consent));
        assertEquals(Set.of("person", "individual"), typesOffered(items, SyncEntityName.ConsentWithdrawal));
    }

    private static Set<String> typesOffered(Set<SyncableItem> items, SyncEntityName entityName) {
        return items.stream().filter(item -> item.getSyncEntityName() == entityName).map(SyncableItem::getEntityTypeUuid).collect(Collectors.toSet());
    }

    private static SubjectType subjectType(String uuid, Subject type) {
        return new SubjectTypeBuilder().setMandatoryFieldsForNewEntity().setUuid(uuid).setType(type).build();
    }

    private static OperationalSubjectType operational(SubjectType subjectType) {
        OperationalSubjectType operational = new OperationalSubjectType();
        operational.setSubjectType(subjectType);
        return operational;
    }
}
