package com.blanketrun.allocation.service;

import com.blanketrun.allocation.dto.AllocationResponse;
import com.blanketrun.allocation.dto.AutoAllocationResponse;
import com.blanketrun.allocation.dto.ManualAllocationRequest;
import com.blanketrun.allocation.entity.Allocation;
import com.blanketrun.allocation.entity.AllocationStatus;
import com.blanketrun.allocation.mapper.AllocationMapper;
import com.blanketrun.allocation.repository.AllocationRepository;
import com.blanketrun.common.dto.PageResponse;
import com.blanketrun.common.exception.BadRequestException;
import com.blanketrun.common.exception.ResourceNotFoundException;
import com.blanketrun.delivery.service.DeliveryService;
import com.blanketrun.inventory.entity.InventoryStock;
import com.blanketrun.inventory.entity.ItemCondition;
import com.blanketrun.inventory.repository.InventoryStockRepository;
import com.blanketrun.inventory.service.InventoryService;
import com.blanketrun.matching.repository.MatchingRepository;
import com.blanketrun.request.entity.RequestStatus;
import com.blanketrun.request.entity.ShelterRequest;
import com.blanketrun.request.repository.ShelterRequestRepository;
import com.blanketrun.user.entity.User;
import com.blanketrun.user.repository.UserRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AllocationServiceImpl implements AllocationService {

    private final AllocationRepository allocationRepository;
    private final ShelterRequestRepository requestRepository;
    private final InventoryStockRepository stockRepository;
    private final MatchingRepository matchingRepository;
    private final InventoryService inventoryService;
    private final DeliveryService deliveryService;
    private final UserRepository userRepository;
    private final AllocationMapper mapper;

    public AllocationServiceImpl(
            AllocationRepository allocationRepository,
            ShelterRequestRepository requestRepository,
            InventoryStockRepository stockRepository,
            MatchingRepository matchingRepository,
            InventoryService inventoryService,
            DeliveryService deliveryService,
            UserRepository userRepository,
            AllocationMapper mapper
    ) {
        this.allocationRepository = allocationRepository;
        this.requestRepository = requestRepository;
        this.stockRepository = stockRepository;
        this.matchingRepository = matchingRepository;
        this.inventoryService = inventoryService;
        this.deliveryService = deliveryService;
        this.userRepository = userRepository;
        this.mapper = mapper;
    }

    @Override
    @Transactional
    public AutoAllocationResponse autoAllocate(UUID shelterRequestId, double maxDistanceKm, String actorEmail) {
        if (maxDistanceKm <= 0) {
            throw new BadRequestException("maxDistanceKm must be positive");
        }

        User actor = userRepository.findByEmailIgnoreCase(actorEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        ShelterRequest request = lockAllocatableRequest(shelterRequestId);
        int remaining = request.getRemainingQuantity();

        List<MatchingRepository.CandidateRow> candidates = matchingRepository.findNearbyAllocatableStocks(
                request.getShelter().getId(),
                request.getCategory().getId(),
                maxDistanceKm
        );

        if (candidates.isEmpty()) {
            throw new BadRequestException("No allocatable inventory found within " + maxDistanceKm + " km");
        }

        // Acquire pessimistic locks in deterministic UUID order to prevent multi-hub deadlocks
        List<UUID> sortedStockIds = candidates.stream()
                .map(MatchingRepository.CandidateRow::inventoryStockId)
                .distinct()
                .sorted(Comparator.naturalOrder())
                .toList();

        Map<UUID, InventoryStock> lockedStocks = new HashMap<>();
        for (UUID stockId : sortedStockIds) {
            stockRepository.findByIdForUpdate(stockId).ifPresent(s -> lockedStocks.put(stockId, s));
        }

        List<AllocationResponse> created = new ArrayList<>();
        for (MatchingRepository.CandidateRow candidate : candidates) {
            if (remaining <= 0) {
                break;
            }
            InventoryStock lockedStock = lockedStocks.get(candidate.inventoryStockId());
            if (lockedStock == null || !lockedStock.isAllocatable()) {
                continue;
            }

            int take = Math.min(remaining, lockedStock.getAvailableQuantity());
            if (take <= 0) {
                continue;
            }

            Allocation saved = createAndReserve(request, lockedStock, take, candidate.distanceKm(), actor);
            created.add(mapper.toResponse(saved));
            remaining -= take;
        }

        if (created.isEmpty()) {
            throw new BadRequestException("No available inventory could be reserved for this request");
        }

        updateRequestStatus(request);
        requestRepository.save(request);

        return new AutoAllocationResponse(
                request.getId(),
                request.getRequestedQuantity(),
                request.getAllocatedQuantity(),
                request.getRemainingQuantity(),
                request.getStatus(),
                created
        );
    }

    @Override
    @Transactional
    public AllocationResponse manualAllocate(ManualAllocationRequest dto, String actorEmail) {
        User actor = userRepository.findByEmailIgnoreCase(actorEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        ShelterRequest request = lockAllocatableRequest(dto.shelterRequestId());
        if (dto.quantity() > request.getRemainingQuantity()) {
            throw new BadRequestException("Allocation quantity exceeds remaining requested quantity");
        }

        InventoryStock stock = stockRepository.findByIdForUpdate(dto.inventoryStockId())
                .orElseThrow(() -> new ResourceNotFoundException("Inventory stock not found"));

        if (!stock.getCollectionPoint().isActive()) {
            throw new BadRequestException("Collection point is inactive");
        }
        if (!stock.getCategory().getId().equals(request.getCategory().getId())) {
            throw new BadRequestException("Inventory category does not match shelter request category");
        }
        if (stock.getCondition() == ItemCondition.DAMAGED) {
            throw new BadRequestException("Damaged items cannot be allocated");
        }

        double distanceKm = matchingRepository.computeDistanceKm(
                stock.getCollectionPoint().getId(),
                request.getShelter().getId()
        );

        Allocation saved = createAndReserve(request, stock, dto.quantity(), distanceKm, actor);
        updateRequestStatus(request);
        requestRepository.save(request);

        return mapper.toResponse(saved);
    }

    @Override
    @Transactional
    public AllocationResponse cancelAllocation(UUID allocationId, String actorEmail) {
        User actor = userRepository.findByEmailIgnoreCase(actorEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        // Canonical lock order: ShelterRequest (2) -> InventoryStock (3) -> Allocation (4) -> DeliveryTask (5)
        AllocationRepository.LockKeys keys = allocationRepository.findLockKeysById(allocationId)
                .orElseThrow(() -> new ResourceNotFoundException("Allocation not found"));

        ShelterRequest request = requestRepository.findByIdForUpdate(keys.shelterRequestId())
                .orElseThrow(() -> new ResourceNotFoundException("Shelter request not found"));
        stockRepository.findByIdForUpdate(keys.inventoryStockId())
                .orElseThrow(() -> new ResourceNotFoundException("Inventory stock not found"));
        Allocation allocation = allocationRepository.findByIdForUpdate(allocationId)
                .orElseThrow(() -> new ResourceNotFoundException("Allocation not found"));

        if (allocation.getStatus() != AllocationStatus.RESERVED) {
            throw new BadRequestException("Only RESERVED allocations can be cancelled");
        }

        inventoryService.releaseStock(
                keys.inventoryStockId(),
                allocation.getAllocatedQuantity(),
                allocation.getId(),
                actor
        );
        deliveryService.cancelForAllocation(allocation.getId());

        allocation.setStatus(AllocationStatus.CANCELLED);
        Allocation saved = allocationRepository.save(allocation);

        request.setAllocatedQuantity(Math.max(0, request.getAllocatedQuantity() - allocation.getAllocatedQuantity()));
        updateRequestStatus(request);
        requestRepository.save(request);

        return mapper.toResponse(saved);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<AllocationResponse> list(
            UUID shelterRequestId,
            UUID collectionPointId,
            AllocationStatus status,
            Pageable pageable
    ) {
        return PageResponse.from(
                allocationRepository.search(shelterRequestId, collectionPointId, status, pageable)
                        .map(mapper::toResponse)
        );
    }

    private ShelterRequest lockAllocatableRequest(UUID requestId) {
        ShelterRequest request = requestRepository.findByIdForUpdate(requestId)
                .orElseThrow(() -> new ResourceNotFoundException("Shelter request not found"));

        if (request.getStatus() != RequestStatus.OPEN && request.getStatus() != RequestStatus.PARTIALLY_ALLOCATED) {
            throw new BadRequestException("Request is not open for allocation (status: " + request.getStatus() + ")");
        }
        if (request.getRemainingQuantity() <= 0) {
            throw new BadRequestException("Request is already fully allocated");
        }
        return request;
    }

    private Allocation createAndReserve(
            ShelterRequest request,
            InventoryStock stock,
            int quantity,
            double distanceKm,
            User actor
    ) {
        Allocation allocation = new Allocation();
        allocation.setShelterRequest(request);
        allocation.setCollectionPoint(stock.getCollectionPoint());
        allocation.setInventoryStock(stock);
        allocation.setAllocatedQuantity(quantity);
        allocation.setDistanceKm(distanceKm);
        allocation.setStatus(AllocationStatus.RESERVED);
        allocation.setAllocatedBy(actor);

        Allocation saved = allocationRepository.save(allocation);
        inventoryService.reserveStock(stock.getId(), quantity, saved.getId(), actor);
        deliveryService.createForAllocation(saved);
        request.setAllocatedQuantity(request.getAllocatedQuantity() + quantity);
        return saved;
    }

    private void updateRequestStatus(ShelterRequest request) {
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
}
