package com.sanigest.company.controller;

import com.sanigest.company.entity.Company;
import com.sanigest.company.service.CompanyService;
import com.sanigest.http.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/companies")
public class CompanyController {
    private final CompanyService service;
    public CompanyController(CompanyService service) { this.service = service; }
    @PostMapping
    public ResponseEntity<ApiResponse<Company>> create(@Valid @RequestBody CompanyRequest request, @AuthenticationPrincipal Jwt jwt) {
        if (jwt.getSubject() == null || jwt.getSubject().isBlank()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Token must contain a subject");
        }
        Company company = service.create(request, jwt.getSubject());
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Company created", company));
    }
}
