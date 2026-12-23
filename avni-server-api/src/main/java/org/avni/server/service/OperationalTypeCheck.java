package org.avni.server.service;

import org.avni.server.dao.*;
import org.avni.server.domain.EncounterType;
import org.avni.server.domain.Program;
import org.avni.server.domain.SubjectType;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Whether a subject type, programme or encounter type exists and is in use (has its operational row) in an
 * organisation. Answers the problem as a sentence instead of throwing, so a caller inside a transaction can collect
 * every problem without a caught exception marking the transaction for rollback.
 */
@Component
public class OperationalTypeCheck {
    private final SubjectTypeRepository subjectTypeRepository;
    private final ProgramRepository programRepository;
    private final EncounterTypeRepository encounterTypeRepository;
    private final OperationalSubjectTypeRepository operationalSubjectTypeRepository;
    private final OperationalProgramRepository operationalProgramRepository;
    private final OperationalEncounterTypeRepository operationalEncounterTypeRepository;

    public OperationalTypeCheck(SubjectTypeRepository subjectTypeRepository, ProgramRepository programRepository,
                                EncounterTypeRepository encounterTypeRepository,
                                OperationalSubjectTypeRepository operationalSubjectTypeRepository,
                                OperationalProgramRepository operationalProgramRepository,
                                OperationalEncounterTypeRepository operationalEncounterTypeRepository) {
        this.subjectTypeRepository = subjectTypeRepository;
        this.programRepository = programRepository;
        this.encounterTypeRepository = encounterTypeRepository;
        this.operationalSubjectTypeRepository = operationalSubjectTypeRepository;
        this.operationalProgramRepository = operationalProgramRepository;
        this.operationalEncounterTypeRepository = operationalEncounterTypeRepository;
    }

    public Optional<String> subjectType(String uuid, long organisationId) {
        return problem(uuid, organisationId, "SubjectType", subjectTypeRepository::findByUuid,
                operationalSubjectTypeRepository::findBySubjectTypeAndOrganisationId, SubjectType::getName);
    }

    public Optional<String> program(String uuid, long organisationId) {
        return problem(uuid, organisationId, "Program", programRepository::findByUuid,
                operationalProgramRepository::findByProgramAndOrganisationId, Program::getName);
    }

    public Optional<String> encounterType(String uuid, long organisationId) {
        return problem(uuid, organisationId, "EncounterType", encounterTypeRepository::findByUuid,
                operationalEncounterTypeRepository::findByEncounterTypeAndOrganisationId, EncounterType::getName);
    }

    public SubjectType findSubjectType(String uuid) {
        return subjectTypeRepository.findByUuid(uuid);
    }

    public Program findProgram(String uuid) {
        return programRepository.findByUuid(uuid);
    }

    public EncounterType findEncounterType(String uuid) {
        return encounterTypeRepository.findByUuid(uuid);
    }

    /**
     * The problem with one uuid, if any, in the words CardService has always used: "%s with uuid %s doesn't exist"
     * and "%s '%s' (%s) is not available in this organisation".
     */
    public static <T> Optional<String> problem(String uuid, long organisationId, String entityTypeLabel,
                                               Function<String, T> findByUuid,
                                               BiFunction<T, Long, ?> findOperational,
                                               Function<T, String> nameOf) {
        T entity = findByUuid.apply(uuid);
        if (entity == null)
            return Optional.of(String.format("%s with uuid %s doesn't exist", entityTypeLabel, uuid));
        if (findOperational.apply(entity, organisationId) == null)
            return Optional.of(String.format("%s '%s' (%s) is not available in this organisation", entityTypeLabel, nameOf.apply(entity), uuid));
        return Optional.empty();
    }
}
