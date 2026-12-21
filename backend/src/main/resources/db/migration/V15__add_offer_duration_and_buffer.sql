ALTER TABLE offer
    ADD COLUMN duration_minutes SMALLINT NOT NULL DEFAULT 30,
    ADD COLUMN buffer_minutes SMALLINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_offer_duration CHECK (
        duration_minutes BETWEEN 5 AND 180 AND MOD(duration_minutes, 5) = 0),
    ADD CONSTRAINT chk_offer_buffer CHECK (
        buffer_minutes BETWEEN 0 AND 30 AND MOD(buffer_minutes, 5) = 0);

ALTER TABLE user_order
    ADD COLUMN booked_offer_duration_minutes SMALLINT NOT NULL DEFAULT 30,
    ADD COLUMN booked_offer_buffer_minutes SMALLINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_user_order_duration CHECK (
        booked_offer_duration_minutes BETWEEN 5 AND 180 AND MOD(booked_offer_duration_minutes, 5) = 0),
    ADD CONSTRAINT chk_user_order_buffer CHECK (
        booked_offer_buffer_minutes BETWEEN 0 AND 30 AND MOD(booked_offer_buffer_minutes, 5) = 0);

ALTER TABLE guest_order
    ADD COLUMN booked_offer_duration_minutes SMALLINT NOT NULL DEFAULT 30,
    ADD COLUMN booked_offer_buffer_minutes SMALLINT NOT NULL DEFAULT 0,
    ADD CONSTRAINT chk_guest_order_duration CHECK (
        booked_offer_duration_minutes BETWEEN 5 AND 180 AND MOD(booked_offer_duration_minutes, 5) = 0),
    ADD CONSTRAINT chk_guest_order_buffer CHECK (
        booked_offer_buffer_minutes BETWEEN 0 AND 30 AND MOD(booked_offer_buffer_minutes, 5) = 0);
