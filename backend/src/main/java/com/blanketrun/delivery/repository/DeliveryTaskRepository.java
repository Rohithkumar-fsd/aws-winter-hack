package com.blanketrun.delivery.repository;

import com.blanketrun.delivery.entity.DeliveryStatus;
import com.blanketrun.delivery.entity.DeliveryTask;
import com.blanketrun.user.entity.User;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DeliveryTaskRepository extends JpaRepository<DeliveryTask, UUID> {

    record LockKeys(UUID allocationId, UUID shelterRequestId, UUID inventoryStockId) {
    }

    @Query("""
            SELECT new com.blanketrun.delivery.repository.DeliveryTaskRepository$LockKeys(
                d.allocation.id,
                d.allocation.shelterRequest.id,
                d.allocation.inventoryStock.id
            )
            FROM DeliveryTask d
            WHERE d.id = :id
            """)
    Optional<LockKeys> findLockKeysById(@Param("id") UUID id);

    Optional<DeliveryTask> findByAllocationId(UUID allocationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM DeliveryTask d WHERE d.allocation.id = :allocationId")
    Optional<DeliveryTask> findByAllocationIdForUpdate(@Param("allocationId") UUID allocationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM DeliveryTask d WHERE d.id = :id")
    Optional<DeliveryTask> findByIdForUpdate(@Param("id") UUID id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE DeliveryTask d
            SET d.volunteer = :volunteer,
                d.status = com.blanketrun.delivery.entity.DeliveryStatus.CLAIMED,
                d.claimedAt = :now,
                d.claimExpiresAt = :expiresAt,
                d.updatedAt = :now,
                d.version = d.version + 1
            WHERE d.id = :taskId
              AND d.status = com.blanketrun.delivery.entity.DeliveryStatus.AVAILABLE
              AND d.volunteer IS NULL
            """)
    int claimAtomically(
            @Param("taskId") UUID taskId,
            @Param("volunteer") User volunteer,
            @Param("now") Instant now,
            @Param("expiresAt") Instant expiresAt
    );

    @Query("""
            SELECT d.id
            FROM DeliveryTask d
            WHERE d.status = com.blanketrun.delivery.entity.DeliveryStatus.CLAIMED
              AND d.claimExpiresAt IS NOT NULL
              AND d.claimExpiresAt <= :now
            ORDER BY d.id ASC
            """)
    List<UUID> findExpiredClaimedIds(@Param("now") Instant now);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            UPDATE DeliveryTask d
            SET d.volunteer = NULL,
                d.claimedAt = NULL,
                d.claimExpiresAt = NULL,
                d.status = com.blanketrun.delivery.entity.DeliveryStatus.AVAILABLE,
                d.updatedAt = :now,
                d.version = d.version + 1
            WHERE d.id = :taskId
              AND d.status = com.blanketrun.delivery.entity.DeliveryStatus.CLAIMED
              AND d.claimExpiresAt IS NOT NULL
              AND d.claimExpiresAt <= :now
            """)
    int releaseIfExpired(@Param("taskId") UUID taskId, @Param("now") Instant now);

    @Query("""
            SELECT d FROM DeliveryTask d
            WHERE (:status IS NULL OR d.status = :status)
              AND (:volunteerId IS NULL OR d.volunteer.id = :volunteerId)
              AND (:shelterId IS NULL OR d.shelter.id = :shelterId)
              AND (:cpId IS NULL OR d.collectionPoint.id = :cpId)
            """)
    Page<DeliveryTask> search(
            @Param("status") DeliveryStatus status,
            @Param("volunteerId") UUID volunteerId,
            @Param("shelterId") UUID shelterId,
            @Param("cpId") UUID collectionPointId,
            Pageable pageable
    );

    long countByStatus(DeliveryStatus status);
}
