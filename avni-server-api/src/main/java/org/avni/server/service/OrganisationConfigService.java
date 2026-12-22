package org.avni.server.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.transaction.annotation.Transactional;
import org.avni.server.application.KeyType;
import org.avni.server.application.OrganisationConfigSettingKey;
import org.avni.server.dao.ConceptRepository;
import org.avni.server.dao.OrganisationConfigRepository;
import org.avni.server.dao.SubjectTypeRepository;
import org.avni.server.domain.*;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.projection.ConceptProjection;
import org.avni.server.service.consent.DataProtectionContactValidator;
import org.avni.server.util.RegionUtil;
import org.avni.server.util.ObjectMapperSingleton;
import org.avni.server.util.ReactAdminUtil;
import org.avni.server.web.request.OrganisationConfigRequest;
import org.codehaus.jettison.json.JSONArray;
import org.codehaus.jettison.json.JSONException;
import org.codehaus.jettison.json.JSONObject;
import org.joda.time.DateTime;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.projection.ProjectionFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Service
public class OrganisationConfigService implements NonScopeAwareService {
    public static final String EMPTY_STRING = "";
    public static final String UUID = "uuid";

    private static final Logger logger = LoggerFactory.getLogger(OrganisationConfigService.class);

    private final OrganisationConfigRepository organisationConfigRepository;
    private final ProjectionFactory projectionFactory;
    private final ConceptRepository conceptRepository;
    private final LocationHierarchyService locationHierarchyService;
    private final SubjectTypeRepository subjectTypeRepository;
    private final ObjectMapper objectMapper;

    @Autowired
    public OrganisationConfigService(OrganisationConfigRepository organisationConfigRepository,
                                     ProjectionFactory projectionFactory,
                                     ConceptRepository conceptRepository,
                                     @Lazy LocationHierarchyService locationHierarchyService,
                                     SubjectTypeRepository subjectTypeRepository) {
        this.organisationConfigRepository = organisationConfigRepository;
        this.projectionFactory = projectionFactory;
        this.conceptRepository = conceptRepository;
        this.locationHierarchyService = locationHierarchyService;
        this.subjectTypeRepository = subjectTypeRepository;
        this.objectMapper = ObjectMapperSingleton.getObjectMapper();
    }

    @Transactional
    public OrganisationConfig saveOrganisationConfig(OrganisationConfigRequest request, Organisation organisation) {
        OrganisationConfig organisationConfig = organisationConfigRepository.findByOrganisationId(organisation.getId());
        JsonObject incomingSettings = request.getSettings();
        validateContactIfChanged(incomingSettings, organisationConfig == null ? null : organisationConfig.getSettings(),
                () -> organisation.getAccount() != null ? organisation.getAccount().getRegion() : RegionUtil.getCurrentUserRegion());
        return replaceSettings(request, organisation, organisationConfig, incomingSettings);
    }

    /**
     * Bundle upload. Replaces settings whole, as before, except the data protection contact: the contact belongs
     * to the organisation it is uploaded into, so the destination's is kept and whatever the bundle holds is
     * ignored. That is the contact already stored, so it is not checked again.
     */
    @Transactional
    public OrganisationConfig importOrganisationConfig(OrganisationConfigRequest request, Organisation organisation) {
        OrganisationConfig organisationConfig = organisationConfigRepository.findByOrganisationId(organisation.getId());
        JsonObject bundleSettings = request.getSettings() == null ? null : new JsonObject(request.getSettings());
        if (bundleSettings != null) {
            bundleSettings.remove(DataProtectionContactValidator.KEY);
        }
        return replaceSettings(request, organisation, organisationConfig, bundleSettings);
    }

