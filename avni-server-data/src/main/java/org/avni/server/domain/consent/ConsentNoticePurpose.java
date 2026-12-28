package org.avni.server.domain.consent;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.OrganisationAwareEntity;
import org.avni.server.framework.hibernate.JSONObjectUserType;
import org.avni.server.framework.hibernate.StringListUserType;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Type;

import java.util.ArrayList;
import java.util.List;

/**
 * One purpose of a notice version: why information is collected, what is collected, and the forms it covers (its
 * {@link ConsentNoticePurposeLink}s). Its uuid is its identity across versions: a clone keeps it.
 */
@Entity
@Table(name = "consent_notice_purpose")
@BatchSize(size = 100)
public class ConsentNoticePurpose extends OrganisationAwareEntity {
    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "consent_notice_version_id")
    private ConsentNoticeVersion consentNoticeVersion;

    @Column
    private String name;

    @Column
    private String categoryCode;

    @Column
    private String detail;

    @Column
    private int displayOrder;

    @NotNull
    @Column
    @Type(value = StringListUserType.class)
    private List<String> dataItemCodes = new ArrayList<>();

    @NotNull
    @Column
    @Type(value = StringListUserType.class)
    private List<String> orgDataItemUuids = new ArrayList<>();

    /**
     * The conditions and topics named in the category's sentence.
     */
    @NotNull
    @Column
    @Type(value = StringListUserType.class)
    private List<String> conditionCodes = new ArrayList<>();

    /**
     * The collection and communication methods, each adding its own sentence to the notice.
     */
    @NotNull
    @Column
    @Type(value = StringListUserType.class)
    private List<String> collectionMethodCodes = new ArrayList<>();

    /**
     * Labels for the organisation's own use, never printed in the notice.
     */
    @NotNull
    @Column
    @Type(value = StringListUserType.class)
    private List<String> internalTagCodes = new ArrayList<>();

    @NotNull
    @Column
    @Type(value = JSONObjectUserType.class)
    private JsonObject translations = new JsonObject();

    public ConsentNoticeVersion getConsentNoticeVersion() {
        return consentNoticeVersion;
    }

    public void setConsentNoticeVersion(ConsentNoticeVersion consentNoticeVersion) {
        this.consentNoticeVersion = consentNoticeVersion;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getCategoryCode() {
        return categoryCode;
    }

    public void setCategoryCode(String categoryCode) {
        this.categoryCode = categoryCode;
    }

    public String getDetail() {
        return detail;
    }

    public void setDetail(String detail) {
        this.detail = detail;
    }

    public int getDisplayOrder() {
        return displayOrder;
    }

    public void setDisplayOrder(int displayOrder) {
        this.displayOrder = displayOrder;
    }

    public List<String> getDataItemCodes() {
        return dataItemCodes;
    }

    public void setDataItemCodes(List<String> dataItemCodes) {
        this.dataItemCodes = dataItemCodes == null ? new ArrayList<>() : new ArrayList<>(dataItemCodes);
    }

    public List<String> getOrgDataItemUuids() {
        return orgDataItemUuids;
    }

    public void setOrgDataItemUuids(List<String> orgDataItemUuids) {
        this.orgDataItemUuids = orgDataItemUuids == null ? new ArrayList<>() : new ArrayList<>(orgDataItemUuids);
    }

    public List<String> getConditionCodes() {
        return conditionCodes;
    }

    public void setConditionCodes(List<String> conditionCodes) {
        this.conditionCodes = conditionCodes == null ? new ArrayList<>() : new ArrayList<>(conditionCodes);
    }

    public List<String> getCollectionMethodCodes() {
        return collectionMethodCodes;
    }

    public void setCollectionMethodCodes(List<String> collectionMethodCodes) {
        this.collectionMethodCodes = collectionMethodCodes == null ? new ArrayList<>() : new ArrayList<>(collectionMethodCodes);
    }

    public List<String> getInternalTagCodes() {
        return internalTagCodes;
    }

    public void setInternalTagCodes(List<String> internalTagCodes) {
        this.internalTagCodes = internalTagCodes == null ? new ArrayList<>() : new ArrayList<>(internalTagCodes);
    }

    public JsonObject getTranslations() {
        return translations;
    }

    public void setTranslations(JsonObject translations) {
        this.translations = translations == null ? new JsonObject() : translations;
    }
}
