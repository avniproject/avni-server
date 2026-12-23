package org.avni.server.web.request;

import org.avni.server.application.OrganisationConfigSettingKey;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.OrganisationConfig;

import java.util.Set;

public class OrganisationConfigRequest {
    // Settings that belong to the organisation and never travel in a bundle. Unlike the server-only keys, they
    // are still served to the webapp and the phone, so they are left out here and not in OrganisationConfig.
    public static final Set<String> EXPORT_EXCLUDED_SETTING_KEYS = Set.of(
            OrganisationConfigSettingKey.dataProtectionContact.name()
    );

    private String uuid;
    private JsonObject settings;
    private String worklistUpdationRule;

    public String getUuid() {
        return uuid;
    }

    public void setUuid(String uuid) {
        this.uuid = uuid;
    }

    public JsonObject getSettings() {
        return settings;
    }

    public void setSettings(JsonObject settings) {
        this.settings = settings;
    }

    public String getWorklistUpdationRule(){
        return worklistUpdationRule;
    }

    public void setWorklistUpdationRule(String worklistUpdationRule){
        this.worklistUpdationRule = worklistUpdationRule;
    }
    public static OrganisationConfigRequest fromOrganisationConfig(OrganisationConfig organisationConfig) {
        OrganisationConfigRequest configRequest = new OrganisationConfigRequest();
        configRequest.setUuid(organisationConfig.getUuid());
        // strip server-only keys so the metadata export never leaks storage routing/target config
        JsonObject exported = OrganisationConfig.withoutServerOnlyKeys(organisationConfig.getSettings());
        if (exported != null) {
            EXPORT_EXCLUDED_SETTING_KEYS.forEach(exported::remove);
        }
        configRequest.setSettings(exported);
        configRequest.setWorklistUpdationRule(organisationConfig.getWorklistUpdationRule());
        return configRequest;
    }
}
