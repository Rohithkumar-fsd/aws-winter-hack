package com.blanketrun.allocation.repository;

import com.blanketrun.allocation.entity.Allocation;
import com.blanketrun.allocation.entity.AllocationStatus;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AllocationRepository extends JpaRepository<Allocation, UUID> {

    record LockKeys(UUID shelterRequestId, UUID inventoryStockId) {
    }

    @Query("""
            SELECT new com.blanketrun.allocation.repository.AllocationRepository$LockKeys(
                a.shelterRequest.id,
                a.inventoryStock.id
            )
            FROM Allocation a
            WHERE a.id = :id
            """)
    Optional<LockKeys> findLockKeysById(@Param("id") UUID id);

    @Query("""
            SELECT DISTINCT a.inventoryStock.id
            FROM Allocation a
            WHERE a.shelterRequest.id = :requestId
              AND a.status = :status
            ORDER BY a.inventoryStock.id ASC
            """)
    List<UUID> findStockIdsByShelterRequestIdAndStatus(
            @Param("requestId") UUID shelterRequestId,
            @Param("status") AllocationStatus status
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Allocation a WHERE a.id = :id")
    Optional<Allocation> findByIdForUpdate(@Param("id") UUID id);

    boolean existsByShelterRequestIdAndStatusNotIn(UUID shelterRequestId, Collection<AllocationStatus> statuses);

    boolean existsByShelterRequestIdAndStatus(UUID shelterRequestId, AllocationStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Allocation a WHERE a.shelterRequest.id = :requestId AND a.status = :status ORDER BY a.id ASC")
    List<Allocation> findByShelterRequestIdAndStatusForUpdate(
            @Param("requestId") UUID shelterRequestId,
            @Param("status") AllocationStatus status
    );

    @Query("""
            SELECT a FROM Allocation a
            WHERE (:requestId IS NULL OR a.shelterRequest.id = :requestId)
              AND (:cpId IS NULL OR a.collectionPoint.id = :cpId)
              AND (:status IS NULL OR a.status = :status)
            """)
    Page<Allocation> search(
            @Param("requestId") UUID shelterRequestId,
            @Param("cpId") UUID collectionPointId,
            @Param("status") AllocationStatus status,
            Pageable pageable
    );
}