    private OrganisationConfig replaceSettings(OrganisationConfigRequest request, Organisation organisation,
                                               OrganisationConfig organisationConfig, JsonObject incomingSettings) {
        if (organisationConfig == null) {
            organisationConfig = new OrganisationConfig();
        }
        JsonObject storedSettings = organisationConfig.getSettings();
        incomingSettings = keepStoredContactWhenAbsent(incomingSettings, storedSettings);
        organisationConfig.setOrganisationId(organisation.getId());
        organisationConfig.setUuid(request.getUuid() == null ? java.util.UUID.randomUUID().toString() : request.getUuid());
        stampSqliteSnapshotGenerationTimestamps(storedSettings, incomingSettings);
        organisationConfig.setSettings(incomingSettings);
        organisationConfig.setWorklistUpdationRule(request.getWorklistUpdationRule());
        organisationConfig.updateLastModifiedDateTime();
        organisationConfigRepository.save(organisationConfig);
        return organisationConfig;
    }

    /**
     * The data protection contact is checked before anything is written, because updateOrganisationConfigSettings
     * merges into the stored settings in place. A request that does not carry the contact leaves it alone. A
     * contact equal to the stored one is not checked again, so a contact saved before a rule changed does not
     * block other saves that happen to send it back. Once a contact is stored it cannot be cleared: null, an
     * empty object or an empty string fail the same checks as any other contact.
     */
    private void validateContactIfChanged(JsonObject incoming, JsonObject stored, Supplier<String> region) {
        if (incoming == null || !incoming.containsKey(DataProtectionContactValidator.KEY)) return;
        Object next = incoming.get(DataProtectionContactValidator.KEY);
        Object current = stored == null ? null : stored.get(DataProtectionContactValidator.KEY);
        if (Objects.equals(next, current)) return;
        DataProtectionContactValidator.validate(next, region.get());
    }

    /** For a path that replaces settings whole: the stored contact survives a request that does not carry one. */
    private JsonObject keepStoredContactWhenAbsent(JsonObject incoming, JsonObject stored) {
        Object storedContact = stored == null ? null : stored.get(DataProtectionContactValidator.KEY);
        if (storedContact == null) return incoming;
        JsonObject kept = incoming == null ? new JsonObject() : incoming;
        if (!kept.containsKey(DataProtectionContactValidator.KEY)) {
            kept.put(DataProtectionContactValidator.KEY, storedContact);
        }
        return kept;
    }

    private void stampSqliteSnapshotGenerationTimestamps(JsonObject previousSettings, JsonObject incomingSettings) {
        if (incomingSettings == null) return;
        String flagKey = OrganisationConfigSettingKey.enableSqliteSnapshotGeneration.name();
        String enabledAtKey = OrganisationConfigSettingKey.enabledSqliteSnapshotGenerationAt.name();
        String disabledAtKey = OrganisationConfigSettingKey.disabledSqliteSnapshotGenerationAt.name();
        boolean wasOn = previousSettings != null && Boolean.TRUE.equals(previousSettings.get(flagKey));
        boolean isOn = Boolean.TRUE.equals(incomingSettings.get(flagKey));
        String nowIso = DateTime.now().toString();
        if (!wasOn && isOn) {
            incomingSettings.put(enabledAtKey, nowIso);
        }
        if (wasOn && !isOn) {
            incomingSettings.put(disabledAtKey, nowIso);
        }
    }

    public OrganisationConfig createDefaultOrganisationConfig(Organisation organisation) {
        OrganisationConfig organisationConfig = organisationConfigRepository.findByOrganisationId(organisation.getId());
        if (Objects.isNull(organisationConfig)) {
            organisationConfig = new OrganisationConfig();
            organisationConfig.assignUUID();
            organisationConfig.setOrganisationId(organisation.getId());
        }
        Map<String, Object> settings = new HashMap<>();
        settings.put("languages", new String[]{"en"});
        JsonObject jsonObject = new JsonObject(settings);
        organisationConfig.setSettings(jsonObject);
        organisationConfig.setExportSettings(new JsonObject());
        organisationConfig.setWorklistUpdationRule(null);
        return organisationConfigRepository.save(organisationConfig);
    }

