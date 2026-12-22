package org.avni.server.web.request.consent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.avni.server.web.request.ObservationRequest;
import org.joda.time.DateTime;
import org.joda.time.LocalDate;

import java.util.ArrayList;
import java.util.List;

/**
 * A consent as the phone sends it (avni-models Consent.toResource), avniproject/avni-server#1146.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class ConsentRequest {
    private String uuid;
    private String individualUUID;
    private String publishedNoticeUuid;
    private String noticeLanguage;
    private LocalDate consentDate;
    private String signer;
    private String guardianName;
    private String guardianRelationship;
    private String guardianPhone;
    private String guardianIdentifiedBy;
    private String guardianIdentifiedByNote;
    private String guardianshipBasis;
    private Boolean reviewFlagged;
    private Boolean fieldWorkerConfirmed;
    private DateTime savedDateTime;
    private String source;
    private boolean voided;
    private List<ObservationRequest> observations = new ArrayList<>();

    public String getUuid() {
        return uuid;
    }

    public void setUuid(String uuid) {
        this.uuid = uuid;
    }

    public String getIndividualUUID() {
        return individualUUID;
    }

    public void setIndividualUUID(String individualUUID) {
        this.individualUUID = individualUUID;
    }

    public String getPublishedNoticeUuid() {
        return publishedNoticeUuid;
    }

    public void setPublishedNoticeUuid(String publishedNoticeUuid) {
        this.publishedNoticeUuid = publishedNoticeUuid;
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

    public DateTime getSavedDateTime() {
        return savedDateTime;
    }

    public void setSavedDateTime(DateTime savedDateTime) {
        this.savedDateTime = savedDateTime;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
    }

    public boolean isVoided() {
        return voided;
    }

    public void setVoided(boolean voided) {
        this.voided = voided;
    }

    public List<ObservationRequest> getObservations() {
        return observations;
    }

    public void setObservations(List<ObservationRequest> observations) {
        this.observations = observations;
    }
}
