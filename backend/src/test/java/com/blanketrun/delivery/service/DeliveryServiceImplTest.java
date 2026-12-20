package com.blanketrun.delivery.service;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.blanketrun.allocation.repository.AllocationRepository;
import com.blanketrun.common.exception.ConflictException;
import com.blanketrun.delivery.mapper.DeliveryMapper;
import com.blanketrun.delivery.repository.DeliveryTaskRepository;
import com.blanketrun.inventory.repository.InventoryStockRepository;
import com.blanketrun.inventory.service.InventoryService;
import com.blanketrun.matching.repository.MatchingRepository;
import com.blanketrun.notification.service.NotificationService;
import com.blanketrun.request.repository.ShelterRequestRepository;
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
import org.springframework.security.access.AccessDeniedException;

@ExtendWith(MockitoExtension.class)
class DeliveryServiceImplTest {

    @Mock
    private DeliveryTaskRepository deliveryTaskRepository;
    @Mock
    private AllocationRepository allocationRepository;
    @Mock
    private ShelterRequestRepository requestRepository;
    @Mock
    private InventoryStockRepository stockRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private InventoryService inventoryService;
    @Mock
    private MatchingRepository matchingRepository;
    @Mock
    private NotificationService notificationService;

    private DeliveryServiceImpl deliveryService;

    @BeforeEach
    void setUp() {
        deliveryService = new DeliveryServiceImpl(
                deliveryTaskRepository,
                allocationRepository,
                requestRepository,
                stockRepository,
                userRepository,
                inventoryService,
                matchingRepository,
                notificationService,
                new DeliveryMapper(),
                120L
        );
    }

    @Test
    void claimTaskShouldThrowConflictWhenAlreadyClaimed() {
        UUID taskId = UUID.randomUUID();
        User volunteer = new User();
        volunteer.setId(UUID.randomUUID());
        volunteer.setEmail("vol@blanketrun.org");
        volunteer.setRole(Role.DELIVERY_VOLUNTEER);

        when(userRepository.findByEmailIgnoreCase("vol@blanketrun.org")).thenReturn(Optional.of(volunteer));
        when(deliveryTaskRepository.claimAtomically(eq(taskId), eq(volunteer), any(), any())).thenReturn(0);
        when(deliveryTaskRepository.existsById(taskId)).thenReturn(true);

        assertThatThrownBy(() -> deliveryService.claimTask(taskId, "vol@blanketrun.org"))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("claimed");
    }

    @Test
    void claimTaskShouldRejectNonVolunteer() {
        UUID taskId = UUID.randomUUID();
        User shelterMgr = new User();
        shelterMgr.setId(UUID.randomUUID());
        shelterMgr.setEmail("sm@blanketrun.org");
        shelterMgr.setRole(Role.SHELTER_MANAGER);

        when(userRepository.findByEmailIgnoreCase("sm@blanketrun.org")).thenReturn(Optional.of(shelterMgr));

        assertThatThrownBy(() -> deliveryService.claimTask(taskId, "sm@blanketrun.org"))
                .isInstanceOf(AccessDeniedException.class);
    }
}
