package org.avni.server.domain.consent;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.avni.server.domain.OrganisationAwareEntity;
import org.avni.server.domain.SubjectType;
import org.hibernate.annotations.BatchSize;

/**
 * One version of a subject type's consent notice. A draft can be edited; publishing it freezes it for good (the
 * database refuses any update to a published row) and writes its {@link PublishedConsentNotice}.
 */
@Entity
@Table(name = "consent_notice_version")
@BatchSize(size = 100)
public class ConsentNoticeVersion extends OrganisationAwareEntity {
    public enum Status {
        draft, published
    }

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "subject_type_id")
    private SubjectType subjectType;

    @NotNull
    @Column
    private Integer versionOrder;

    @Column
    private String versionLabel;

    @NotNull
    @Column
    @Enumerated(EnumType.STRING)
    private Status status = Status.draft;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cloned_from_id")
    private ConsentNoticeVersion clonedFrom;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_set_id")
    private ConsentTemplateSet templateSet;

    public SubjectType getSubjectType() {
        return subjectType;
    }

    public void setSubjectType(SubjectType subjectType) {
        this.subjectType = subjectType;
    }

    public Integer getVersionOrder() {
        return versionOrder;
    }

    public void setVersionOrder(Integer versionOrder) {
        this.versionOrder = versionOrder;
    }

    public String getVersionLabel() {
        return versionLabel;
    }

    public Status getStatus() {
        return status;
    }

    public boolean isPublished() {
        return Status.published.equals(status);
    }

    /**
     * The last write of a publish: once this row is stored as published, the database refuses every later update.
     */
    public void markPublished(String versionLabel) {
        this.versionLabel = versionLabel;
        this.status = Status.published;
    }

    public ConsentNoticeVersion getClonedFrom() {
        return clonedFrom;
    }

    public void setClonedFrom(ConsentNoticeVersion clonedFrom) {
        this.clonedFrom = clonedFrom;
    }

    public ConsentTemplateSet getTemplateSet() {
        return templateSet;
    }

    public void setTemplateSet(ConsentTemplateSet templateSet) {
        this.templateSet = templateSet;
    }
}