    public Object getDataProtectionContact(Organisation organisation) {
        return getDataProtectionContact(organisation.getId());
    }

    public Object getDataProtectionContact(Long organisationId) {
        OrganisationConfig organisationConfig = organisationConfigRepository.findByOrganisationId(organisationId);
        JsonObject settings = organisationConfig == null ? null : organisationConfig.getSettings();
        return settings == null ? null : settings.get(DataProtectionContactValidator.KEY);
    }

    /**
     * Puts back a contact read with {@link #getDataProtectionContact} before the organisation's settings row was
     * deleted and recreated. It is what was stored, so it is not checked again.
     */
    @Transactional
    public void restoreDataProtectionContact(Organisation organisation, Object contact) {
        if (contact == null) return;
        OrganisationConfig organisationConfig = organisationConfigRepository.findByOrganisationId(organisation.getId());
        if (organisationConfig == null) return;
        JsonObject settings = organisationConfig.getSettings() == null ? new JsonObject() : organisationConfig.getSettings();
        settings.put(DataProtectionContactValidator.KEY, contact);
        organisationConfig.setSettings(settings);
        organisationConfig.updateLastModifiedDateTime();
        organisationConfigRepository.save(organisationConfig);
    }

    public OrganisationConfig getOrganisationConfig(Organisation organisation) {
        return organisationConfigRepository.findByOrganisationId(organisation.getId());
    }

    public OrganisationConfig getOrganisationConfigByOrgId(Long organisationId) {
        return organisationConfigRepository.findByOrganisationId(organisationId);
    }

    public LinkedHashMap<String, Object> getOrganisationSettings(Long organisationId) {
        OrganisationConfig organisationConfig = organisationConfigRepository.findByOrganisationId(organisationId);
        // strip server-only keys so the webapp never receives storage routing/target metadata
        JsonObject settings = withoutHiddenColumnsAndFilters(OrganisationConfig.withoutServerOnlyKeys(new JsonObject(organisationConfig.getSettings())));
        LinkedHashMap<String, Object> organisationSettingsConceptListMap = new LinkedHashMap<>();
        List<String> conceptUuidList = new ArrayList<>();
        JsonObject searchFilters = new JsonObject().with("searchFilters", settings.getOrDefault("searchFilters", Collections.emptyList()));
        try {
            JSONObject jsonObj = new JSONObject(searchFilters.toString());
            JSONArray jsonArray = jsonObj.getJSONArray("searchFilters");
            for (int i = 0; i < jsonArray.length(); i++) {
                if (jsonArray.getJSONObject(i).has("conceptUUID")) {
                    String uuid = jsonArray.getJSONObject(i).getString("conceptUUID");
                    if (null != uuid && !EMPTY_STRING.equals(uuid.trim()))
                        conceptUuidList.add(uuid.trim());
                }
            }
        } catch (JSONException e) {
            logger.error("Ignoring JSONException " + e.getMessage() + " and setting empty searchFilters array in response.");
            settings.put("searchFilters", Collections.emptyList());
        }
        List<ConceptProjection> conceptList = conceptRepository.getAllConceptByUuidIn(conceptUuidList).stream()
                .map(concept -> projectionFactory.createProjection(ConceptProjection.class, concept))
                .collect(Collectors.toList());
        organisationSettingsConceptListMap.put("organisationConfig", settings);
        organisationSettingsConceptListMap.put("conceptList", conceptList);
        organisationSettingsConceptListMap.put("isNewImplementation", subjectTypeRepository.findAllOperational().isEmpty());
        return organisationSettingsConceptListMap;
    }

