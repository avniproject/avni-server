package org.avni.server.web.consent;

import jakarta.persistence.EntityNotFoundException;
import org.avni.server.domain.accessControl.AvniAccessException;
import org.avni.server.service.consent.ConsentPersonalDataItemService;
import org.avni.server.util.BadRequestError;
import org.avni.server.util.ReactAdminUtil;
import org.avni.server.web.request.consent.ConsentPersonalDataItemContract;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * The organisation's own personal data items, for the notice's purposes to name (avni-webapp#1870). Reads need a
 * signed-in user; writes need Edit consent notice, checked in ConsentPersonalDataItemService. Delete voids. A create
 * repeating a uuid answers the item already made when its name, group and sensitivity match, else 409.
 */
@RestController
@RequestMapping("/web/consentPersonalDataItem")
public class ConsentPersonalDataItemController {
    private final ConsentPersonalDataItemService service;

    public ConsentPersonalDataItemController(ConsentPersonalDataItemService service) {
        this.service = service;
    }

    @GetMapping
    @Transactional(readOnly = true)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public List<ConsentPersonalDataItemContract> list() {
        return service.list().stream().map(ConsentPersonalDataItemContract::fromEntity).toList();
    }

    @GetMapping("/{uuid}")
    @Transactional(readOnly = true)
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public ConsentPersonalDataItemContract get(@PathVariable String uuid) {
        return ConsentPersonalDataItemContract.fromEntity(service.get(uuid));
    }

    @PostMapping
    @Transactional
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public ConsentPersonalDataItemContract create(@RequestBody ConsentPersonalDataItemContract contract) {
        return ConsentPersonalDataItemContract.fromEntity(service.create(contract));
    }

    @PutMapping("/{uuid}")
    @Transactional
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public ConsentPersonalDataItemContract update(@PathVariable String uuid, @RequestBody ConsentPersonalDataItemContract contract) {
        return ConsentPersonalDataItemContract.fromEntity(service.update(uuid, contract));
    }

    @DeleteMapping("/{uuid}")
    @Transactional
    @PreAuthorize(value = "hasAnyAuthority('user')")
    public ConsentPersonalDataItemContract voidItem(@PathVariable String uuid) {
        return ConsentPersonalDataItemContract.fromEntity(service.voidItem(uuid));
    }

    /**
     * Local, as ConsentNoticeController does: ErrorInterceptors answers these with a stack trace or an empty body.
     */
    @ExceptionHandler(BadRequestError.class)
    public ResponseEntity<Object> badRequest(BadRequestError e) {
        return ResponseEntity.badRequest().body(ReactAdminUtil.generateJsonError(e.getMessage()));
    }

    @ExceptionHandler(AvniAccessException.class)
    public ResponseEntity<Object> forbidden(AvniAccessException e) {
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ReactAdminUtil.generateJsonError(e.getMessage()));
    }

    @ExceptionHandler(EntityNotFoundException.class)
    public ResponseEntity<Object> notFound(EntityNotFoundException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ReactAdminUtil.generateJsonError(e.getMessage()));
    }

    @ExceptionHandler({ConsentPersonalDataItemService.NameTaken.class, ConsentPersonalDataItemService.UuidTaken.class})
    public ResponseEntity<Object> conflict(RuntimeException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(ReactAdminUtil.generateJsonError(e.getMessage()));
    }
}
