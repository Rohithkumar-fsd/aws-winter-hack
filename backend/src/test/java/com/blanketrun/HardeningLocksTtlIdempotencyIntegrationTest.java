package com.blanketrun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.blanketrun.allocation.service.AllocationService;
import com.blanketrun.auth.dto.LoginRequest;
import com.blanketrun.collection.dto.CreateCollectionPointRequest;
import com.blanketrun.collection.service.CollectionPointService;
import com.blanketrun.common.exception.ConflictException;
import com.blanketrun.delivery.dto.DeliveryTaskResponse;
import com.blanketrun.delivery.entity.DeliveryStatus;
import com.blanketrun.delivery.entity.DeliveryTask;
import com.blanketrun.delivery.repository.DeliveryTaskRepository;
import com.blanketrun.delivery.service.DeliveryService;
import com.blanketrun.donation.dto.CreateDonationRequest;
import com.blanketrun.donation.dto.DonationItemRequest;
import com.blanketrun.donation.dto.DonationResponse;
import com.blanketrun.donation.service.DonationService;
import com.blanketrun.inventory.entity.ItemCondition;
import com.blanketrun.inventory.repository.InventoryStockRepository;
import com.blanketrun.notification.repository.NotificationRepository;
import com.blanketrun.request.dto.CreateShelterRequestDto;
import com.blanketrun.request.entity.RequestPriority;
import com.blanketrun.request.service.ShelterRequestService;
import com.blanketrun.shelter.dto.CreateShelterRequest;
import com.blanketrun.shelter.service.ShelterService;
import com.blanketrun.user.entity.Role;
import com.blanketrun.user.entity.User;
import com.blanketrun.user.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class HardeningLocksTtlIdempotencyIntegrationTest {

    private static final UUID BLANKET_CAT_ID = UUID.fromString("11111111-1111-1111-1111-111111111101");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private CollectionPointService collectionPointService;
    @Autowired
    private DonationService donationService;
    @Autowired
    private ShelterService shelterService;
    @Autowired
    private ShelterRequestService shelterRequestService;
    @Autowired
    private AllocationService allocationService;
    @Autowired
    private DeliveryService deliveryService;
    @Autowired
    private DeliveryTaskRepository deliveryTaskRepository;
    @Autowired
    private InventoryStockRepository stockRepository;
    @Autowired
    private NotificationRepository notificationRepository;

    @Test
    void expiredClaimShouldBeReleasedBackToAvailableAndNotifyActors() {
        String s = suffix();
        User admin = saveUser("ttl.admin." + s + "@blanketrun.org", Role.ADMIN);
        User cpMgr = saveUser("ttl.cpmgr." + s + "@blanketrun.org", Role.COLLECTION_MANAGER);
        User vol = saveUser("ttl.vol." + s + "@blanketrun.org", Role.DELIVERY_VOLUNTEER);

        var cp = collectionPointService.create(new CreateCollectionPointRequest(
                "TTL Hub " + s, "1 Main St", "TTLCity", "TC", "50001", 50.0010, 50.0010, cpMgr.getId(), 500));
        donationService.recordDonation(new CreateDonationRequest(
                cp.id(), "Donor", null, null, null,
                List.of(new DonationItemRequest(BLANKET_CAT_ID, "Blanket", null, ItemCondition.GOOD, 10, null))),
                admin.getEmail());

        var shelter = shelterService.create(new CreateShelterRequest(
                "TTL Shelter " + s, "2 Pine St", "TTLCity", "TC", "50001", 50.0020, 50.0020, null, 100));
        var req = shelterRequestService.create(new CreateShelterRequestDto(
                shelter.id(), BLANKET_CAT_ID, 10, RequestPriority.HIGH, null, null), admin.getEmail());

        allocationService.autoAllocate(req.id(), 5.0, admin.getEmail());
        var task = deliveryService.list(DeliveryStatus.AVAILABLE, false, shelter.id(), cp.id(), admin.getEmail(), Pageable.unpaged())
                .content().get(0);

        DeliveryTaskResponse claimed = deliveryService.claimTask(task.id(), vol.getEmail());
        assertThat(claimed.status()).isEqualTo(DeliveryStatus.CLAIMED);
        assertThat(claimed.claimExpiresAt()).isNotNull().isAfter(Instant.now());

        // Not yet expired -> reaper leaves it alone
        assertThat(deliveryService.releaseExpiredClaims()).isZero();

        // Force expiration into the past
        DeliveryTask entity = deliveryTaskRepository.findById(task.id()).orElseThrow();
        entity.setClaimExpiresAt(Instant.now().minusSeconds(60));
        deliveryTaskRepository.saveAndFlush(entity);

        // Reaper releases it back to AVAILABLE and clears claim fields
        assertThat(deliveryService.releaseExpiredClaims()).isEqualTo(1);
        DeliveryTaskResponse after = deliveryService.getById(task.id());
        assertThat(after.status()).isEqualTo(DeliveryStatus.AVAILABLE);
        assertThat(after.volunteerId()).isNull();
        assertThat(after.claimedAt()).isNull();
        assertThat(after.claimExpiresAt()).isNull();

        assertThat(notificationRepository.findByUserIdOrderByCreatedAtDesc(vol.getId(), Pageable.unpaged()).getContent())
                .anyMatch(n -> "DELIVERY_CLAIM_EXPIRED".equals(n.getType()));
        assertThat(notificationRepository.findByUserIdOrderByCreatedAtDesc(cpMgr.getId(), Pageable.unpaged()).getContent())
                .anyMatch(n -> "DELIVERY_CLAIM_EXPIRED".equals(n.getType()));
    }

    @Test
    void donationIdempotencyKeyShouldPreventDoubleCountingOnRetry() throws Exception {
        String s = suffix();
        User admin = saveUser("idem.admin." + s + "@blanketrun.org", Role.ADMIN);
        String adminToken = login(admin.getEmail(), "Password123!");

        var cp1 = collectionPointService.create(new CreateCollectionPointRequest(
                "Idem Hub 1 " + s, "1 Main St", "IdemCity", "TC", "60001", 60.0010, 60.0010, null, 500));
        var cp2 = collectionPointService.create(new CreateCollectionPointRequest(
                "Idem Hub 2 " + s, "2 Main St", "IdemCity", "TC", "60002", 60.0020, 60.0020, null, 500));

        String key = "don-retry-" + s;
        CreateDonationRequest req1 = new CreateDonationRequest(
                cp1.id(), "Kind Donor", null, null, null,
                List.of(new DonationItemRequest(BLANKET_CAT_ID, "Blanket", null, ItemCondition.GOOD, 10, null)));

        MvcResult first = mockMvc.perform(post("/api/v1/donations")
                        .header("Authorization", "Bearer " + adminToken)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req1)))
                .andExpect(status().isCreated())
                .andReturn();
        String firstId = objectMapper.readTree(first.getResponse().getContentAsString()).get("id").asText();

        // Retry with the exact same Idempotency-Key -> same donation ID, stock stays 10
        mockMvc.perform(post("/api/v1/donations")
                        .header("Authorization", "Bearer " + adminToken)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req1)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value(firstId));

        var stock = stockRepository.search(cp1.id(), BLANKET_CAT_ID, ItemCondition.GOOD, false, Pageable.unpaged())
                .getContent().get(0);
        assertThat(stock.getTotalQuantity()).isEqualTo(10);
        assertThat(stock.getAvailableQuantity()).isEqualTo(10);

        // Reusing same key for a different collection point -> 409 Conflict
        CreateDonationRequest req2 = new CreateDonationRequest(
                cp2.id(), "Kind Donor", null, null, null,
                List.of(new DonationItemRequest(BLANKET_CAT_ID, "Blanket", null, ItemCondition.GOOD, 5, null)));
        assertThatThrownBy(() -> donationService.recordDonation(req2, admin.getEmail(), key))
                .isInstanceOf(ConflictException.class)
                .hasMessageContaining("Idempotency-Key");
    }

    @Test
    void concurrentCancelAllocationAndMarkPickedUpShouldNotDeadlockAndStayConsistent() throws Exception {
        String s = suffix();
        User admin = saveUser("lock.admin." + s + "@blanketrun.org", Role.ADMIN);
        User vol = saveUser("lock.vol." + s + "@blanketrun.org", Role.DELIVERY_VOLUNTEER);

        var cp = collectionPointService.create(new CreateCollectionPointRequest(
                "Lock Hub " + s, "1 Main St", "LockCity", "TC", "70001", 70.0010, 70.0010, null, 500));
        donationService.recordDonation(new CreateDonationRequest(
                cp.id(), "Donor", null, null, null,
                List.of(new DonationItemRequest(BLANKET_CAT_ID, "Blanket", null, ItemCondition.GOOD, 10, null))),
                admin.getEmail());

        var shelter = shelterService.create(new CreateShelterRequest(
                "Lock Shelter " + s, "2 Pine St", "LockCity", "TC", "70001", 70.0020, 70.0020, null, 100));
        var req = shelterRequestService.create(new CreateShelterRequestDto(
                shelter.id(), BLANKET_CAT_ID, 10, RequestPriority.URGENT, null, null), admin.getEmail());

        var auto = allocationService.autoAllocate(req.id(), 5.0, admin.getEmail());
        UUID allocId = auto.allocations().get(0).id();
        var task = deliveryService.list(DeliveryStatus.AVAILABLE, false, shelter.id(), cp.id(), admin.getEmail(), Pageable.unpaged())
                .content().get(0);
        deliveryService.claimTask(task.id(), vol.getEmail());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);

        Future<Boolean> cancelFuture = pool.submit(() -> {
            ready.countDown();
            go.await();
            try {
                allocationService.cancelAllocation(allocId, admin.getEmail());
                return true;
            } catch (Exception ex) {
                return false;
            }
        });
        Future<Boolean> pickupFuture = pool.submit(() -> {
            ready.countDown();
            go.await();
            try {
                deliveryService.markPickedUp(task.id(), vol.getEmail());
                return true;
            } catch (Exception ex) {
                return false;
            }
        });

        ready.await();
        go.countDown();

        boolean cancelled = cancelFuture.get();
        boolean pickedUp = pickupFuture.get();
        pool.shutdownNow();

        // Exactly one winner — never both, never deadlock
        assertThat(cancelled ^ pickedUp).isTrue();

        var stock = stockRepository.search(cp.id(), BLANKET_CAT_ID, ItemCondition.GOOD, false, Pageable.unpaged())
                .getContent().get(0);
        assertThat(stock.getAvailableQuantity()).isEqualTo(stock.getTotalQuantity() - stock.getReservedQuantity());
        if (cancelled) {
            assertThat(stock.getTotalQuantity()).isEqualTo(10);
            assertThat(stock.getReservedQuantity()).isZero();
            assertThat(stock.getAvailableQuantity()).isEqualTo(10);
            assertThat(deliveryService.getById(task.id()).status()).isEqualTo(DeliveryStatus.CANCELLED);
        } else {
            assertThat(stock.getTotalQuantity()).isZero();
            assertThat(stock.getReservedQuantity()).isZero();
            assertThat(stock.getAvailableQuantity()).isZero();
            assertThat(deliveryService.getById(task.id()).status()).isEqualTo(DeliveryStatus.PICKED_UP);
        }
    }

    private User saveUser(String email, Role role) {
        User u = new User();
        u.setEmail(email);
        u.setPasswordHash(passwordEncoder.encode("Password123!"));
        u.setFullName(email);
        u.setRole(role);
        u.setActive(true);
        return userRepository.save(u);
    }

    private String login(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new LoginRequest(email, password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
    }

    private static String suffix() {
        return UUID.randomUUID().toString().substring(0, 8);
    }
}
