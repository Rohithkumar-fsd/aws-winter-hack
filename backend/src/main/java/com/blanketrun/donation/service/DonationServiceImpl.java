package com.blanketrun.donation.service;

import com.blanketrun.collection.entity.CollectionPoint;
import com.blanketrun.collection.repository.CollectionPointRepository;
import com.blanketrun.common.dto.PageResponse;
import com.blanketrun.common.exception.BadRequestException;
import com.blanketrun.common.exception.ConflictException;
import com.blanketrun.common.exception.ResourceNotFoundException;
import com.blanketrun.donation.dto.CreateDonationRequest;
import com.blanketrun.donation.dto.DonationItemRequest;
import com.blanketrun.donation.dto.DonationResponse;
import com.blanketrun.donation.entity.Donation;
import com.blanketrun.donation.entity.DonationItem;
import com.blanketrun.donation.mapper.DonationMapper;
import com.blanketrun.donation.repository.DonationRepository;
import com.blanketrun.inventory.entity.ItemCategory;
import com.blanketrun.inventory.repository.ItemCategoryRepository;
import com.blanketrun.inventory.service.InventoryService;
import com.blanketrun.user.entity.Role;
import com.blanketrun.user.entity.User;
import com.blanketrun.user.repository.UserRepository;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DonationServiceImpl implements DonationService {

    private final DonationRepository donationRepository;
    private final CollectionPointRepository collectionPointRepository;
    private final ItemCategoryRepository itemCategoryRepository;
    private final UserRepository userRepository;
    private final InventoryService inventoryService;
    private final DonationMapper mapper;

    public DonationServiceImpl(
            DonationRepository donationRepository,
            CollectionPointRepository collectionPointRepository,
            ItemCategoryRepository itemCategoryRepository,
            UserRepository userRepository,
            InventoryService inventoryService,
            DonationMapper mapper
    ) {
        this.donationRepository = donationRepository;
        this.collectionPointRepository = collectionPointRepository;
        this.itemCategoryRepository = itemCategoryRepository;
        this.userRepository = userRepository;
        this.inventoryService = inventoryService;
        this.mapper = mapper;
    }

    @Override
    @Transactional
    public DonationResponse recordDonation(CreateDonationRequest request, String actorEmail) {
        return recordDonation(request, actorEmail, null);
    }

    @Override
    @Transactional
    public DonationResponse recordDonation(CreateDonationRequest request, String actorEmail, String idempotencyKey) {
        User actor = userRepository.findByEmailIgnoreCase(actorEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));

        String normalizedKey = normalizeIdempotencyKey(idempotencyKey);
        if (normalizedKey != null) {
            Optional<Donation> existing = donationRepository.findByRecordedByIdAndIdempotencyKey(actor.getId(), normalizedKey);
            if (existing.isPresent()) {
                Donation prev = existing.get();
                if (!prev.getCollectionPoint().getId().equals(request.collectionPointId())) {
                    throw new ConflictException("Idempotency-Key was already used for a different collection point");
                }
                return mapper.toResponse(prev);
            }
        }

        // Canonical lock order step 1: lock CollectionPoint before any InventoryStock rows
        CollectionPoint cp = collectionPointRepository.findByIdForUpdate(request.collectionPointId())
                .orElseThrow(() -> new ResourceNotFoundException("Collection point not found"));

        if (!cp.isActive()) {
            throw new BadRequestException("Cannot record donations at an inactive collection point");
        }
        if (actor.getRole() != Role.ADMIN && (cp.getManager() == null || !cp.getManager().getId().equals(actor.getId()))) {
            throw new AccessDeniedException("You are not assigned as manager of this collection point");
        }

        Donation donation = new Donation();
        donation.setCollectionPoint(cp);
        donation.setRecordedBy(actor);
        donation.setDonorName(request.donorName() != null ? request.donorName().trim() : null);
        donation.setDonorPhone(request.donorPhone() != null ? request.donorPhone().trim() : null);
        donation.setNotes(request.notes() != null ? request.notes().trim() : null);
        donation.setReceivedAt(request.receivedAt() != null ? request.receivedAt() : Instant.now());
        donation.setIdempotencyKey(normalizedKey);

        for (DonationItemRequest itemReq : request.items()) {
            ItemCategory category = itemCategoryRepository.findById(itemReq.categoryId())
                    .orElseThrow(() -> new ResourceNotFoundException("Item category not found"));
            if (!category.isActive()) {
                throw new BadRequestException("Item category is inactive: " + category.getCode());
            }

            DonationItem item = new DonationItem();
            item.setCategory(category);
            item.setItemName(itemReq.itemName().trim());
            item.setSize(itemReq.size() != null ? itemReq.size().trim() : null);
            item.setCondition(itemReq.condition());
            item.setQuantity(itemReq.quantity());
            item.setPhotoUrl(itemReq.photoUrl() != null ? itemReq.photoUrl().trim() : null);
            donation.addItem(item);
        }

        Donation saved = donationRepository.save(donation);

        // Process items in deterministic (categoryId, condition) order to avoid multi-item stock deadlocks
        List<DonationItem> orderedItems = saved.getItems().stream()
                .sorted(Comparator
                        .comparing((DonationItem i) -> i.getCategory().getId())
                        .thenComparing(DonationItem::getCondition))
                .toList();

        for (DonationItem item : orderedItems) {
            inventoryService.recordDonationStock(
                    cp,
                    item.getCategory(),
                    item.getCondition(),
                    item.getQuantity(),
                    saved.getId(),
                    actor,
                    "Donation received: " + item.getItemName()
            );
        }

        return mapper.toResponse(saved);
    }

    private static String normalizeIdempotencyKey(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.length() > 128) {
            throw new BadRequestException("Idempotency-Key must be at most 128 characters");
        }
        return trimmed;
    }

    @Override
    @Transactional(readOnly = true)
    public DonationResponse getById(UUID id, String actorEmail) {
        User actor = userRepository.findByEmailIgnoreCase(actorEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        Donation donation = donationRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Donation not found"));
        if (actor.getRole() != Role.ADMIN
                && (donation.getCollectionPoint().getManager() == null
                || !donation.getCollectionPoint().getManager().getId().equals(actor.getId()))) {
            throw new AccessDeniedException("You are not assigned as manager of this collection point");
        }
        return mapper.toResponse(donation);
    }

    @Override
    @Transactional(readOnly = true)
    public PageResponse<DonationResponse> list(UUID collectionPointId, String actorEmail, Pageable pageable) {
        User actor = userRepository.findByEmailIgnoreCase(actorEmail)
                .orElseThrow(() -> new ResourceNotFoundException("User not found"));
        Page<Donation> page;
        if (actor.getRole() == Role.ADMIN) {
            page = (collectionPointId != null)
                    ? donationRepository.findByCollectionPointId(collectionPointId, pageable)
                    : donationRepository.findAll(pageable);
        } else if (collectionPointId != null) {
            CollectionPoint cp = collectionPointRepository.findById(collectionPointId)
                    .orElseThrow(() -> new ResourceNotFoundException("Collection point not found"));
            if (cp.getManager() == null || !cp.getManager().getId().equals(actor.getId())) {
                throw new AccessDeniedException("You are not assigned as manager of this collection point");
            }
            page = donationRepository.findByCollectionPointId(collectionPointId, pageable);
        } else {
            page = donationRepository.findByCollectionPointManagerId(actor.getId(), pageable);
        }
        return PageResponse.from(page.map(mapper::toResponse));
    }
}
