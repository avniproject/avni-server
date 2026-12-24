package org.avni.server.web;

import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.AddressLevelService;
import org.avni.server.service.OrganisationConfigService;
import org.avni.server.service.abdm.AbdmSwitchGuard;
import org.avni.server.web.request.AddressLevelContract;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.slf4j.LoggerFactory;

import java.util.LinkedHashMap;
import java.util.List;

@RestController
@Transactional(readOnly = true)
public class OrganisationConfigSearchController {

    private final OrganisationConfigService organisationConfigService;
    private final Logger logger;
    private final AddressLevelService addressLevelService;
    private final AbdmSwitchGuard abdmSwitchGuard;

    @Autowired
    public OrganisationConfigSearchController(OrganisationConfigService organisationConfigService, AddressLevelService addressLevelService, AbdmSwitchGuard abdmSwitchGuard) {
        this.abdmSwitchGuard = abdmSwitchGuard;
        this.organisationConfigService = organisationConfigService;
        logger = LoggerFactory.getLogger(this.getClass());
        this.addressLevelService = addressLevelService;
    }

    @GetMapping(value = "/web/organisationConfig")
    @ResponseBody
    public ResponseEntity<LinkedHashMap<String, Object>> getOrganisationSearchConfig() {
        Long organisationId = UserContextHolder.getUserContext().getOrganisation().getId();
        try {
            LinkedHashMap<String, Object> organisationSettings = organisationConfigService.getOrganisationSettings(organisationId);
            organisationSettings.put("abdmAvailable", abdmSwitchGuard.available(organisationId));
            return new ResponseEntity<>(organisationSettings, HttpStatus.OK);
        } catch (Exception e) {
            logger.error(e.getMessage(), e);
        }
        return ResponseEntity.status(500).build();
    }

    @GetMapping(value = "/web/locations")
    @ResponseBody
    public ResponseEntity<List<AddressLevelContract>> getAll() {
        return new ResponseEntity(addressLevelService.getAllLocations(), HttpStatus.OK);
    }
}