    /**
     * A hidden concept (avniproject/avni-product#1905) is left out of the settings a client receives wherever they
     * would put it on a screen: as a search result column, and as a search filter or a My Dashboard filter. Neither
     * the browser nor the phone then draws the column or offers the filter. The stored settings are not changed: the
     * admin screens read them through /organisationConfig and keep the entries, so they come back if the concept is
     * ever unhidden. Returns a new object; the input is untouched.
     */
    public JsonObject withoutHiddenColumnsAndFilters(JsonObject settings) {
        if (settings == null) return null;
        List<Map<String, Object>> searchResultFields = searchResultFields(settings);
        List<String> conceptUuids = columnAndFilterConceptUuids(searchResultFields, settings);
        if (conceptUuids.isEmpty()) return settings;
        Set<String> hiddenConceptUuids = conceptRepository.getAllConceptByUuidIn(conceptUuids).stream()
                .filter(Concept::isHidden)
                .map(Concept::getUuid)
                .collect(Collectors.toSet());
        if (hiddenConceptUuids.isEmpty()) return settings;
        JsonObject result = new JsonObject(settings);
        if (!searchResultFields.isEmpty()) {
            List<Map<String, Object>> filtered = searchResultFields.stream().map(searchResultField -> {
                Map<String, Object> copy = new LinkedHashMap<>(searchResultField);
                copy.put(SEARCH_RESULT_CONCEPTS, searchResultConcepts(searchResultField).stream()
                        .filter(concept -> !hiddenConceptUuids.contains(concept.get(UUID)))
                        .collect(Collectors.toList()));
                return copy;
            }).collect(Collectors.toList());
            result.put(OrganisationConfigSettingKey.searchResultFields.name(), filtered);
        }
        for (OrganisationConfigSettingKey filterSetting : FILTER_SETTINGS) {
            // A setting that is not a list goes out as it is, as it always has.
            Object filters = settings.get(filterSetting.name());
            if (!(filters instanceof List)) continue;
            result.put(filterSetting.name(), ((List<?>) filters).stream()
                    .filter(filter -> !hiddenConceptUuids.contains(filterConceptUuid(filter)))
                    .collect(Collectors.toList()));
        }
        return result;
    }

    /**
     * The phone draws its search result columns and its filters from its synced copy of this config, and re-pulls
     * the config only when this row changes. Saving a concept that is configured as a column or a filter therefore
     * marks the row modified, so a concept marked hidden stops being drawn on the phone at its next sync.
     */
    @Transactional
    public void markModifiedIfConfiguredAsColumnOrFilter(Collection<String> conceptUuids) {
        OrganisationConfig organisationConfig = getCurrentOrganisationConfig();
        if (organisationConfig == null || organisationConfig.getSettings() == null) return;
        JsonObject settings = organisationConfig.getSettings();
        List<String> configured = columnAndFilterConceptUuids(searchResultFields(settings), settings);
        if (conceptUuids.stream().noneMatch(configured::contains)) return;
        organisationConfig.updateLastModifiedDateTime();
        organisationConfigRepository.save(organisationConfig);
    }

    private static final String SEARCH_RESULT_CONCEPTS = "searchResultConcepts";
    private static final String FILTER_CONCEPT_UUID = "conceptUUID";
    private static final List<OrganisationConfigSettingKey> FILTER_SETTINGS = List.of(
            OrganisationConfigSettingKey.searchFilters, OrganisationConfigSettingKey.myDashboardFilters);

    private List<String> columnAndFilterConceptUuids(List<Map<String, Object>> searchResultFields, JsonObject settings) {
        Stream<String> filterConceptUuids = FILTER_SETTINGS.stream()
                .map(filterSetting -> settings.get(filterSetting.name()))
                .filter(filters -> filters instanceof List)
                .flatMap(filters -> ((List<?>) filters).stream())
                .map(OrganisationConfigService::filterConceptUuid)
                .filter(Objects::nonNull);
        return Stream.concat(searchResultConceptUuids(searchResultFields).stream(), filterConceptUuids)
                .distinct()
                .collect(Collectors.toList());
    }

    // A concept filter names its concept by conceptUUID. Filters on name, age, address and the like carry none.
    private static String filterConceptUuid(Object filter) {
        if (!(filter instanceof Map)) return null;
        Object conceptUuid = ((Map<?, ?>) filter).get(FILTER_CONCEPT_UUID);
        return conceptUuid instanceof String ? (String) conceptUuid : null;
    }

