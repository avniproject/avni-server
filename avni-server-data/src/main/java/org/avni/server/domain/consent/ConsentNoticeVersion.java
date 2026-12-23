package org.avni.server.domain.consent;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.avni.server.domain.OrganisationAwareEntity;
import org.avni.server.domain.SubjectType;
import org.avni.server.framework.hibernate.StringListUserType;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Type;

import java.util.ArrayList;
import java.util.List;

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

    // The notice's version-level parts (avniproject/avni-server#1140). All may be empty on a draft; publishing checks them.
    @Column
    private String domain;

    @Column
    private String headingCode;

    @Column
    private Integer retentionCount;

    @Column
    private String retentionUnit;

    @Column
    private String retentionTrigger;

    @NotNull
    @Column
    @Type(value = StringListUserType.class)
    private List<String> withdrawalChannels = new ArrayList<>();

    @Column
    private String withdrawalEffect;

    @Column
    private Integer replyDays;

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

    public String getDomain() {
        return domain;
    }

    public void setDomain(String domain) {
        this.domain = domain;
    }

    public String getHeadingCode() {
        return headingCode;
    }

    public void setHeadingCode(String headingCode) {
        this.headingCode = headingCode;
    }

    public Integer getRetentionCount() {
        return retentionCount;
    }

    public void setRetentionCount(Integer retentionCount) {
        this.retentionCount = retentionCount;
    }

    public String getRetentionUnit() {
        return retentionUnit;
    }

    public void setRetentionUnit(String retentionUnit) {
        this.retentionUnit = retentionUnit;
    }

    public String getRetentionTrigger() {
        return retentionTrigger;
    }

    public void setRetentionTrigger(String retentionTrigger) {
        this.retentionTrigger = retentionTrigger;
    }

    public String getWithdrawalEffect() {
        return withdrawalEffect;
    }

    public void setWithdrawalEffect(String withdrawalEffect) {
        this.withdrawalEffect = withdrawalEffect;
    }

    public Integer getReplyDays() {
        return replyDays;
    }

    public void setReplyDays(Integer replyDays) {
        this.replyDays = replyDays;
    }

    public List<String> getWithdrawalChannels() {
        return withdrawalChannels;
    }

    public void setWithdrawalChannels(List<String> withdrawalChannels) {
        this.withdrawalChannels = withdrawalChannels == null ? new ArrayList<>() : new ArrayList<>(withdrawalChannels);
    }
}
