package org.avni.server.domain.consent;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.avni.server.domain.Individual;
import org.avni.server.domain.ObservationCollection;
import org.avni.server.domain.SyncAttributeEntity;
import org.avni.server.domain.sync.SubjectLinkedSyncEntity;
import org.avni.server.domain.sync.SyncDisabledEntityHelper;
import org.avni.server.framework.hibernate.JodaDateTimeConverter;
import org.avni.server.framework.hibernate.JodaLocalDateConverter;
import org.avni.server.framework.hibernate.ObservationCollectionUserType;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Type;
import org.joda.time.DateTime;
import org.joda.time.LocalDate;

import java.util.Date;

/**
 * A person's consent to one published notice, kept as written (avniproject/avni-server#1146). A later consent or
 * withdrawal decides the person's status; nothing here changes after insert except the columns copied from the person.
 */
@Entity
@Table(name = "consent")
@JsonIgnoreProperties({"individual", "publishedConsentNotice"})
@BatchSize(size = 100)
public class Consent extends SyncAttributeEntity implements SubjectLinkedSyncEntity, ConsentRecord {
    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "individual_id")
    private Individual individual;

    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "published_consent_notice_id")
    private PublishedConsentNotice publishedConsentNotice;

    @Column
    private String noticeLanguage;

    @NotNull
    @Column
    @Convert(converter = JodaLocalDateConverter.class)
    private LocalDate consentDate;

    @Column
    private String signer;

    @Column
    private String guardianName;

    @Column
    private String guardianRelationship;

    @Column
    private String guardianPhone;

    @Column
    private String guardianIdentifiedBy;

    @Column
    private String guardianIdentifiedByNote;

    @Column
    private String guardianshipBasis;

    @Column
    private Boolean reviewFlagged;

    @Column
    private Boolean fieldWorkerConfirmed;

    @NotNull
    @Column
    @Convert(converter = JodaDateTimeConverter.class)
    private DateTime savedDateTime;

    @Column(insertable = false, updatable = false)
    @Convert(converter = JodaDateTimeConverter.class)
    private DateTime receivedDateTime;

    @Column
    private String source;

    @Column
    @Type(value = ObservationCollectionUserType.class)
    private ObservationCollection observations;

    @Column(name = "address_id")
    private Long addressId;

    @Column(updatable = false)
    private boolean syncDisabled;

    @Column
    private Date syncDisabledDateTime;

    public Individual getIndividual() {
        return individual;
    }

    public void setIndividual(Individual individual) {
        this.individual = individual;
    }

    public PublishedConsentNotice getPublishedConsentNotice() {
        return publishedConsentNotice;
    }

    public void setPublishedConsentNotice(PublishedConsentNotice publishedConsentNotice) {
        this.publishedConsentNotice = publishedConsentNotice;
    }

    public String getNoticeLanguage() {
        return noticeLanguage;
    }

    public void setNoticeLanguage(String noticeLanguage) {
        this.noticeLanguage = noticeLanguage;
    }

    public LocalDate getConsentDate() {
        return consentDate;
    }

    public void setConsentDate(LocalDate consentDate) {
        this.consentDate = consentDate;
    }

    public String getSigner() {
        return signer;
    }

    public void setSigner(String signer) {
        this.signer = signer;
    }

    public String getGuardianName() {
        return guardianName;
    }

    public void setGuardianName(String guardianName) {
        this.guardianName = guardianName;
    }

    public String getGuardianRelationship() {
        return guardianRelationship;
    }

    public void setGuardianRelationship(String guardianRelationship) {
        this.guardianRelationship = guardianRelationship;
    }

    public String getGuardianPhone() {
        return guardianPhone;
    }

    public void setGuardianPhone(String guardianPhone) {
        this.guardianPhone = guardianPhone;
    }

    public String getGuardianIdentifiedBy() {
        return guardianIdentifiedBy;
    }

    public void setGuardianIdentifiedBy(String guardianIdentifiedBy) {
        this.guardianIdentifiedBy = guardianIdentifiedBy;
    }

    public String getGuardianIdentifiedByNote() {
        return guardianIdentifiedByNote;
    }

    public void setGuardianIdentifiedByNote(String guardianIdentifiedByNote) {
        this.guardianIdentifiedByNote = guardianIdentifiedByNote;
    }

    public String getGuardianshipBasis() {
        return guardianshipBasis;
    }

    public void setGuardianshipBasis(String guardianshipBasis) {
        this.guardianshipBasis = guardianshipBasis;
    }

    public Boolean getReviewFlagged() {
        return reviewFlagged;
    }

    public void setReviewFlagged(Boolean reviewFlagged) {
        this.reviewFlagged = reviewFlagged;
    }

    public Boolean getFieldWorkerConfirmed() {
        return fieldWorkerConfirmed;
    }

    public void setFieldWorkerConfirmed(Boolean fieldWorkerConfirmed) {
        this.fieldWorkerConfirmed = fieldWorkerConfirmed;
    }

    @Override
    public DateTime getSavedDateTime() {
        return savedDateTime;
    }

    @Override
    public void setSavedDateTime(DateTime savedDateTime) {
        this.savedDateTime = savedDateTime;
    }

    @JsonIgnore
    public DateTime getReceivedDateTime() {
        return receivedDateTime;
    }

    @Override
    public String getSource() {
        return source;
    }

    @Override
    public void setSource(String source) {
        this.source = source;
    }

    public ObservationCollection getObservations() {
        return observations;
    }

    @Override
    public void setObservations(ObservationCollection observations) {
        this.observations = observations;
    }

    @JsonIgnore
    public Long getAddressId() {
        return addressId;
    }

    @Override
    public void setAddressId(Long addressId) {
        this.addressId = addressId;
    }

    @JsonIgnore
    public boolean isSyncDisabled() {
        return syncDisabled;
    }

    @Override
    public void setSyncDisabled(boolean syncDisabled) {
        this.syncDisabled = syncDisabled;
    }

    @Override
    @JsonIgnore
    public Date getSyncDisabledDateTime() {
        return syncDisabledDateTime;
    }

    @Override
    public void setSyncDisabledDateTime(Date syncDisabledDateTime) {
        this.syncDisabledDateTime = syncDisabledDateTime;
    }

    @PrePersist
    public void beforeSave() {
        SyncDisabledEntityHelper.handleSave(this, this.getIndividual());
    }
}
