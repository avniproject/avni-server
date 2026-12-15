package org.avni.server.domain.consent;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.avni.server.domain.CHSEntity;
import org.avni.server.domain.JsonObject;
import org.avni.server.framework.hibernate.JSONObjectUserType;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Type;
import org.joda.time.DateTime;

import java.util.Date;

@Entity
@Table(name = "consent_template_set")
@BatchSize(size = 100)
public class ConsentTemplateSet extends CHSEntity {
    public enum Status {
        draft, released
    }

    @NotNull
    @Column
    private String name;

    @NotNull
    @Column
    @Enumerated(EnumType.STRING)
    private Status status = Status.draft;

    @Column
    private Date releasedDateTime;

    @Column
    @Type(value = JSONObjectUserType.class)
    private JsonObject structure = new JsonObject();

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Status getStatus() {
        return status;
    }

    public boolean isReleased() {
        return Status.released.equals(status);
    }

    public DateTime getReleasedDateTime() {
        return releasedDateTime == null ? null : new DateTime(releasedDateTime);
    }

    public void release() {
        this.status = Status.released;
        this.releasedDateTime = new Date();
    }

    public JsonObject getStructure() {
        return structure;
    }

    public void setStructure(JsonObject structure) {
        this.structure = structure;
    }
}
