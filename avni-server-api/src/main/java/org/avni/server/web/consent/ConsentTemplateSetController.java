package org.avni.server.web.consent;

import org.avni.server.domain.JsonObject;
import org.avni.server.domain.User;
import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.domain.consent.ConsentTemplateSet;
import org.avni.server.domain.consent.ConsentTemplateSetLanguage;
import org.avni.server.framework.security.UserContextHolder;
import org.avni.server.service.accessControl.AccessControlService;
import org.avni.server.service.consent.ConsentTemplateSetService;
import org.avni.server.util.BadRequestError;
import org.avni.server.util.ReactAdminUtil;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/web/consentTemplateSet")
public class ConsentTemplateSetController {
    private final ConsentTemplateSetService templateSetService;
    private final AccessControlService accessControlService;

    public ConsentTemplateSetController(ConsentTemplateSetService templateSetService, AccessControlService accessControlService) {
        this.templateSetService = templateSetService;
        this.accessControlService = accessControlService;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public List<JsonObject> getAll() {
        assertActingAsSuperAdmin();
        return templateSetService.getAll().stream().map(this::summary).collect(Collectors.toList());
    }

    @GetMapping("/{uuid}")
    @Transactional(readOnly = true)
    public JsonObject getOne(@PathVariable String uuid) {
        assertActingAsSuperAdmin();
        return detail(templateSetService.get(uuid));
    }

    @PostMapping("/{uuid}/draft")
    @Transactional
    public JsonObject createDraft(@PathVariable String uuid, @RequestBody JsonObject request) {
        assertActingAsSuperAdmin();
        return detail(templateSetService.createDraftFrom(uuid, request.getString("name")));
    }

    @PutMapping("/{uuid}/structure")
    @Transactional
    public JsonObject saveStructure(@PathVariable String uuid, @RequestParam int version, @RequestBody JsonObject structure) {
        assertActingAsSuperAdmin();
        return detail(templateSetService.saveStructure(uuid, version, structure));
    }

    @PutMapping("/{uuid}/language/{locale}")
    @Transactional
    public JsonObject saveLanguage(@PathVariable String uuid, @PathVariable String locale, @RequestParam int version, @RequestBody JsonObject content) {
        assertActingAsSuperAdmin();
        ConsentTemplateSetLanguage language = templateSetService.saveLanguage(uuid, version, ConsentTemplateSetService.parseLocale(locale), content);
        return language(language).with("templateSetVersion", language.getTemplateSet().getVersion());
    }

    @PostMapping("/{uuid}/release")
    @Transactional
    public JsonObject release(@PathVariable String uuid, @RequestParam int version) {
        assertActingAsSuperAdmin();
        return detail(templateSetService.release(uuid, version));
    }

    @GetMapping("/{uuid}/export")
    @Transactional(readOnly = true)
    public ResponseEntity<JsonObject> export(@PathVariable String uuid) {
        assertActingAsSuperAdmin();
        JsonObject exported = templateSetService.exportSet(uuid);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .header(HttpHeaders.CONTENT_DISPOSITION, String.format("attachment; filename=\"%s.json\"", exported.getString("name").replaceAll("[^A-Za-z0-9._-]", "_")))
                .body(exported);
    }

    @PostMapping("/import")
    @Transactional
    public JsonObject importSet(@RequestBody JsonObject exported, @RequestParam(required = false) Integer version) {
        assertActingAsSuperAdmin();
        return detail(templateSetService.importSet(exported, version));
    }

    @GetMapping("/{uuidOrLatest}/options")
    @Transactional(readOnly = true)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public JsonObject options(@PathVariable String uuidOrLatest, @RequestParam(defaultValue = "en") String locale) {
        return templateSetService.options(uuidOrLatest, ConsentTemplateSetService.parseLocale(locale));
    }

    private void assertActingAsSuperAdmin() {
        accessControlService.assertIsSuperAdmin();
        // Same test as UserContext.isActingAsSuperAdmin() once assertIsSuperAdmin has passed. That method reads the
        // transient User.isAdmin, which only AuthService sets, so it can't be used where the user is loaded otherwise.
        if (UserContextHolder.getUserContext().getOrganisationUUID() != null) {
            User user = UserContextHolder.getUser();
            throw AvniAccessException.createForAdminInsideOrganisation(user);
        }
    }

    private JsonObject summary(ConsentTemplateSet templateSet) {
        return new JsonObject()
                .with("uuid", templateSet.getUuid())
                .with("name", templateSet.getName())
                .with("status", templateSet.getStatus().name())
                .with("version", templateSet.getVersion())
                .with("releasedDateTime", templateSet.getReleasedDateTime())
                .with("lastModifiedDateTime", templateSet.getLastModifiedDateTime())
                .with("locales", templateSetService.getLanguages(templateSet).stream().map(l -> l.getLocale().name()).collect(Collectors.toList()));
    }

    private JsonObject detail(ConsentTemplateSet templateSet) {
        return summary(templateSet)
                .with("structure", templateSet.getStructure())
                .with("languages", templateSetService.getLanguages(templateSet).stream().map(this::language).collect(Collectors.toList()));
    }

    private JsonObject language(ConsentTemplateSetLanguage language) {
        return new JsonObject()
                .with("uuid", language.getUuid())
                .with("locale", language.getLocale().name())
                .with("content", language.getContent());
    }

    /**
     * Local to this controller, as OrganisationConfigController and FormController do: ErrorInterceptors answers a
     * BadRequestError with a full Java stack trace, or an empty body where avni.exception.in.response is off, so the
     * super admin screen could not show why a release or save was refused. {message: ...} is what it reads.
     */
    @ExceptionHandler(BadRequestError.class)
    public ResponseEntity<Object> badRequest(BadRequestError e) {
        return ResponseEntity.badRequest().body(ReactAdminUtil.generateJsonError(e.getMessage()));
    }
}
