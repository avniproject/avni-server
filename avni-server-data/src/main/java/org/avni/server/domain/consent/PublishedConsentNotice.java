package org.avni.server.domain.consent;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.OrganisationAwareEntity;
import org.avni.server.domain.SubjectType;
import org.avni.server.framework.hibernate.JSONObjectUserType;
import org.avni.server.framework.hibernate.StringListUserType;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.Type;
import org.joda.time.DateTime;

import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * What a published notice version said: the final text per complete language, the contact as it stood, and the
 * label. Only publishing creates one, and the only change it ever takes is {@link #supersede()} when a later
 * version is published; the database refuses anything else. Dynamic update, so marking it replaced writes only
 * the columns that changed.
 * <p>
 * Phones pull it as is (avniproject/avni-server#1145), so what they must not hold, or cannot read, is ignored: the
 * contact as it stood, the wording set, the version it came from, and the subject type, which goes as a link.
 */
@Entity
@Table(name = "published_consent_notice")
@BatchSize(size = 100)
@DynamicUpdate
public class PublishedConsentNotice extends OrganisationAwareEntity {
    public enum Status {
        live, superseded
    }

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "subject_type_id")
    private SubjectType subjectType;

    @NotNull
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "consent_notice_version_id")
    private ConsentNoticeVersion consentNoticeVersion;

    @NotNull
    @Column
    private String versionLabel;

    @NotNull
    @Column
    private Integer versionOrder;

    @NotNull
    @Column
    @Enumerated(EnumType.STRING)
    private Status status = Status.live;

    @NotNull
    @Column
    @Type(value = JSONObjectUserType.class)
    private JsonObject documents = new JsonObject();

    @NotNull
    @Column
    @Type(value = StringListUserType.class)
    private List<String> completeLanguages = new ArrayList<>();

    @Column
    @Type(value = JSONObjectUserType.class)
    private JsonObject contactSnapshot;

    @Column
    private boolean reconsentRequired;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_set_id")
    private ConsentTemplateSet templateSet;

    @NotNull
    @Column
    private Date publishedDateTime;

    @JsonIgnore
    public SubjectType getSubjectType() {
        return subjectType;
    }

    public void setSubjectType(SubjectType subjectType) {
        this.subjectType = subjectType;
    }

    @JsonIgnore
    public ConsentNoticeVersion getConsentNoticeVersion() {
        return consentNoticeVersion;
    }

    public void setConsentNoticeVersion(ConsentNoticeVersion consentNoticeVersion) {
        this.consentNoticeVersion = consentNoticeVersion;
    }

    public String getVersionLabel() {
        return versionLabel;
    }

    public void setVersionLabel(String versionLabel) {
        this.versionLabel = versionLabel;
    }

    public Integer getVersionOrder() {
        return versionOrder;
    }

    public void setVersionOrder(Integer versionOrder) {
        this.versionOrder = versionOrder;
    }

    public Status getStatus() {
        return status;
    }

    @JsonIgnore
    public boolean isLive() {
        return Status.live.equals(status);
    }

    /**
     * The one change a published notice takes. The version number and audit columns move with it, so phones that
     * sync by last-modified time receive the replaced notice again.
     */
    public void supersede() {
        this.status = Status.superseded;
        this.setVersion(this.getVersion() + 1);
        this.updateAudit();
    }

    public JsonObject getDocuments() {
        return documents;
    }

    public void setDocuments(JsonObject documents) {
        this.documents = documents;
    }

    public List<String> getCompleteLanguages() {
        return completeLanguages;
    }

    public void setCompleteLanguages(List<String> completeLanguages) {
        this.completeLanguages = completeLanguages;
    }

    @JsonIgnore
    public JsonObject getContactSnapshot() {
        return contactSnapshot;
    }

    public void setContactSnapshot(JsonObject contactSnapshot) {
        this.contactSnapshot = contactSnapshot;
    }

    public boolean isReconsentRequired() {
        return reconsentRequired;
    }

    public void setReconsentRequired(boolean reconsentRequired) {
        this.reconsentRequired = reconsentRequired;
    }

    @JsonIgnore
    public ConsentTemplateSet getTemplateSet() {
        return templateSet;
    }

    public void setTemplateSet(ConsentTemplateSet templateSet) {
        this.templateSet = templateSet;
    }

    public DateTime getPublishedDateTime() {
        return publishedDateTime == null ? null : new DateTime(publishedDateTime);
    }

    public void setPublishedDateTime(DateTime publishedDateTime) {
        this.publishedDateTime = publishedDateTime == null ? null : publishedDateTime.toDate();
    }
}