    private List<Map<String, Object>> searchResultFields(JsonObject settings) {
        Object configured = settings.get(OrganisationConfigSettingKey.searchResultFields.name());
        if (!(configured instanceof List) || ((List<?>) configured).isEmpty()) return Collections.emptyList();
        return objectMapper.convertValue(configured, new TypeReference<List<Map<String, Object>>>() {
        });
    }

    private List<Map<String, Object>> searchResultConcepts(Map<String, Object> searchResultField) {
        Object concepts = searchResultField.get(SEARCH_RESULT_CONCEPTS);
        if (!(concepts instanceof List)) return Collections.emptyList();
        return objectMapper.convertValue(concepts, new TypeReference<List<Map<String, Object>>>() {
        });
    }

    private List<String> searchResultConceptUuids(List<Map<String, Object>> searchResultFields) {
        return searchResultFields.stream()
                .flatMap(searchResultField -> searchResultConcepts(searchResultField).stream())
                .map(concept -> concept.get(UUID))
                .filter(uuid -> uuid instanceof String)
                .map(uuid -> (String) uuid)
                .distinct()
                .collect(Collectors.toList());
    }

    public JsonObject getOrganisationSettingsJson(Long organisationId) {
        return organisationConfigRepository.findByOrganisationId(organisationId).getSettings();
    }

    public Optional<Object> getOrganisationSettingsValue(Organisation organisation, OrganisationConfigSettingKey settingKey) {
        JsonObject jsonObject = this.getOrganisationSettingsJson(organisation.getId());
        return Optional.ofNullable(jsonObject.get(settingKey.name()));
    }

    @Transactional
    public OrganisationConfig updateLowestAddressLevelTypeSetting(HashSet<String> locationConceptUuids) {
        try {
            JsonObject organisationSettings = getOrganisationSettingsJson(UserContextHolder.getUserContext().getOrganisationId());

            JsonObject settings = new JsonObject();
            settings.put(String.valueOf(OrganisationConfigSettingKey.lowestAddressLevelType), locationHierarchyService.determineAddressHierarchiesToBeSaved(organisationSettings, locationConceptUuids));
            return updateOrganisationSettings(settings);
        } catch (Exception exception) {
            logger.error("Error updating lowest address level type setting", exception);
        }
        return null;
    }

    @Transactional
    public void updateSettings(String key, Object settingObject) {
        OrganisationConfig organisationConfig = organisationConfigRepository.findAll()
                .stream().findFirst()
                .orElse(new OrganisationConfig());
        JsonObject jsonObject = organisationConfig.getSettings();
        validateContactIfChanged(new JsonObject().with(key, settingObject), jsonObject, RegionUtil::getCurrentUserRegion);
        jsonObject.with(key, settingObject);
        organisationConfig.updateLastModifiedDateTime();
        organisationConfigRepository.save(organisationConfig);
    }

    @Transactional
    public OrganisationConfig updateOrganisationSettings(JsonObject settings) {
        long organisationId = UserContextHolder.getUserContext().getOrganisationId();
        OrganisationConfig organisationConfig = organisationConfigRepository.findByOrganisationId(organisationId);
        if (organisationConfig == null) {
            organisationConfig = new OrganisationConfig();
        }
        validateContactIfChanged(settings, organisationConfig.getSettings(), RegionUtil::getCurrentUserRegion);
        organisationConfig.setOrganisationId(organisationId);
        organisationConfig.setUuid(java.util.UUID.randomUUID().toString());
        organisationConfig.updateLastModifiedDateTime();

        organisationConfig.setSettings(updateOrganisationConfigSettings(settings, organisationConfig.getSettings()));

        return organisationConfigRepository.save(organisationConfig);
    }

