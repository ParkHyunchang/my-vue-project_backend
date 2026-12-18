package com.hyunchang.webapp.controller;

import com.hyunchang.webapp.dto.IncidentDto;
import com.hyunchang.webapp.service.IncidentService;
import com.hyunchang.webapp.util.SecurityUtils;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/company/incidents")
@PreAuthorize("hasRole('ADMIN')")
public class IncidentController {
    private final IncidentService service;

    public IncidentController(IncidentService service) {
        this.service = service;
    }

    @GetMapping
    public ResponseEntity<List<IncidentDto>> list() {
        return response(service.list(SecurityUtils.getCurrentUserId()));
    }

    @PostMapping("/{id}/dismiss")
    public ResponseEntity<List<IncidentDto>> dismiss(@PathVariable String id) {
        return response(service.dismiss(SecurityUtils.getCurrentUserId(), id));
    }

    private ResponseEntity<List<IncidentDto>> response(List<IncidentDto> value) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(value);
    }
}
