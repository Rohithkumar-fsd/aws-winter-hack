package com.blanketrun.inventory.repository;

import com.blanketrun.inventory.entity.InventoryStock;
import com.blanketrun.inventory.entity.ItemCondition;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface InventoryStockRepository extends JpaRepository<InventoryStock, UUID> {

    @Query("SELECT s.collectionPoint.id FROM InventoryStock s WHERE s.id = :id")
    Optional<UUID> findCollectionPointIdById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM InventoryStock s WHERE s.collectionPoint.id = :cpId AND s.category.id = :catId AND s.condition = :condition")
    Optional<InventoryStock> findForUpdate(
            @Param("cpId") UUID collectionPointId,
            @Param("catId") UUID categoryId,
            @Param("condition") ItemCondition condition
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM InventoryStock s WHERE s.id = :id")
    Optional<InventoryStock> findByIdForUpdate(@Param("id") UUID id);

    @Query("""
            SELECT s FROM InventoryStock s
            WHERE (:cpId IS NULL OR s.collectionPoint.id = :cpId)
              AND (:catId IS NULL OR s.category.id = :catId)
              AND (:condition IS NULL OR s.condition = :condition)
              AND (:allocatableOnly = FALSE OR (s.condition <> com.blanketrun.inventory.entity.ItemCondition.DAMAGED AND s.availableQuantity > 0))
            """)
    Page<InventoryStock> search(
            @Param("cpId") UUID collectionPointId,
            @Param("catId") UUID categoryId,
            @Param("condition") ItemCondition condition,
            @Param("allocatableOnly") boolean allocatableOnly,
            Pageable pageable
    );

    @Query("SELECT COALESCE(SUM(s.availableQuantity), 0) FROM InventoryStock s WHERE s.condition <> com.blanketrun.inventory.entity.ItemCondition.DAMAGED")
    long sumAllocatableAvailableQuantity();
}
