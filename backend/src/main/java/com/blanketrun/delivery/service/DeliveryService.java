package com.blanketrun.delivery.service;

import com.blanketrun.allocation.entity.Allocation;
import com.blanketrun.common.dto.PageResponse;
import com.blanketrun.delivery.dto.ConfirmDeliveryRequest;
import com.blanketrun.delivery.dto.DeliveryTaskResponse;
import com.blanketrun.delivery.dto.RerouteDeliveryRequest;
import com.blanketrun.delivery.entity.DeliveryStatus;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

public interface DeliveryService {
    void createForAllocation(Allocation allocation);

    void cancelForAllocation(UUID allocationId);

    DeliveryTaskResponse claimTask(UUID taskId, String volunteerEmail);

    DeliveryTaskResponse unclaimTask(UUID taskId, String volunteerEmail);

    DeliveryTaskResponse failDelivery(UUID taskId, String reason, String actorEmail);

    DeliveryTaskResponse markPickedUp(UUID taskId, String volunteerEmail);

    DeliveryTaskResponse markInTransit(UUID taskId, String volunteerEmail);

    DeliveryTaskResponse markDelivered(UUID taskId, String volunteerEmail);

    DeliveryTaskResponse confirmDelivery(UUID taskId, ConfirmDeliveryRequest request, String actorEmail);

    DeliveryTaskResponse rerouteDelivery(UUID taskId, RerouteDeliveryRequest request, String actorEmail);

    DeliveryTaskResponse requestReturnToHub(UUID taskId, String reason, String actorEmail);

    DeliveryTaskResponse confirmReturnToHub(UUID taskId, String notes, String actorEmail);

    int releaseExpiredClaims();

    DeliveryTaskResponse getById(UUID taskId);

    PageResponse<DeliveryTaskResponse> list(
            DeliveryStatus status,
            boolean myTasks,
            UUID shelterId,
            UUID collectionPointId,
            String currentUserEmail,
            Pageable pageable
    );
}
