package com.blanketrun.donation.service;

import com.blanketrun.common.dto.PageResponse;
import com.blanketrun.donation.dto.CreateDonationRequest;
import com.blanketrun.donation.dto.DonationResponse;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

public interface DonationService {
    DonationResponse recordDonation(CreateDonationRequest request, String actorEmail);

    DonationResponse recordDonation(CreateDonationRequest request, String actorEmail, String idempotencyKey);

    DonationResponse getById(UUID id, String actorEmail);

    PageResponse<DonationResponse> list(UUID collectionPointId, String actorEmail, Pageable pageable);
}
