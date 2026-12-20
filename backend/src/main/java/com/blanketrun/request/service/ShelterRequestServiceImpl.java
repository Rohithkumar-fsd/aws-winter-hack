package com.blanketrun.request.service;

import com.blanketrun.allocation.entity.Allocation;
import com.blanketrun.allocation.entity.AllocationStatus;
import com.blanketrun.allocation.repository.AllocationRepository;
import com.blanketrun.common.dto.PageResponse;
import com.blanketrun.common.exception.BadRequestException;
import com.blanketrun.common.exception.ResourceNotFoundException;
import com.blanketrun.delivery.entity.DeliveryStatus;
import com.blanketrun.delivery.entity.DeliveryTask;
import com.blanketrun.delivery.repository.DeliveryTaskRepository;
import com.blanketrun.inventory.entity.ItemCategory;
import com.blanketrun.inventory.repository.InventoryStockRepository;
import com.blanketrun.inventory.repository.ItemCategoryRepository;
import com.blanketrun.inventory.service.InventoryService;
import com.blanketrun.notification.service.NotificationService;
import com.blanketrun.request.dto.CreateShelterRequestDto;
import com.blanketrun.request.dto.ShelterRequestResponse;
import com.blanketrun.request.dto.UpdateShelterRequestDto;
import com.blanketrun.request.entity.RequestPriority;
import com.blanketrun.request.entity.RequestStatus;
import com.blanketrun.request.entity.ShelterRequest;
import com.blanketrun.request.mapper.ShelterRequestMapper;
import com.blanketrun.request.repository.ShelterRequestRepository;
import com.blanketrun.shelter.entity.Shelter;
import com.blanketrun.shelter.repository.ShelterRepository;
import com.blanketrun.user.entity.Role;
import com.blanketrun.user.entity.User;
import com.blanketrun.user.repository.UserRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ShelterRequestServiceImpl implements ShelterRequestService {

    private final ShelterRequestRepository requestRepository;
    private final ShelterRepository shelterRepository;
    private final ItemCategoryRepository categoryRepository;
    private final AllocationRepository allocationRepository;
    private final DeliveryTaskRepository deliveryTaskRepository;
    private final InventoryStockRepository stockRepository;
    private final InventoryService inventoryService;
    private final NotificationService notificationService;
    private final UserRepository userRepository;
    private final ShelterRequestMapper mapper;

    public ShelterRequestServiceImpl(
            ShelterRequestRepository requestRepository,
            ShelterRepository shelterRepository,
            ItemCategoryRepository categoryRepository,
            AllocationRepository allocationRepository,
            DeliveryTaskRepository deliveryTaskRepository,
            InventoryStockRepository stockRepository,
            InventoryService inventoryService,
            NotificationService notificationService,
            UserRepository userRepository,
            ShelterRequestMapper mapper
    ) {
        this.requestRepository = requestRepository;
        this.shelterRepository = shelterRepository;
        this.categoryRepository = categoryRepository;
        this.allocationRepository = allocationRepository;
        this.deliveryTaskRepository = deliveryTaskRepository;
        this.stockRepository = stockRepository;
        this.inventoryService = inventoryService;
        this.notificationService = notificationService;
        this.userRepository = userRepository;
        this.mapper = mapper;
    }

    @Override
    @Transactional
    public ShelterRequestResponse create(CreateShelterRequestDto dto, String actorEmail) {
        User actor = userRepository.findByEmailIgnoreCase(actorEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        Shelter shelter = shelterRepository.findById(dto.shelterId())
                .orElseThrow(() -> new ResourceNotFoundException("Shelter not found"));

        if (!shelter.isActive()) {
            throw new BadRequestException("Cannot submit requests for an inactive shelter");
        }
        verifyShelterAccess(actor, shelter);

        ItemCategory category = categoryRepository.findById(dto.categoryId())
                .orElseThrow(() -> new ResourceNotFoundException("Item category not found"));
        if (!category.isActive()) {
            throw new BadRequestException("Item category is inactive: " + category.getCode());
        }

        ShelterRequest entity = new ShelterRequest();
        entity.setShelter(shelter);
        entity.setRequestedBy(actor);
        entity.setCategory(category);
        entity.setRequestedQuantity(dto.requestedQuantity());
        entity.setAllocatedQuantity(0);
        entity.setPriority(dto.priority());
        entity.setStatus(RequestStatus.OPEN);
        entity.setNeededBy(dto.neededBy());
        entity.setNotes(dto.notes() != null ? dto.notes().trim() : null);

        return mapper.toResponse(requestRepository.save(entity));
    }

    @Override
    @Transactional(readOnly = true)
    public ShelterRequestResponse getById(UUID id) {
        ShelterRequest request = requestRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Shelter request not found"));
        return mapper.toResponse(request);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<ShelterRequestResponse> list(
            UUID shelterId,
            RequestStatus status,
            RequestPriority priority,
            Pageable pageable
    ) {
        return PageResponse.from(
                requestRepository.search(shelterId, status, priority, pageable).map(mapper::toResponse)
        );
    }

    @Override
    @Transactional
    public ShelterRequestResponse cancel(UUID id, String actorEmail) {
        User actor = userRepository.findByEmailIgnoreCase(actorEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        ShelterRequest request = requestRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Shelter request not found"));

        verifyShelterAccess(actor, request.getShelter());

        if (request.getStatus() == RequestStatus.CANCELLED || request.getStatus() == RequestStatus.FULFILLED) {
            throw new BadRequestException("Request is already " + request.getStatus());
        }
        if (request.getAllocatedQuantity() > 0) {
            throw new BadRequestException("Cannot cancel request with active allocations; cancel allocations first");
        }

        request.setStatus(RequestStatus.CANCELLED);
        return mapper.toResponse(requestRepository.save(request));
    }

    @Override
    @Transactional
    public ShelterRequestResponse update(UUID id, UpdateShelterRequestDto dto, String actorEmail) {
        User actor = userRepository.findByEmailIgnoreCase(actorEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        ShelterRequest request = requestRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Shelter request not found"));

        verifyShelterAccess(actor, request.getShelter());

        if (request.getStatus() == RequestStatus.CANCELLED || request.getStatus() == RequestStatus.FULFILLED) {
            throw new BadRequestException("Cannot update a " + request.getStatus() + " shelter request");
        }

        if (dto.priority() != null) {
            request.setPriority(dto.priority());
        }
        if (dto.neededBy() != null) {
            request.setNeededBy(dto.neededBy());
        }
        if (dto.notes() != null) {
            request.setNotes(dto.notes().trim());
        }

        if (dto.requestedQuantity() != null && dto.requestedQuantity() != request.getRequestedQuantity()) {
            int newQty = dto.requestedQuantity();
            if (newQty < request.getAllocatedQuantity()) {
                int excess = request.getAllocatedQuantity() - newQty;
                trimPrePickupAllocations(request, excess, newQty, actor);
            }
            request.setRequestedQuantity(newQty);
            recalculateStatus(request);
        }

        return mapper.toResponse(requestRepository.save(request));
    }

    private void trimPrePickupAllocations(ShelterRequest request, int excess, int newTargetQty, User actor) {
        // Canonical lock order: ShelterRequest (2) [already locked] -> InventoryStock (3, UUID ASC) -> Allocation (4) -> DeliveryTask (5)
        List<UUID> stockIds = allocationRepository.findStockIdsByShelterRequestIdAndStatus(
                request.getId(),
                AllocationStatus.RESERVED
        );
        for (UUID stockId : stockIds) {
            stockRepository.findByIdForUpdate(stockId);
        }

        List<Allocation> reserved = allocationRepository.findByShelterRequestIdAndStatusForUpdate(
                request.getId(),
                AllocationStatus.RESERVED
        );

        record CancellableEntry(Allocation allocation, DeliveryTask task) {}
        List<CancellableEntry> cancellable = new ArrayList<>();
        int cancellableTotal = 0;

        for (Allocation alloc : reserved) {
            DeliveryTask task = deliveryTaskRepository.findByAllocationIdForUpdate(alloc.getId()).orElse(null);
            if (task == null || task.getStatus() == DeliveryStatus.AVAILABLE || task.getStatus() == DeliveryStatus.CLAIMED) {
                cancellable.add(new CancellableEntry(alloc, task));
                cancellableTotal += alloc.getAllocatedQuantity();
            }
        }

        int nonCancellableQty = request.getAllocatedQuantity() - cancellableTotal;
        if (newTargetQty < nonCancellableQty) {
            throw new BadRequestException(
                    "Cannot reduce quantity below already dispatched/delivered quantity (" + nonCancellableQty
                            + "). Reroute or return the in-transit delivery first."
            );
        }

        // Prefer trimming AVAILABLE tasks before CLAIMED ones to minimize volunteer disruption
        cancellable.sort(Comparator
                .comparingInt((CancellableEntry e) ->
                        e.task() != null && e.task().getStatus() == DeliveryStatus.CLAIMED ? 1 : 0)
                .thenComparing(e -> e.allocation().getId()));

        int remaining = excess;
        for (CancellableEntry entry : cancellable) {
            if (remaining <= 0) {
                break;
            }
            Allocation alloc = entry.allocation();
            DeliveryTask task = entry.task();
            int allocQty = alloc.getAllocatedQuantity();
            int reduceBy = Math.min(remaining, allocQty);

            inventoryService.releaseStock(
                    alloc.getInventoryStock().getId(),
                    reduceBy,
                    alloc.getId(),
                    actor
            );

            if (reduceBy == allocQty) {
                alloc.setStatus(AllocationStatus.CANCELLED);
                allocationRepository.save(alloc);
                if (task != null) {
                    task.setStatus(DeliveryStatus.CANCELLED);
                    task.setClaimExpiresAt(null);
                    task.setConfirmationNotes("Cancelled automatically after shelter reduced request quantity");
                    deliveryTaskRepository.save(task);
                    notificationService.notifyUser(
                            task.getVolunteer(),
                            "DELIVERY_CANCELLED",
                            "Delivery Cancelled",
                            "Delivery #" + task.getId() + " for " + request.getShelter().getName()
                                    + " was cancelled because the shelter reduced its request.",
                            "DELIVERY_TASK",
                            task.getId()
                    );
                }
            } else {
                alloc.setAllocatedQuantity(allocQty - reduceBy);
                allocationRepository.save(alloc);
                if (task != null) {
                    notificationService.notifyUser(
                            task.getVolunteer(),
                            "DELIVERY_QUANTITY_UPDATED",
                            "Delivery Quantity Updated",
                            "Quantity for delivery #" + task.getId() + " to " + request.getShelter().getName()
                                    + " changed from " + allocQty + " to " + alloc.getAllocatedQuantity() + ".",
                            "DELIVERY_TASK",
                            task.getId()
                    );
                }
            }

            remaining -= reduceBy;
        }

        request.setAllocatedQuantity(newTargetQty);
    }

    private void recalculateStatus(ShelterRequest request) {
        boolean hasDispatched = allocationRepository.existsByShelterRequestIdAndStatus(
                request.getId(), AllocationStatus.DISPATCHED);
        boolean hasPending = allocationRepository.existsByShelterRequestIdAndStatusNotIn(
                request.getId(), List.of(AllocationStatus.DELIVERED, AllocationStatus.CANCELLED));

        if (!hasPending && request.getAllocatedQuantity() >= request.getRequestedQuantity()
                && request.getAllocatedQuantity() > 0) {
            request.setStatus(RequestStatus.FULFILLED);
        } else if (hasDispatched) {
            request.setStatus(RequestStatus.IN_DELIVERY);
        } else if (request.getAllocatedQuantity() <= 0) {
            request.setStatus(RequestStatus.OPEN);
        } else if (request.getAllocatedQuantity() < request.getRequestedQuantity()) {
            request.setStatus(RequestStatus.PARTIALLY_ALLOCATED);
        } else {
            request.setStatus(RequestStatus.FULLY_ALLOCATED);
        }
    }

    private void verifyShelterAccess(User actor, Shelter shelter) {
        if (actor.getRole() == Role.ADMIN) {
            return;
        }
        if (shelter.getManager() == null || !shelter.getManager().getId().equals(actor.getId())) {
            throw new AccessDeniedException("You are not assigned as manager of this shelter");
        }
    }
}
