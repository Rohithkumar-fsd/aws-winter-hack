package com.blanketrun.delivery.mapper;

import com.blanketrun.allocation.entity.Allocation;
import com.blanketrun.delivery.dto.DeliveryTaskResponse;
import com.blanketrun.delivery.entity.DeliveryTask;
import com.blanketrun.user.entity.User;
import org.springframework.stereotype.Component;

@Component
public class DeliveryMapper {

    public DeliveryTaskResponse toResponse(DeliveryTask task) {
        Allocation alloc = task.getAllocation();
        User volunteer = task.getVolunteer();
        User confirmedBy = task.getConfirmedBy();

        return new DeliveryTaskResponse(
                task.getId(),
                alloc.getId(),
                alloc.getShelterRequest().getId(),
                alloc.getShelterRequest().getCategory().getCode(),
                alloc.getAllocatedQuantity(),
                alloc.getDistanceKm(),
                task.getCollectionPoint().getId(),
                task.getCollectionPoint().getName(),
                task.getCollectionPoint().getAddress(),
                task.getShelter().getId(),
                task.getShelter().getName(),
                task.getShelter().getAddress(),
                volunteer != null ? volunteer.getId() : null,
                volunteer != null ? volunteer.getFullName() : null,
                task.getStatus(),
                task.getClaimedAt(),
                task.getClaimExpiresAt(),
                task.getPickedUpAt(),
                task.getInTransitAt(),
                task.getDeliveredAt(),
                task.getReturnedAt(),
                confirmedBy != null ? confirmedBy.getId() : null,
                confirmedBy != null ? confirmedBy.getFullName() : null,
                task.getConfirmedAt(),
                task.getConfirmationNotes(),
                task.getCreatedAt(),
                task.getUpdatedAt()
        );
    }
}
