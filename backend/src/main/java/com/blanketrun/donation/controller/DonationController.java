package com.blanketrun.donation.controller;

import com.blanketrun.common.dto.PageResponse;
import com.blanketrun.donation.dto.CreateDonationRequest;
import com.blanketrun.donation.dto.DonationResponse;
import com.blanketrun.donation.service.DonationService;
import jakarta.validation.Valid;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/donations")
public class DonationController {

    private final DonationService donationService;

    public DonationController(DonationService donationService) {
        this.donationService = donationService;
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'COLLECTION_MANAGER')")
    public ResponseEntity<DonationResponse> recordDonation(
            @Valid @RequestBody CreateDonationRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            Authentication authentication
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(donationService.recordDonation(request, authentication.getName(), idempotencyKey));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'COLLECTION_MANAGER')")
    public PageResponse<DonationResponse> list(
            @RequestParam(required = false) UUID collectionPointId,
            @PageableDefault(size = 20, sort = "receivedAt", direction = Sort.Direction.DESC) Pageable pageable,
            Authentication authentication
    ) {
        return donationService.list(collectionPointId, authentication.getName(), pageable);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'COLLECTION_MANAGER')")
    public DonationResponse getById(@PathVariable UUID id, Authentication authentication) {
        return donationService.getById(id, authentication.getName());
    }
}
