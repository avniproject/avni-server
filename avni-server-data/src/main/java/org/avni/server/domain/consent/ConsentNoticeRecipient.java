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
 * Someone a notice version says information is shared with: a recipient type from the wording set, the names the
 * organisation gives, and the purposes it is shared for (by purpose uuid). Its uuid is its identity across versions.
 */
@Entity
@Table(name = "consent_notice_recipient")
@BatchSize(size = 100)
public class ConsentNoticeRecipient extends OrganisationAwareEntity {
    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "consent_notice_version_id")
    private ConsentNoticeVersion consentNoticeVersion;

    @NotNull
    @Column
    private String typeCode;

    @Column
    private String names;

    @NotNull
    @Column
    @Type(value = StringListUserType.class)
    private List<String> purposeUuids = new ArrayList<>();

    @Column
    private int displayOrder;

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

    public String getTypeCode() {
        return typeCode;
    }

    public void setTypeCode(String typeCode) {
        this.typeCode = typeCode;
    }

    public String getNames() {
        return names;
    }

    public void setNames(String names) {
        this.names = names;
    }

    public List<String> getPurposeUuids() {
        return purposeUuids;
    }

    public void setPurposeUuids(List<String> purposeUuids) {
        this.purposeUuids = purposeUuids == null ? new ArrayList<>() : new ArrayList<>(purposeUuids);
    }

    public int getDisplayOrder() {
        return displayOrder;
    }

    public void setDisplayOrder(int displayOrder) {
        this.displayOrder = displayOrder;
    }

    public JsonObject getTranslations() {
        return translations;
    }

    public void setTranslations(JsonObject translations) {
        this.translations = translations == null ? new JsonObject() : translations;
    }
}
