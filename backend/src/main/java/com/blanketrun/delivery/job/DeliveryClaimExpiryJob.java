package com.blanketrun.delivery.job;

import com.blanketrun.delivery.service.DeliveryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "app.delivery.claim-expiry-enabled", havingValue = "true", matchIfMissing = true)
public class DeliveryClaimExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(DeliveryClaimExpiryJob.class);

    private final DeliveryService deliveryService;

    public DeliveryClaimExpiryJob(DeliveryService deliveryService) {
        this.deliveryService = deliveryService;
    }

    @Scheduled(fixedDelayString = "${app.delivery.claim-expiry-check-ms:60000}")
    public void releaseExpiredClaims() {
        int released = deliveryService.releaseExpiredClaims();
        if (released > 0) {
            log.info("Released {} expired CLAIMED delivery task(s) back to AVAILABLE", released);
        }
    }
}
