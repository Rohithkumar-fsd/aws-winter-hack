package com.blanketrun.inventory.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.blanketrun.collection.entity.CollectionPoint;
import com.blanketrun.collection.repository.CollectionPointRepository;
import com.blanketrun.common.exception.BadRequestException;
import com.blanketrun.inventory.dto.MarkDamagedRequest;
import com.blanketrun.inventory.entity.InventoryEvent;
import com.blanketrun.inventory.entity.InventoryStock;
import com.blanketrun.inventory.entity.ItemCategory;
import com.blanketrun.inventory.entity.ItemCondition;
import com.blanketrun.inventory.mapper.InventoryMapper;
import com.blanketrun.inventory.repository.InventoryEventRepository;
import com.blanketrun.inventory.repository.InventoryStockRepository;
import com.blanketrun.user.entity.Role;
import com.blanketrun.user.entity.User;
import com.blanketrun.user.repository.UserRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class InventoryServiceImplTest {

    @Mock
    private InventoryStockRepository stockRepository;
    @Mock
    private InventoryEventRepository eventRepository;
    @Mock
    private CollectionPointRepository collectionPointRepository;
    @Mock
    private UserRepository userRepository;

    private InventoryServiceImpl inventoryService;

    private User admin;
    private CollectionPoint cp;
    private ItemCategory blanket;

    @BeforeEach
    void setUp() {
        inventoryService = new InventoryServiceImpl(
                stockRepository,
                eventRepository,
                collectionPointRepository,
                userRepository,
                new InventoryMapper()
        );

        admin = new User();
        admin.setId(UUID.randomUUID());
        admin.setEmail("admin@blanketrun.org");
        admin.setFullName("Admin");
        admin.setRole(Role.ADMIN);

        cp = new CollectionPoint();
        cp.setId(UUID.randomUUID());
        cp.setName("Central Hub");

        blanket = new ItemCategory();
        blanket.setId(UUID.randomUUID());
        blanket.setCode("BLANKET");
        blanket.setName("Warm Blanket");
    }

    @Test
    void markDamagedShouldRejectAlreadyDamagedStock() {
        UUID stockId = UUID.randomUUID();
        InventoryStock damaged = new InventoryStock();
        damaged.setId(stockId);
        damaged.setCollectionPoint(cp);
        damaged.setCategory(blanket);
        damaged.setCondition(ItemCondition.DAMAGED);
        damaged.setTotalQuantity(5);
        damaged.setAvailableQuantity(5);

        when(userRepository.findByEmailIgnoreCase("admin@blanketrun.org")).thenReturn(Optional.of(admin));
        when(stockRepository.findCollectionPointIdById(stockId)).thenReturn(Optional.of(cp.getId()));
        when(collectionPointRepository.findByIdForUpdate(cp.getId())).thenReturn(Optional.of(cp));
        when(stockRepository.findByIdForUpdate(stockId)).thenReturn(Optional.of(damaged));

        assertThatThrownBy(() -> inventoryService.markDamaged(stockId, new MarkDamagedRequest(1, "torn"), "admin@blanketrun.org"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("DAMAGED");
    }

    @Test
    void markDamagedShouldRejectQuantityExceedingAvailable() {
        UUID stockId = UUID.randomUUID();
        InventoryStock good = new InventoryStock();
        good.setId(stockId);
        good.setCollectionPoint(cp);
        good.setCategory(blanket);
        good.setCondition(ItemCondition.GOOD);
        good.setTotalQuantity(10);
        good.setReservedQuantity(7);
        good.setAvailableQuantity(3);

        when(userRepository.findByEmailIgnoreCase("admin@blanketrun.org")).thenReturn(Optional.of(admin));
        when(stockRepository.findCollectionPointIdById(stockId)).thenReturn(Optional.of(cp.getId()));
        when(collectionPointRepository.findByIdForUpdate(cp.getId())).thenReturn(Optional.of(cp));
        when(stockRepository.findByIdForUpdate(stockId)).thenReturn(Optional.of(good));

        assertThatThrownBy(() -> inventoryService.markDamaged(stockId, new MarkDamagedRequest(4, "water"), "admin@blanketrun.org"))
                .isInstanceOf(BadRequestException.class)
                .hasMessageContaining("available");
    }

    @Test
    void markDamagedShouldMoveStockAndRecordTwoAuditEvents() {
        UUID stockId = UUID.randomUUID();
        InventoryStock good = new InventoryStock();
        good.setId(stockId);
        good.setCollectionPoint(cp);
        good.setCategory(blanket);
        good.setCondition(ItemCondition.GOOD);
        good.setTotalQuantity(10);
        good.setReservedQuantity(0);
        good.setAvailableQuantity(10);

        InventoryStock damagedBucket = new InventoryStock();
        damagedBucket.setId(UUID.randomUUID());
        damagedBucket.setCollectionPoint(cp);
        damagedBucket.setCategory(blanket);
        damagedBucket.setCondition(ItemCondition.DAMAGED);
        damagedBucket.setTotalQuantity(0);
        damagedBucket.setReservedQuantity(0);
        damagedBucket.setAvailableQuantity(0);

        when(userRepository.findByEmailIgnoreCase("admin@blanketrun.org")).thenReturn(Optional.of(admin));
        when(stockRepository.findCollectionPointIdById(stockId)).thenReturn(Optional.of(cp.getId()));
        when(collectionPointRepository.findByIdForUpdate(cp.getId())).thenReturn(Optional.of(cp));
        when(stockRepository.findByIdForUpdate(stockId)).thenReturn(Optional.of(good));
        when(stockRepository.findForUpdate(cp.getId(), blanket.getId(), ItemCondition.DAMAGED))
                .thenReturn(Optional.of(damagedBucket));
        when(stockRepository.save(any(InventoryStock.class))).thenAnswer(inv -> inv.getArgument(0));

        inventoryService.markDamaged(stockId, new MarkDamagedRequest(3, "water damage"), "admin@blanketrun.org");

        verify(eventRepository, times(2)).save(any(InventoryEvent.class));
    }
}
