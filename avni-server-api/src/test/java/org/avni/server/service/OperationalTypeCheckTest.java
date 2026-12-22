package org.avni.server.service;

import org.avni.server.dao.*;
import org.avni.server.domain.OperationalProgram;
import org.avni.server.domain.OperationalSubjectType;
import org.avni.server.domain.Program;
import org.avni.server.domain.SubjectType;
import org.junit.Before;
import org.junit.Test;

import java.util.Optional;

import static org.junit.Assert.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class OperationalTypeCheckTest {
    private SubjectTypeRepository subjectTypeRepository;
    private ProgramRepository programRepository;
    private OperationalSubjectTypeRepository operationalSubjectTypeRepository;
    private OperationalProgramRepository operationalProgramRepository;
    private OperationalTypeCheck check;

    @Before
    public void setUp() {
        subjectTypeRepository = mock(SubjectTypeRepository.class);
        programRepository = mock(ProgramRepository.class);
        operationalSubjectTypeRepository = mock(OperationalSubjectTypeRepository.class);
        operationalProgramRepository = mock(OperationalProgramRepository.class);
        check = new OperationalTypeCheck(subjectTypeRepository, programRepository, mock(EncounterTypeRepository.class),
                operationalSubjectTypeRepository, operationalProgramRepository, mock(OperationalEncounterTypeRepository.class));
    }

    @Test
    public void unknownUuidIsRefusedNamingIt() {
        assertEquals(Optional.of("Program with uuid p-1 doesn't exist"), check.program("p-1", 1L));
    }

    @Test
    public void typeNotOperationalHereIsRefusedNamingIt() {
        Program program = new Program();
        program.setName("Pregnancy");
        when(programRepository.findByUuid("p-1")).thenReturn(program);

        assertEquals(Optional.of("Program 'Pregnancy' (p-1) is not available in this organisation"), check.program("p-1", 1L));
    }

    @Test
    public void operationalTypeIsReturned() {
        SubjectType person = new SubjectType();
        person.setName("Person");
        when(subjectTypeRepository.findByUuid("st-1")).thenReturn(person);
        when(operationalSubjectTypeRepository.findBySubjectTypeAndOrganisationId(person, 1L)).thenReturn(new OperationalSubjectType());

        assertEquals(Optional.empty(), check.subjectType("st-1", 1L));
        assertEquals(person, check.findSubjectType("st-1"));
    }
}
