package com.blanketrun.delivery.dto;

import com.blanketrun.delivery.entity.DeliveryStatus;
import java.time.Instant;
import java.util.UUID;

public record DeliveryTaskResponse(
        UUID id,
        UUID allocationId,
        UUID shelterRequestId,
        String categoryCode,
        int quantity,
        double distanceKm,
        UUID collectionPointId,
        String collectionPointName,
        String collectionPointAddress,
        UUID shelterId,
        String shelterName,
        String shelterAddress,
        UUID volunteerId,
        String volunteerName,
        DeliveryStatus status,
        Instant claimedAt,
        Instant claimExpiresAt,
        Instant pickedUpAt,
        Instant inTransitAt,
        Instant deliveredAt,
        Instant returnedAt,
        UUID confirmedById,
        String confirmedByName,
        Instant confirmedAt,
        String confirmationNotes,
        Instant createdAt,
        Instant updatedAt
) {
}
