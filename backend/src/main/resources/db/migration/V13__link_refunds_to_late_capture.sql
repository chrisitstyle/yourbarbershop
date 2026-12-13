ALTER TABLE payment_refund
    ADD COLUMN late_capture_id BIGINT NULL,
    ADD COLUMN first_submission_at DATETIME(6) NULL,
    ADD COLUMN last_submission_at DATETIME(6) NULL,
    ADD UNIQUE KEY uk_refund_late_capture (late_capture_id),
    ADD CONSTRAINT fk_refund_late_capture FOREIGN KEY (late_capture_id) REFERENCES audit_logs(id);

ALTER TABLE payment ADD COLUMN late_refund_review_reason VARCHAR(100) NULL;
CREATE INDEX idx_audit_capture ON audit_logs(action, id);