    public JsonObject updateOrganisationConfigSettings(JsonObject newSettings, JsonObject currentSettings) {
        newSettings.keySet().forEach(key -> {
            currentSettings.put(key, newSettings.get(key));
        });
        return currentSettings;
    }

    @Transactional
    public OrganisationConfig updateOrganisationConfig(OrganisationConfigRequest request, OrganisationConfig organisationConfig) {
        validateContactIfChanged(request.getSettings(), organisationConfig.getSettings(), RegionUtil::getCurrentUserRegion);
        if (request.getWorklistUpdationRule() != null)
            organisationConfig.setWorklistUpdationRule(request.getWorklistUpdationRule());
        if (request.getSettings() != null) {
            // Stamp before merging: updateOrganisationConfigSettings mutates
            // the persisted settings in place, after which we can't tell what
            // the previous flag value was.
            stampSqliteSnapshotGenerationTimestamps(organisationConfig.getSettings(), request.getSettings());
            organisationConfig.setSettings(updateOrganisationConfigSettings(request.getSettings(), organisationConfig.getSettings()));
        }
        organisationConfig.updateAudit();
        return organisationConfigRepository.save(organisationConfig);
    }

    public Object getSettingsByKey(String key) {
        OrganisationConfig currentOrganisationConfig = this.getCurrentOrganisationConfig();
        return currentOrganisationConfig.getSettings().getOrDefault(key, Collections.EMPTY_LIST);
    }

    public OrganisationConfig getCurrentOrganisationConfig() {
        Long organisationId = UserContextHolder.getUserContext().getOrganisationId();
        return organisationConfigRepository.findByOrganisationId(organisationId);
    }

    public void saveRegistrationLocation(AddressLevelType addressLevelType, SubjectType subjectType) {
        this.saveRegistrationLocations(Collections.singletonList(addressLevelType.getUuid()), subjectType);
    }

    public void saveRegistrationLocations(List<String> locationTypeUUIDs, SubjectType subjectType) {
        Long organisationId = UserContextHolder.getUserContext().getOrganisationId();
        OrganisationConfig organisationConfig = organisationConfigRepository.findByOrganisationId(organisationId);
        String settingsKeyName = KeyType.customRegistrationLocations.toString();
        List<SubjectTypeSetting> updatedCustomRegistrationLocations = getUpdatedCustomRegistrationLocations(locationTypeUUIDs, subjectType, organisationConfig);
        organisationConfig.getSettings().put(settingsKeyName, updatedCustomRegistrationLocations);
        organisationConfigRepository.save(organisationConfig);
    }

    private List<SubjectTypeSetting> getUpdatedCustomRegistrationLocations(List<String> locationTypeUUIDs, SubjectType subjectType, OrganisationConfig organisationConfig) {
        List<SubjectTypeSetting> savedSettings = organisationConfig.getCustomRegistrationLocations();
        List<SubjectTypeSetting> otherSubjectTypeSettings = filterSubjectTypeSettingsBasedOn(savedSettings, setting -> !setting.getSubjectTypeUUID().equals(subjectType.getUuid()));
        SubjectTypeSetting subjectTypeSetting = new SubjectTypeSetting();
        subjectTypeSetting.setSubjectTypeUUID(subjectType.getUuid());
        subjectTypeSetting.setLocationTypeUUIDs(locationTypeUUIDs);
        otherSubjectTypeSettings.add(subjectTypeSetting);
        return filterSubjectTypeSettingsBasedOn(otherSubjectTypeSettings, setting -> setting.getLocationTypeUUIDs() != null);
    }

    private List<SubjectTypeSetting> filterSubjectTypeSettingsBasedOn(List<SubjectTypeSetting> subjectTypeSettings, Predicate<SubjectTypeSetting> predicate) {
        return subjectTypeSettings
                .stream()
                .filter(predicate)
                .collect(Collectors.toList());
    }

