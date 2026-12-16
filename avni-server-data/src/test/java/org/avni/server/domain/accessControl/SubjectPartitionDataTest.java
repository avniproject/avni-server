package org.avni.server.domain.accessControl;

import org.avni.server.application.Subject;
import org.avni.server.domain.Individual;
import org.avni.server.domain.SubjectType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SubjectPartitionDataTest {
    @Test
    void userSubjectWithoutAddressOrSyncValueCanBePartitioned() {
        Individual subject = subject(Subject.User);

        SubjectPartitionData data = SubjectPartitionData.create(subject);

        assertNull(data.getAddressLevel());
        assertNull(data.getSync1ConceptValue());
    }

    @Test
    void nonUserSubjectWithoutAddressOrSyncValueIsRejected() {
        Individual subject = subject(Subject.Individual);

        assertThrows(IllegalArgumentException.class, () -> SubjectPartitionData.create(subject));
    }

    private static Individual subject(Subject type) {
        SubjectType subjectType = new SubjectType();
        subjectType.setType(type);
        Individual subject = new Individual();
        subject.setSubjectType(subjectType);
        return subject;
    }
}
