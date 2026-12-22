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
 * A person's withdrawal of consent, kept as written (avniproject/avni-server#1146). The consent is empty for a direct
 * withdrawal; the notice and its language are empty when the phone had no notice.
 */
@Entity
@Table(name = "consent_withdrawal")
@JsonIgnoreProperties({"individual", "publishedConsentNotice", "consent"})
@BatchSize(size = 100)
public class ConsentWithdrawal extends SyncAttributeEntity implements SubjectLinkedSyncEntity, ConsentRecord {
    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "individual_id")
    private Individual individual;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "consent_id")
    private Consent consent;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "published_consent_notice_id")
    private PublishedConsentNotice publishedConsentNotice;

    @Column
    private String noticeLanguage;

    @NotNull
    @Column
    @Convert(converter = JodaLocalDateConverter.class)
    private LocalDate withdrawalDate;

    @Column
    private String requestedBy;

    @Column
    private String method;

    @Column
    private String reason;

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

    public Consent getConsent() {
        return consent;
    }

    public void setConsent(Consent consent) {
        this.consent = consent;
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

    public LocalDate getWithdrawalDate() {
        return withdrawalDate;
    }

    public void setWithdrawalDate(LocalDate withdrawalDate) {
        this.withdrawalDate = withdrawalDate;
    }

    public String getRequestedBy() {
        return requestedBy;
    }

    public void setRequestedBy(String requestedBy) {
        this.requestedBy = requestedBy;
    }

    public String getMethod() {
        return method;
    }

    public void setMethod(String method) {
        this.method = method;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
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