    private Boolean isFeatureEnabled(String feature) {
        Long organisationId = UserContextHolder.getUserContext().getOrganisationId();
        OrganisationConfig organisationConfig = organisationConfigRepository.findByOrganisationId(organisationId);
        if (organisationConfig == null) {
            return false;
        }
        return organisationConfig.isFeatureEnabled(feature);
    }

    public List<OrganisationConfig> findAllWithFeatureEnabled(String feature) {
        return organisationConfigRepository.findAll()
                .stream()
                .filter(organisationConfig -> organisationConfig.isFeatureEnabled(feature))
                .collect(Collectors.toList());
    }

    public boolean isCommentEnabled() {
        return isFeatureEnabled("enableComments");
    }

    public boolean isMessagingEnabled() {
        return isFeatureEnabled(OrganisationConfigSettingKey.enableMessaging.name());
    }

    public boolean isFailOnValidationErrorEnabled() {
        return isFeatureEnabled(OrganisationConfigSettingKey.failOnValidationError.name());
    }

    @Override
    public boolean isNonScopeEntityChanged(DateTime lastModifiedDateTime) {
        return organisationConfigRepository.existsByLastModifiedDateTimeGreaterThan(lastModifiedDateTime);
    }

    public JsonObject getExportSettings() {
        Optional<OrganisationConfig> organisationConfig = getOrganisationConfig();
        if (organisationConfig.isPresent()) {
            return organisationConfig.get().getExportSettings();
        }
        return new JsonObject();
    }

    public ResponseEntity<?> saveNewExportSettings(String name, JsonObject request) {
        return saveExportSettings(name, request, false);
    }

    public ResponseEntity<?> updateExistingExportSettings(String name, JsonObject request) {
        return saveExportSettings(name, request, true);
    }

    private ResponseEntity<?> saveExportSettings(String name, JsonObject request, boolean shouldExist) {
            OrganisationConfig organisationConfig = getOrganisationConfig().orElse(new OrganisationConfig());
        if (StringUtils.hasText(name)) {
            JsonObject exportSettings = getExportSettings(organisationConfig);
            JsonObject exportSettingsForName = (JsonObject) exportSettings.get(name);
            if(shouldExist && exportSettingsForName == null) {
                return ResponseEntity.badRequest().body(ReactAdminUtil.generateJsonError(String.format("ExportSettings for name %s is not available to update", name)));
            } else if(!shouldExist && exportSettingsForName != null) {
                return ResponseEntity.badRequest().body(ReactAdminUtil.generateJsonError(String.format("ExportSettings for name %s already exists ", name)));
            }
            exportSettings.put(name, request);
            organisationConfig.assignUUIDIfRequired();
            organisationConfigRepository.save(organisationConfig);
            return ResponseEntity.ok(request);
        }
        return ResponseEntity.badRequest().body(ReactAdminUtil.generateJsonError("ExportSettings name is not specified in the save request"));
    }

    private Optional<OrganisationConfig> getOrganisationConfig() {
        return organisationConfigRepository.findAllByIsVoidedFalse().stream().findFirst();
    }

    private JsonObject getExportSettings(OrganisationConfig organisationConfig) {
        JsonObject savedSettings = organisationConfig.getExportSettings();
        if (savedSettings == null) {
            savedSettings = new JsonObject();
            organisationConfig.setExportSettings(savedSettings);
        }
        return savedSettings;
    }

    public ResponseEntity<?> deleteExportSettings(String name) {
        if (!StringUtils.hasText(name)) {
            return ResponseEntity.badRequest().body(ReactAdminUtil.generateJsonError("ExportSettings name is not specified in the save request"));
        }
        OrganisationConfig organisationConfig = getOrganisationConfig().orElse(new OrganisationConfig());
        JsonObject savedSettings = getExportSettings(organisationConfig);
        if (savedSettings == null || savedSettings.get(name) == null) {
            return ResponseEntity.badRequest().body(ReactAdminUtil.generateJsonError(String.format("ExportSettings for specified name \'%s\' not found", name)));
        }
        savedSettings.remove(name);
        organisationConfigRepository.save(organisationConfig);
        return ResponseEntity.ok().build();
    }

