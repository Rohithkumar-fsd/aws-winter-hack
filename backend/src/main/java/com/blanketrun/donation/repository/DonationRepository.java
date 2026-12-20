package com.blanketrun.donation.repository;

import com.blanketrun.donation.entity.Donation;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DonationRepository extends JpaRepository<Donation, UUID> {
    Page<Donation> findByCollectionPointId(UUID collectionPointId, Pageable pageable);

    Page<Donation> findByCollectionPointManagerId(UUID managerId, Pageable pageable);

    Optional<Donation> findByRecordedByIdAndIdempotencyKey(UUID recordedById, String idempotencyKey);
}
