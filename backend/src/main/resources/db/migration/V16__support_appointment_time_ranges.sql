-- Run with application writers stopped. The source remains intact until the atomic rename.
-- Re-enter after Flyway repair only after investigating the reported data conflict.
DROP PROCEDURE IF EXISTS migrate_appointment_ranges;
DELIMITER //
CREATE PROCEDURE migrate_appointment_ranges()
migration: BEGIN
    DECLARE utc_now DATETIME DEFAULT (UTC_TIMESTAMP());
    DECLARE march_end DATE DEFAULT (DATE_ADD(MAKEDATE(YEAR(utc_now), 1), INTERVAL 3 MONTH) - INTERVAL 1 DAY);
    DECLARE october_end DATE DEFAULT (DATE_ADD(MAKEDATE(YEAR(utc_now), 1), INTERVAL 10 MONTH) - INTERVAL 1 DAY);
    DECLARE salon_now DATETIME;
    DECLARE expected BIGINT;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    -- The rename may have committed immediately before an interrupted Flyway history write.
    IF EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = DATABASE()
               AND table_name = 'appointment_slot_archive_v15') THEN
        IF (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE()
            AND table_name = 'appointment_slot' AND column_name IN ('id_order','id_guest_order')) = 2 THEN
            LEAVE migration;
        END IF;
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V16 unexpected slot archive; inspect before retry';
    END IF;

    -- Europe/Warsaw: last Sundays of March and October at 01:00 UTC.
    -- MySQL installations (including the official image) need not have named zone tables.
    SET salon_now = TIMESTAMPADD(HOUR, IF(
        utc_now >= TIMESTAMP(march_end - INTERVAL (DAYOFWEEK(march_end)-1) DAY, '01:00:00')
        AND utc_now < TIMESTAMP(october_end - INTERVAL (DAYOFWEEK(october_end)-1) DAY, '01:00:00'), 2, 1), utc_now);

    DROP TEMPORARY TABLE IF EXISTS v16_visits;
    CREATE TEMPORARY TABLE v16_visits (
        visit_date DATETIME NOT NULL, busy INT NOT NULL, id_order BIGINT, id_guest_order BIGINT,
        INDEX (visit_date)
    );
    INSERT INTO v16_visits
    SELECT visit_date, booked_offer_duration_minutes + booked_offer_buffer_minutes, id_order, NULL
    FROM user_order WHERE order_status <> 'ANULOWANE'
    UNION ALL
    SELECT visit_date, booked_offer_duration_minutes + booked_offer_buffer_minutes, NULL, id_guest_order
    FROM guest_order WHERE order_status <> 'ANULOWANE';

    IF EXISTS (SELECT visit_date FROM v16_visits GROUP BY visit_date HAVING COUNT(*) > 1) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V16 multiple active orders at one start';
    END IF;
    IF EXISTS (SELECT 1 FROM appointment_slot s LEFT JOIN v16_visits v USING (visit_date)
               WHERE v.visit_date IS NULL) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V16 orphan slot without active order';
    END IF;
    IF EXISTS (SELECT 1 FROM v16_visits v LEFT JOIN appointment_slot s USING (visit_date)
               WHERE s.visit_date IS NULL) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V16 missing slot for active order';
    END IF;

    -- Finished visits stay in the archive. Their old business hours do not constrain new bookings.
    DELETE FROM v16_visits WHERE TIMESTAMPADD(MINUTE, busy, visit_date) <= salon_now;
    IF EXISTS (SELECT 1 FROM v16_visits WHERE MOD(MINUTE(visit_date),5) <> 0 OR SECOND(visit_date) <> 0
        OR WEEKDAY(visit_date) = 6
        OR visit_date < TIMESTAMP(DATE(visit_date), IF(WEEKDAY(visit_date) = 5,'10:00:00','09:00:00'))
        OR TIMESTAMPADD(MINUTE, busy, visit_date) >
           TIMESTAMP(DATE(visit_date), IF(WEEKDAY(visit_date) = 5,'18:00:00','20:00:00'))) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V16 active interval outside opening hours or five-minute grid';
    END IF;

    CREATE TABLE IF NOT EXISTS appointment_slot_v16 (
        id_appointment_slot BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
        visit_date DATETIME NOT NULL,
        id_order BIGINT,
        id_guest_order BIGINT,
        UNIQUE KEY uq_appointment_slot_visit_date (visit_date),
        KEY idx_slot_order (id_order),
        KEY idx_slot_guest (id_guest_order),
        CONSTRAINT chk_slot_owner CHECK ((id_order IS NULL) <> (id_guest_order IS NULL)),
        CONSTRAINT chk_slot_grid CHECK (MOD(MINUTE(visit_date),5) = 0 AND SECOND(visit_date) = 0),
        CONSTRAINT fk_slot_order FOREIGN KEY (id_order) REFERENCES user_order(id_order) ON DELETE CASCADE,
        CONSTRAINT fk_slot_guest FOREIGN KEY (id_guest_order) REFERENCES guest_order(id_guest_order) ON DELETE CASCADE
    ) ENGINE=InnoDB;

    DROP TEMPORARY TABLE IF EXISTS v16_units;
    CREATE TEMPORARY TABLE v16_units (
        visit_date DATETIME NOT NULL, id_order BIGINT, id_guest_order BIGINT, original_id BIGINT,
        INDEX (visit_date)
    );
    INSERT INTO v16_units
    WITH RECURSIVE offsets(n) AS (SELECT 0 UNION ALL SELECT n + 5 FROM offsets WHERE n < 205)
    SELECT TIMESTAMPADD(MINUTE, n, v.visit_date), v.id_order, v.id_guest_order,
           IF(n = 0, s.id_appointment_slot, NULL)
    FROM v16_visits v JOIN appointment_slot s USING (visit_date) JOIN offsets ON n < v.busy;
    IF EXISTS (SELECT visit_date FROM v16_units GROUP BY visit_date HAVING COUNT(*) > 1) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V16 overlapping active service or buffer intervals';
    END IF;

    START TRANSACTION;
    -- Only the private staging table can contain a previously interrupted build.
    DELETE FROM appointment_slot_v16;
    INSERT INTO appointment_slot_v16 (id_appointment_slot, visit_date, id_order, id_guest_order)
    SELECT original_id, visit_date, id_order, id_guest_order FROM v16_units
    ORDER BY original_id IS NULL, visit_date;
    SELECT COALESCE(SUM(busy DIV 5),0) INTO expected FROM v16_visits;
    IF expected <> (SELECT COUNT(*) FROM appointment_slot_v16)
        OR EXISTS (SELECT 1 FROM v16_units u LEFT JOIN appointment_slot_v16 s USING (visit_date)
            WHERE s.visit_date IS NULL OR NOT (s.id_order <=> u.id_order AND s.id_guest_order <=> u.id_guest_order)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'V16 slot count or ownership mismatch';
    END IF;
    COMMIT;
    RENAME TABLE appointment_slot TO appointment_slot_archive_v15, appointment_slot_v16 TO appointment_slot;
    DROP TEMPORARY TABLE v16_visits, v16_units;
END//
DELIMITER ;
CALL migrate_appointment_ranges();
DROP PROCEDURE migrate_appointment_ranges;