    public OrganisationConfig deleteMetadataRelatedSettings() {
        OrganisationConfig organisationConfig = getCurrentOrganisationConfig();
        organisationConfig.setSettings(updateOrganisationConfigSettings(getMetadataConfigSettingsAfterReset(),
                organisationConfig.getSettings()));
        organisationConfig.setExportSettings(new JsonObject());
        organisationConfig.setWorklistUpdationRule(null);
        organisationConfig.updateAudit();
        return organisationConfigRepository.save(organisationConfig);
    }

    private JsonObject getMetadataConfigSettingsAfterReset() {
        OrganisationConfigSettingKey[] metadataRelatedConfigSettingKeys = {
                OrganisationConfigSettingKey.searchFilters,
                OrganisationConfigSettingKey.customRegistrationLocations,
                OrganisationConfigSettingKey.myDashboardFilters,
                OrganisationConfigSettingKey.searchResultFields,
                OrganisationConfigSettingKey.lowestAddressLevelType
        };
        JsonObject settings = new JsonObject();
        Arrays.asList(metadataRelatedConfigSettingKeys).stream()
                .forEach(settingKey -> settings.put(String.valueOf(settingKey), Collections.emptyList()));
        settings.put(OrganisationConfig.Extension.EXTENSION_DIR, Collections.emptyList());
        return settings;
    }

    public void setMetabaseSetupEnabled(Organisation organisation, boolean isEnabled) {
        OrganisationConfig config = organisationConfigRepository.findByOrganisationId(organisation.getId());
        config.setMetabaseSetupEnabled(isEnabled);
        organisationConfigRepository.save(config);
    }

    public boolean isMetabaseSetupEnabled(Organisation organisation) {
        OrganisationConfig config = organisationConfigRepository.findByOrganisationId(organisation.getId());
        return config.isMetabaseSetupEnabled();
    }

    public String getMetabaseSyncStatus(Organisation organisation) {
        OrganisationConfig config = organisationConfigRepository.findByOrganisationId(organisation.getId());
        return config.getMetabaseSyncStatus();
    }

    public void setMetabaseSyncStatus(Organisation organisation, String status) {
        OrganisationConfig config = organisationConfigRepository.findByOrganisationId(organisation.getId());
        config.setMetabaseSyncStatus(status);
        organisationConfigRepository.save(config);
    }

    public void removeVoidedAddressLevelTypeFromCustomRegistrationLocations(Organisation organisation, String voidedAddressLevelTypeUuid) {
        OrganisationConfig organisationConfig = organisationConfigRepository.findByOrganisationId(organisation.getId());
        String settingsKeyName = KeyType.customRegistrationLocations.toString();

        // Get the current custom registration location settings
        List<SubjectTypeSetting> customRegistrationLocations = organisationConfig.getCustomRegistrationLocations();

        // For each subject type setting, remove the voided address level type from locationTypeUUIDs
        List<SubjectTypeSetting> updatedSettings = new ArrayList<>();
        boolean configChanged = false;

        for (SubjectTypeSetting setting : customRegistrationLocations) {
            List<String> locationTypeUUIDs = setting.getLocationTypeUUIDs();
            if (locationTypeUUIDs != null && locationTypeUUIDs.contains(voidedAddressLevelTypeUuid)) {
                // Remove the voided type from the list
                locationTypeUUIDs.remove(voidedAddressLevelTypeUuid);
                configChanged = true;
            }

            // Only add settings that still have at least one location type
            if (locationTypeUUIDs != null && !locationTypeUUIDs.isEmpty()) {
                updatedSettings.add(setting);
            } else {
                configChanged = true; // Setting removed completely
            }
        }

        // Update the config if changes were made
        if (configChanged) {
            organisationConfig.getSettings().put(settingsKeyName, updatedSettings);
            organisationConfigRepository.save(organisationConfig);
        }
    }
}
