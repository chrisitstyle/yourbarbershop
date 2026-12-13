ALTER TABLE payment
    ADD COLUMN checkout_hold_until DATETIME(6),
    ADD COLUMN checkout_attempt_started_at DATETIME(6),
    ADD COLUMN checkout_original_form TEXT,
    ADD COLUMN checkout_next_check_at DATETIME(6),
    ADD COLUMN checkout_attempt_count INT NOT NULL DEFAULT 0,
    ADD COLUMN checkout_review_due_at DATETIME(6),
    ADD COLUMN checkout_review_reason VARCHAR(255),
    ADD COLUMN checkout_review_resolution VARCHAR(640),
    ADD INDEX idx_checkout_due (payment_status, checkout_next_check_at, id_payment),
    ADD INDEX idx_checkout_review (payment_status, checkout_review_due_at, id_payment);

-- Existing payments may already have reached Stripe. No original form can be reconstructed.
-- Preserve a grace period for previously issued links. Never replay a legacy POST.
UPDATE payment
SET checkout_attempt_started_at = UTC_TIMESTAMP(6),
    checkout_hold_until = DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 24 HOUR),
    checkout_next_check_at = CASE WHEN stripe_checkout_session_id IS NULL THEN UTC_TIMESTAMP(6)
                                  ELSE DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 24 HOUR) END
WHERE payment_status = 'OCZEKUJE_NA_PLATNOSC' AND payment_method IN ('KARTA_ONLINE', 'BLIK_ONLINE');
