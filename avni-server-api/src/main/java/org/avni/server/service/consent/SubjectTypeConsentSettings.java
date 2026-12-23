package org.avni.server.service.consent;

import org.avni.server.application.SubjectTypeSettingKey;
import org.avni.server.domain.JsonObject;

/**
 * Keeps a subject type's four consent settings out of every save but the consent switch's own
 * (PUT /web/subjectType/{uuid}/consent). A bundle from another organisation, a template, the bulk save or a subject
 * type page opened before the switch must never switch consent on or off, or move the date it was first switched on.
 * <p>
 * Every writer of a subject type's settings on 19.0 calls this, and a new one must too:
 * SubjectTypeService.saveSubjectType (bulk save, bundle upload, template apply) and SubjectTypeController.buildSubjectType
 * (App Designer create and update) call {@link #keepStoredConsentKeys}; OrganisationService.addSubjectTypesJson (bundle
 * download) calls {@link #withoutConsentKeys}. SubjectTypeConsentService is the only writer of the four keys.
 * <p>
 * Both methods return a new object. The contracts hand out the managed entity's own settings map, so changing it in
 * place would change, and save, the stored subject type.
 */
public final class SubjectTypeConsentSettings {
    private SubjectTypeConsentSettings() {
    }

    public static JsonObject keepStoredConsentKeys(JsonObject incoming, JsonObject stored) {
        JsonObject kept = withoutConsentKeys(incoming == null ? new JsonObject() : incoming);
        if (stored == null) return kept;
        for (SubjectTypeSettingKey key : SubjectTypeSettingKey.CONSENT_KEYS) {
            String name = key.name();
            if (stored.containsKey(name)) kept.put(name, stored.get(name));
        }
        return kept;
    }

    public static boolean isConsentRequired(JsonObject settings) {
        return settings != null && Boolean.TRUE.equals(settings.get(SubjectTypeSettingKey.consentRequired.name()));
    }

    public static JsonObject withoutConsentKeys(JsonObject settings) {
        if (settings == null) return null;
        JsonObject copy = new JsonObject(settings);
        SubjectTypeSettingKey.CONSENT_KEYS.forEach(key -> copy.remove(key.name()));
        return copy;
    }
}
