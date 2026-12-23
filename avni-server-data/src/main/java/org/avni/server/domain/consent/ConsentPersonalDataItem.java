package org.avni.server.domain.consent;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.OrganisationAwareEntity;
import org.avni.server.framework.hibernate.JSONObjectUserType;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Type;

/**
 * A personal data item an organisation collects that Avni's wording set doesn't list, such as "Ration shop visits".
 * A purpose names it by uuid. Voiding frees its name.
 */
@Entity
@Table(name = "consent_personal_data_item")
@BatchSize(size = 100)
public class ConsentPersonalDataItem extends OrganisationAwareEntity {
    @NotNull
    @Column
    private String name;

    @NotNull
    @Column
    private String groupCode;

    @Column(name = "is_sensitive")
    private boolean sensitive;

    @NotNull
    @Column
    @Type(value = JSONObjectUserType.class)
    private JsonObject translations = new JsonObject();

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getGroupCode() {
        return groupCode;
    }

    public void setGroupCode(String groupCode) {
        this.groupCode = groupCode;
    }

    public boolean isSensitive() {
        return sensitive;
    }

    public void setSensitive(boolean sensitive) {
        this.sensitive = sensitive;
    }

    public JsonObject getTranslations() {
        return translations;
    }

    public void setTranslations(JsonObject translations) {
        this.translations = translations == null ? new JsonObject() : translations;
    }
}
