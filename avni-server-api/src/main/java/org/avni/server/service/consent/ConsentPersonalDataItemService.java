package org.avni.server.service.consent;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.dao.consent.ConsentPersonalDataItemRepository;
import org.avni.server.domain.JsonObject;
import org.avni.server.domain.accessControl.PrivilegeType;
import org.avni.server.domain.consent.ConsentPersonalDataItem;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.util.BadRequestError;
import org.avni.server.domain.util.EntityUtil;
import org.avni.server.web.request.consent.ConsentPersonalDataItemContract;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * The organisation's own personal data items. Reads need a signed-in user; every write needs Edit consent notice.
 * Every read is limited to the user's own organisation, because the access rule still shows an organisation
 * group's other members' rows.
 */
@Service
public class ConsentPersonalDataItemService {
    public static final int MAX_NAME = 255;
    private static final String UUID_RULE = "consent_personal_data_item_uuid_org";
    private static final String NAME_RULE = "consent_personal_data_item_name";
    private final ConsentPersonalDataItemRepository repository;
    private final ConsentTemplateSetService templateSetService;
    private final AccessControlService accessControlService;

    public ConsentPersonalDataItemService(ConsentPersonalDataItemRepository repository, ConsentTemplateSetService templateSetService,
                                          AccessControlService accessControlService) {
        this.repository = repository;
        this.templateSetService = templateSetService;
        this.accessControlService = accessControlService;
    }

    /**
     * A second item with a live item's name, saved at the same moment past the name check: the database refuses it.
     */
    public static class NameTaken extends RuntimeException {
        public NameTaken(String name) {
            super(String.format("A personal data item named %s already exists", name));
        }
    }

    /**
     * A create naming a uuid already used here for an item with other details.
     */
    public static class UuidTaken extends RuntimeException {
        public UuidTaken(String uuid) {
            super(String.format("Personal data item %s was already created with different details. Reload the list to see it", uuid));
        }
    }

    @Transactional(readOnly = true)
    public List<ConsentPersonalDataItem> list() {
        return repository.findAllByOrganisationIdAndIsVoidedFalseOrderByNameAsc(organisationId());
    }

    @Transactional(readOnly = true)
    public ConsentPersonalDataItem get(String uuid) {
        ConsentPersonalDataItem item = repository.findByUuidAndOrganisationId(uuid, organisationId());
        if (item == null) throw new EntityNotFoundException(String.format("Personal data item %s not found", uuid));
        return item;
    }

    @Transactional
    public ConsentPersonalDataItem create(ConsentPersonalDataItemContract contract) {
        accessControlService.checkPrivilege(PrivilegeType.EditConsentNotice);
        ConsentPersonalDataItem item = new ConsentPersonalDataItem();
        if (contract.uuid() == null || contract.uuid().isBlank()) item.assignUUID();
        else {
            // The page sends its own uuid on every attempt: a retry after a lost reply gets the item it made
            ConsentPersonalDataItem existing = repository.findByUuidAndOrganisationId(contract.uuid(), organisationId());
            if (existing != null) {
                String name = contract.name() == null ? "" : contract.name().trim();
                if (existing.getName().equals(name) && Objects.equals(existing.getGroupCode(), contract.groupCode())
                        && existing.isSensitive() == Boolean.TRUE.equals(contract.isSensitive()))
                    return existing;
                throw new UuidTaken(contract.uuid());
            }
            item.setUuid(contract.uuid());
        }
        return write(item, contract);
    }

    @Transactional
    public ConsentPersonalDataItem update(String uuid, ConsentPersonalDataItemContract contract) {
        accessControlService.checkPrivilege(PrivilegeType.EditConsentNotice);
        return write(get(uuid), contract);
    }

    @Transactional
    public ConsentPersonalDataItem voidItem(String uuid) {
        accessControlService.checkPrivilege(PrivilegeType.EditConsentNotice);
        ConsentPersonalDataItem item = get(uuid);
        if (item.isVoided()) return item;
        item.setVoided(true);
        item.setName(EntityUtil.getVoidedName(item.getName(), item.getId()));
        item.updateAudit();
        return repository.saveAndFlush(item);
    }

    private ConsentPersonalDataItem write(ConsentPersonalDataItem item, ConsentPersonalDataItemContract contract) {
        String name = contract.name() == null ? "" : contract.name().trim();
        if (name.isEmpty()) throw new BadRequestError("A personal data item needs a name");
        if (name.length() > MAX_NAME) throw new BadRequestError("A personal data item's name can be at most %d characters", MAX_NAME);
        ConsentPersonalDataItem sameName = repository.findFirstByOrganisationIdAndNameIgnoreCaseAndIsVoidedFalse(organisationId(), name);
        if (sameName != null && !sameName.getUuid().equals(item.getUuid()))
            throw new BadRequestError("A personal data item named %s already exists", name);
        ConsentNoticeCodeCatalogue catalogue = templateSetService.catalogue(templateSetService.getLatestReleased());
        if (!catalogue.dataItemGroups().contains(contract.groupCode()))
            throw new BadRequestError("%s is not a data item group in %s. Use one of: %s", contract.groupCode(), catalogue.setName(),
                    String.join(", ", catalogue.dataItemGroups()));
        if (!ConsentNoticeTranslations.valid(contract.translations()))
            throw new BadRequestError("%s", ConsentNoticeTranslations.PROBLEM);

        item.setName(name);
        item.setGroupCode(contract.groupCode());
        item.setSensitive(Boolean.TRUE.equals(contract.isSensitive()));
        if (contract.translations() != null) item.setTranslations(new JsonObject(contract.translations()));
        item.updateAudit();
        try {
            return repository.saveAndFlush(item);
        } catch (DataIntegrityViolationException e) {
            throw refusal(e, name, item.getUuid());
        }
    }

    /**
     * The database's refusal of a save that got past the checks, as the sentence for the rule it broke.
     */
    public static RuntimeException refusal(DataIntegrityViolationException e, String name, String uuid) {
        String rule = null;
        for (Throwable cause = e; cause != null && rule == null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) rule = violation.getConstraintName();
        }
        if (UUID_RULE.equalsIgnoreCase(rule)) return new UuidTaken(uuid);
        if (NAME_RULE.equalsIgnoreCase(rule)) return new NameTaken(name);
        return e;
    }

    private static Long organisationId() {
        return UserContextHolder.getUserContext().getOrganisationId();
    }
}
