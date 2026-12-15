package org.avni.server.domain.consent;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotNull;
import org.avni.server.domain.CHSEntity;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.Locale;
import org.avni.server.framework.hibernate.JSONObjectUserType;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.Type;

@Entity
@Table(name = "consent_template_set_language")
@BatchSize(size = 100)
public class ConsentTemplateSetLanguage extends CHSEntity {
    @NotNull
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "template_set_id")
    private ConsentTemplateSet templateSet;

    @NotNull
    @Column
    @Enumerated(EnumType.STRING)
    private Locale locale;

    @Column
    @Type(value = JSONObjectUserType.class)
    private JsonObject content = new JsonObject();

    public ConsentTemplateSet getTemplateSet() {
        return templateSet;
    }

    public void setTemplateSet(ConsentTemplateSet templateSet) {
        this.templateSet = templateSet;
    }

    public Locale getLocale() {
        return locale;
    }

    public void setLocale(Locale locale) {
        this.locale = locale;
    }

    public JsonObject getContent() {
        return content;
    }

    public void setContent(JsonObject content) {
        this.content = content;
    }
}
