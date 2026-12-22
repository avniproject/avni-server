package org.avni.server.web.request.consent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.avni.server.web.request.ObservationRequest;
import org.joda.time.DateTime;
import org.joda.time.LocalDate;

import java.util.ArrayList;
import java.util.List;

/**
 * A withdrawal as the phone sends it (avni-models ConsentWithdrawal.toResource), avniproject/avni-server#1146.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class ConsentWithdrawalRequest {
    private String uuid;
    private String individualUUID;
    private String consentUuid;
    private String publishedNoticeUuid;
    private String noticeLanguage;
    private LocalDate withdrawalDate;
    private String requestedBy;
    private String method;
    private String reason;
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

    public String getConsentUuid() {
        return consentUuid;
    }

    public void setConsentUuid(String consentUuid) {
        this.consentUuid = consentUuid;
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
