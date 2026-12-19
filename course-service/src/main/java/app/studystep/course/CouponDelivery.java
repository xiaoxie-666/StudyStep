package app.studystep.course;

import java.util.UUID;
import org.apache.rocketmq.client.producer.SendStatus;
import org.apache.rocketmq.spring.annotation.RocketMQMessageListener;
import org.apache.rocketmq.spring.core.RocketMQListener;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RocketMQMessageListener(topic = "${studystep.coupon-topic}", consumerGroup = "studystep-course-coupon-issuer",
        consumeThreadNumber = 4, consumeThreadMax = 8, maxReconsumeTimes = 16)
class CouponDelivery implements RocketMQListener<String> {
    private static final Logger log = LoggerFactory.getLogger(CouponDelivery.class);
    private final JdbcTemplate db;
    private final RocketMQTemplate rocket;
    private final CouponService coupons;
    private final String topic;

    CouponDelivery(JdbcTemplate db, RocketMQTemplate rocket, CouponService coupons,
                   @Value("${studystep.coupon-topic}") String topic) {
        this.db = db;
        this.rocket = rocket;
        this.coupons = coupons;
        this.topic = topic;
    }

    @Override
    public void onMessage(String payload) {
        long id = Long.parseLong(payload);
        coupons.issue(id);
        log.info("Coupon issued or already processed, claimId={}", id);
    }

    @Scheduled(fixedDelayString = "${studystep.outbox-delay}")
    public void publish() {
        db.update("""
                UPDATE coupon_outbox SET state='PENDING',lease_token=NULL,lease_until=NULL,next_at=NOW(3)
                WHERE state='SENDING' AND lease_until<NOW(3)
                """);
        var ready = db.queryForList("""
                SELECT claim_id FROM coupon_outbox
                WHERE state='PENDING' AND next_at<=NOW(3) ORDER BY next_at,claim_id LIMIT 40
                """, Long.class);
        for (Long id : ready) {
            String token = UUID.randomUUID().toString();
            if (db.update("""
                    UPDATE coupon_outbox SET state='SENDING',lease_token=?,lease_until=NOW(3)+INTERVAL 20 SECOND
                    WHERE claim_id=? AND state='PENDING' AND next_at<=NOW(3)
                    """, token, id) != 1) continue;

            try {
                var result = rocket.syncSend(topic, id.toString(), 1800);
                if (result == null || result.getSendStatus() != SendStatus.SEND_OK) {
                    throw new IllegalStateException("Broker did not confirm delivery");
                }
                db.update("""
                        UPDATE coupon_outbox SET state='SENT',sent_at=NOW(3),message_id=?,last_error=NULL,
                          lease_token=NULL,lease_until=NULL WHERE claim_id=? AND lease_token=?
                        """, result.getMsgId(), id, token);
            } catch (RuntimeException failure) {
                Integer attempts = db.queryForObject("SELECT attempts FROM coupon_outbox WHERE claim_id=?",
                        Integer.class, id);
                int delay = Math.min(60, 1 << Math.min(6, attempts + 1));
                db.update("""
                        UPDATE coupon_outbox SET state='PENDING',attempts=attempts+1,
                          next_at=TIMESTAMPADD(SECOND,?,NOW(3)),lease_token=NULL,lease_until=NULL,last_error=?
                        WHERE claim_id=? AND lease_token=?
                        """, delay, failure.getClass().getSimpleName(), id, token);
                log.warn("Coupon outbox send failed, claimId={}, retrySeconds={}", id, delay, failure);
                // On broker outage, leave the rest of this batch for a later scheduled run.
                break;
            }
        }
    }

    @Scheduled(fixedDelayString = "${studystep.reconcile-delay}")
    public void reconcile() {
        var pending = db.queryForList("""
                SELECT c.id FROM coupon_claim c JOIN coupon_outbox o ON c.id=o.claim_id
                WHERE c.status='PENDING' AND o.state='SENT' AND o.sent_at<NOW(3)-INTERVAL 45 SECOND
                ORDER BY c.created_at,c.id LIMIT 100
                """, Long.class);
        for (Long id : pending) {
            try {
                coupons.issue(id);
                log.info("Reconciled coupon after delayed delivery, claimId={}", id);
            } catch (RuntimeException failure) {
                log.warn("Coupon reconciliation failed, claimId={}", id, failure);
            }
        }
    }
}
