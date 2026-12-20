package com.blanketrun.inventory.service;

import com.blanketrun.collection.entity.CollectionPoint;
import com.blanketrun.collection.repository.CollectionPointRepository;
import com.blanketrun.common.dto.PageResponse;
import com.blanketrun.common.exception.BadRequestException;
import com.blanketrun.common.exception.ResourceNotFoundException;
import com.blanketrun.inventory.dto.InventoryEventResponse;
import com.blanketrun.inventory.dto.InventoryStockResponse;
import com.blanketrun.inventory.dto.MarkDamagedRequest;
import com.blanketrun.inventory.entity.InventoryEvent;
import com.blanketrun.inventory.entity.InventoryEventType;
import com.blanketrun.inventory.entity.InventoryStock;
import com.blanketrun.inventory.entity.ItemCategory;
import com.blanketrun.inventory.entity.ItemCondition;
import com.blanketrun.inventory.mapper.InventoryMapper;
import com.blanketrun.inventory.repository.InventoryEventRepository;
import com.blanketrun.inventory.repository.InventoryStockRepository;
import com.blanketrun.user.entity.Role;
import com.blanketrun.user.entity.User;
import com.blanketrun.user.repository.UserRepository;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class InventoryServiceImpl implements InventoryService {

    private final InventoryStockRepository stockRepository;
    private final InventoryEventRepository eventRepository;
    private final CollectionPointRepository collectionPointRepository;
    private final UserRepository userRepository;
    private final InventoryMapper mapper;

    public InventoryServiceImpl(
            InventoryStockRepository stockRepository,
            InventoryEventRepository eventRepository,
            CollectionPointRepository collectionPointRepository,
            UserRepository userRepository,
            InventoryMapper mapper
    ) {
        this.stockRepository = stockRepository;
        this.eventRepository = eventRepository;
        this.collectionPointRepository = collectionPointRepository;
        this.userRepository = userRepository;
        this.mapper = mapper;
    }

    @Override
    @Transactional
    public void recordDonationStock(
            CollectionPoint collectionPoint,
            ItemCategory category,
            ItemCondition condition,
            int quantity,
            UUID donationId,
            User performedBy,
            String notes
    ) {
        if (quantity <= 0) {
            throw new BadRequestException("Quantity must be positive");
        }

        InventoryStock stock = getOrCreateForUpdate(collectionPoint, category, condition);
        stock.setTotalQuantity(stock.getTotalQuantity() + quantity);
        stock.setAvailableQuantity(stock.getTotalQuantity() - stock.getReservedQuantity());
        InventoryStock saved = stockRepository.save(stock);

        appendEvent(
                saved,
                InventoryEventType.DONATION_RECEIVED,
                quantity,
                "DONATION",
                donationId,
                performedBy,
                notes
        );
    }

    @Override
    @Transactional
    public InventoryStockResponse markDamaged(UUID stockId, MarkDamagedRequest request, String actorEmail) {
        User actor = userRepository.findByEmailIgnoreCase(actorEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        // Canonical lock order step 1: lock CollectionPoint before any InventoryStock rows
        UUID cpId = stockRepository.findCollectionPointIdById(stockId)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory stock not found"));
        collectionPointRepository.findByIdForUpdate(cpId);

        InventoryStock source = stockRepository.findByIdForUpdate(stockId)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory stock not found"));

        verifyManagerAccess(actor, source.getCollectionPoint());

        if (source.getCondition() == ItemCondition.DAMAGED) {
            throw new BadRequestException("Stock is already marked as DAMAGED");
        }
        if (request.quantity() > source.getAvailableQuantity()) {
            throw new BadRequestException("Cannot mark more items damaged than available quantity");
        }

        source.setTotalQuantity(source.getTotalQuantity() - request.quantity());
        source.setAvailableQuantity(source.getTotalQuantity() - source.getReservedQuantity());
        InventoryStock savedSource = stockRepository.save(source);

        appendEvent(
                savedSource,
                InventoryEventType.MARKED_DAMAGED,
                -request.quantity(),
                "MANUAL",
                null,
                actor,
                request.notes()
        );

        InventoryStock damagedBucket = getOrCreateForUpdate(
                source.getCollectionPoint(),
                source.getCategory(),
                ItemCondition.DAMAGED
        );
        damagedBucket.setTotalQuantity(damagedBucket.getTotalQuantity() + request.quantity());
        damagedBucket.setAvailableQuantity(damagedBucket.getTotalQuantity() - damagedBucket.getReservedQuantity());
        InventoryStock savedDamaged = stockRepository.save(damagedBucket);

        appendEvent(
                savedDamaged,
                InventoryEventType.MARKED_DAMAGED,
                request.quantity(),
                "MANUAL",
                savedSource.getId(),
                actor,
                request.notes()
        );

        return mapper.toStockResponse(savedSource);
    }

    @Override
    @Transactional
    public InventoryStock reserveStock(UUID stockId, int quantity, UUID allocationId, User actor) {
        if (quantity <= 0) {
            throw new BadRequestException("Quantity must be positive");
        }

        InventoryStock stock = stockRepository.findByIdForUpdate(stockId)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory stock not found"));

        if (stock.getCondition() == ItemCondition.DAMAGED) {
            throw new BadRequestException("Damaged items cannot be allocated");
        }
        if (quantity > stock.getAvailableQuantity()) {
            throw new BadRequestException("Insufficient available inventory for allocation");
        }

        stock.setReservedQuantity(stock.getReservedQuantity() + quantity);
        stock.setAvailableQuantity(stock.getTotalQuantity() - stock.getReservedQuantity());
        InventoryStock saved = stockRepository.save(stock);

        appendEvent(
                saved,
                InventoryEventType.RESERVED,
                -quantity,
                "ALLOCATION",
                allocationId,
                actor,
                "Stock reserved for shelter allocation"
        );
        return saved;
    }

    @Override
    @Transactional
    public InventoryStock releaseStock(UUID stockId, int quantity, UUID allocationId, User actor) {
        if (quantity <= 0) {
            throw new BadRequestException("Quantity must be positive");
        }

        InventoryStock stock = stockRepository.findByIdForUpdate(stockId)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory stock not found"));

        if (quantity > stock.getReservedQuantity()) {
            throw new BadRequestException("Cannot release more stock than currently reserved");
        }

        stock.setReservedQuantity(stock.getReservedQuantity() - quantity);
        stock.setAvailableQuantity(stock.getTotalQuantity() - stock.getReservedQuantity());
        InventoryStock saved = stockRepository.save(stock);

        appendEvent(
                saved,
                InventoryEventType.RELEASED,
                quantity,
                "ALLOCATION",
                allocationId,
                actor,
                "Reserved stock released due to allocation cancellation"
        );
        return saved;
    }

    @Override
    @Transactional
    public InventoryStock dispatchStock(UUID stockId, int quantity, UUID allocationId, User actor) {
        if (quantity <= 0) {
            throw new BadRequestException("Quantity must be positive");
        }

        InventoryStock stock = stockRepository.findByIdForUpdate(stockId)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory stock not found"));

        if (quantity > stock.getReservedQuantity() || quantity > stock.getTotalQuantity()) {
            throw new BadRequestException("Insufficient reserved inventory for dispatch");
        }

        stock.setTotalQuantity(stock.getTotalQuantity() - quantity);
        stock.setReservedQuantity(stock.getReservedQuantity() - quantity);
        stock.setAvailableQuantity(stock.getTotalQuantity() - stock.getReservedQuantity());
        InventoryStock saved = stockRepository.save(stock);

        appendEvent(
                saved,
                InventoryEventType.DISPATCHED,
                -quantity,
                "ALLOCATION",
                allocationId,
                actor,
                "Allocated stock picked up for delivery"
        );
        return saved;
    }

    @Override
    @Transactional
    public InventoryStock returnStock(UUID stockId, int quantity, UUID allocationId, User actor, String notes) {
        if (quantity <= 0) {
            throw new BadRequestException("Quantity must be positive");
        }

        InventoryStock stock = stockRepository.findByIdForUpdate(stockId)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory stock not found"));

        stock.setTotalQuantity(stock.getTotalQuantity() + quantity);
        stock.setAvailableQuantity(stock.getTotalQuantity() - stock.getReservedQuantity());
        InventoryStock saved = stockRepository.save(stock);

        appendEvent(
                saved,
                InventoryEventType.RETURNED,
                quantity,
                "ALLOCATION",
                allocationId,
                actor,
                notes != null && !notes.isBlank() ? notes.trim() : "Dispatched stock returned to collection point"
        );
        return saved;
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<InventoryStockResponse> search(
            UUID collectionPointId,
            UUID categoryId,
            ItemCondition condition,
            boolean allocatableOnly,
            Pageable pageable
    ) {
        return PageResponse.from(
                stockRepository.search(collectionPointId, categoryId, condition, allocatableOnly, pageable)
                        .map(mapper::toStockResponse)
        );
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<InventoryEventResponse> listEvents(UUID stockId, String actorEmail, Pageable pageable) {
        User actor = userRepository.findByEmailIgnoreCase(actorEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        InventoryStock stock = stockRepository.findById(stockId)
                .orElseThrow(() -> new ResourceNotFoundException("Inventory stock not found"));
        verifyManagerAccess(actor, stock.getCollectionPoint());
        return PageResponse.from(
                eventRepository.findByInventoryStockIdOrderByCreatedAtDesc(stockId, pageable)
                        .map(mapper::toEventResponse)
        );
    }

    private InventoryStock getOrCreateForUpdate(
            CollectionPoint collectionPoint,
            ItemCategory category,
            ItemCondition condition
    ) {
        // Canonical lock order step 1: always lock CollectionPoint BEFORE looking up/creating InventoryStock
        collectionPointRepository.findByIdForUpdate(collectionPoint.getId());
        return stockRepository.findForUpdate(collectionPoint.getId(), category.getId(), condition)
                .orElseGet(() -> {
                    InventoryStock created = new InventoryStock();
                    created.setCollectionPoint(collectionPoint);
                    created.setCategory(category);
                    created.setCondition(condition);
                    created.setTotalQuantity(0);
                    created.setReservedQuantity(0);
                    created.setAvailableQuantity(0);
                    return stockRepository.save(created);
                });
    }

    private void appendEvent(
            InventoryStock stock,
            InventoryEventType type,
            int delta,
            String referenceType,
            UUID referenceId,
            User actor,
            String notes
    ) {
        InventoryEvent event = new InventoryEvent();
        event.setInventoryStock(stock);
        event.setEventType(type);
        event.setQuantityDelta(delta);
        event.setResultingTotal(stock.getTotalQuantity());
        event.setResultingReserved(stock.getReservedQuantity());
        event.setResultingAvailable(stock.getAvailableQuantity());
        event.setReferenceType(referenceType);
        event.setReferenceId(referenceId);
        event.setPerformedBy(actor);
        event.setNotes(notes);
        eventRepository.save(event);
    }

    private void verifyManagerAccess(User actor, CollectionPoint cp) {
        if (actor.getRole() == Role.ADMIN) {
            return;
        }
        if (cp.getManager() == null || !cp.getManager().getId().equals(actor.getId())) {
            throw new AccessDeniedException("You are not assigned as manager of this collection point");
        }
    }
}
