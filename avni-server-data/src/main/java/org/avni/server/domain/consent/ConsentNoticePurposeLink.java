package org.avni.server.domain.consent;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.avni.server.domain.EncounterType;
import org.avni.server.domain.OrganisationAwareEntity;
import org.avni.server.domain.Program;
import org.avni.server.domain.SubjectType;
import org.hibernate.annotations.BatchSize;

/**
 * A form a purpose covers: exactly one of a registration (subject type), a programme or an encounter type. Kept
 * under its purpose's version, which the database enforces, so the freeze of a published version covers it.
 */
@Entity
@Table(name = "consent_notice_purpose_link")
@BatchSize(size = 100)
public class ConsentNoticePurposeLink extends OrganisationAwareEntity {
    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "consent_notice_version_id")
    private ConsentNoticeVersion consentNoticeVersion;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "purpose_id")
    private ConsentNoticePurpose purpose;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "subject_type_id")
    private SubjectType subjectType;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "program_id")
    private Program program;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "encounter_type_id")
    private EncounterType encounterType;

    @Column
    private int displayOrder;

    public ConsentNoticeVersion getConsentNoticeVersion() {
        return consentNoticeVersion;
    }

    public void setConsentNoticeVersion(ConsentNoticeVersion consentNoticeVersion) {
        this.consentNoticeVersion = consentNoticeVersion;
    }

    public ConsentNoticePurpose getPurpose() {
        return purpose;
    }

    public void setPurpose(ConsentNoticePurpose purpose) {
        this.purpose = purpose;
    }

    public SubjectType getSubjectType() {
        return subjectType;
    }

    public void setSubjectType(SubjectType subjectType) {
        this.subjectType = subjectType;
    }

    public Program getProgram() {
        return program;
    }

    public void setProgram(Program program) {
        this.program = program;
    }

    public EncounterType getEncounterType() {
        return encounterType;
    }

    public void setEncounterType(EncounterType encounterType) {
        this.encounterType = encounterType;
    }

    public int getDisplayOrder() {
        return displayOrder;
    }

    public void setDisplayOrder(int displayOrder) {
        this.displayOrder = displayOrder;
    }
}
