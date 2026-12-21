-- Stage the original fixtures locally. Numeric references below belong only to
-- these templates. Resolve real offer and account IDs by name and email.
CREATE TEMPORARY TABLE sample_offer LIKE offer;
CREATE TEMPORARY TABLE sample_user LIKE user;
CREATE TEMPORARY TABLE sample_registered LIKE user_order;
CREATE TEMPORARY TABLE sample_guest LIKE guest_order;


INSERT INTO sample_offer (kind, cost, duration_minutes, buffer_minutes) VALUES
('dreadlocks',25.50, 120, 15),
('Strzyżenie brody + gorący ręcznik', 45.00, 35, 10),
('Strzyżenie męskie klasyczne', 50.00, 35, 10),
('Combo (Włosy + Broda)', 85.00, 65, 10),
('Strzyżenie długich włosów', 70.00, 50, 10),
('Cover siwizny (Włosy)', 60.00, 35, 10),
('Cover siwizny (Broda)', 40.00, 25, 5),
('Golenie głowy brzytwą', 55.00, 35, 10),
('Golenie twarzy brzytwą', 50.00, 35, 10),
('Regulacja brwi nitką', 20.00, 10, 5),
('Pielęgnacja twarzy (Peeling + Maska)', 40.00, 25, 5),
('Strzyżenie dziecięce (do lat 12)', 40.00, 25, 5),
('Woskowanie uszu i nosa', 15.00, 10, 5),
('Modelowanie włosów (Stylizacja)', 30.00, 25, 5),
('Przedłużanie brody (zagęszczanie)', 120.00, 75, 15),
('Pakiet VIP (Komplet usług + drink)', 150.00, 105, 15);

-- Insert for sample admin and user
INSERT INTO sample_user (`firstname`, `lastname`, `email`, `password`, `role`) VALUES
( 'TestAdmin', 'TestAdmin', 'admin@test.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'ADMIN'),
('John', 'Doe', 'johndoe@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER');



-- USERS
INSERT INTO sample_user (`firstname`, `lastname`, `email`, `password`, `role`) VALUES
('Liam', 'Smith', 'liam.smith@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('Noah', 'Johnson', 'noah.j@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('Oliver', 'Williams', 'oliver.w@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('James', 'Brown', 'james.b@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('William', 'Jones', 'will.jones@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('Benjamin', 'Garcia', 'ben.garcia@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('Lucas', 'Miller', 'lucas.m@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('Henry', 'Davis', 'henry.d@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('Alexander', 'Rodriguez', 'alex.r@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('Michael', 'Martinez', 'mike.m@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('Ethan', 'Hernandez', 'ethan.h@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('Daniel', 'Lopez', 'dan.lopez@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('Jacob', 'Gonzalez', 'jacob.g@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('Logan', 'Wilson', 'logan.w@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER'),
('Jackson', 'Anderson', 'jackson.a@example.com', '$2a$10$3tg0XIJRF9oeMv.gqElnR.XmmZD4W7FJR.3R8Ms1GZf4T.H694sJi', 'USER');


-- ORDERS FOR SPECIFIC USER (id_user=2)

INSERT INTO sample_registered (
    `id_user`,
    `id_offer`,
    `booked_offer_name`,
    `booked_offer_price`,
    booked_offer_duration_minutes,
    booked_offer_buffer_minutes,
    `order_date`,
    `visit_date`,
    `order_status`
) VALUES
(2, 1,  'dreadlocks', 25.50, 120, 15, '2026-04-01 09:00:00', '2026-04-05 10:00:00', 'ZREALIZOWANE'),
(2, 3,  'Strzyżenie męskie klasyczne', 50.00, 35, 10, '2026-04-03 14:30:00', '2026-04-07 12:00:00', 'ZREALIZOWANE'),
(2, 5,  'Strzyżenie długich włosów', 70.00, 50, 10, '2026-04-05 11:00:00', '2026-04-10 15:30:00', 'ANULOWANE'),
(2, 2,  'Strzyżenie brody + gorący ręcznik', 45.00, 35, 10, '2026-04-07 16:45:00', '2026-04-12 11:00:00', 'ZREALIZOWANE'),
(2, 8,  'Golenie głowy brzytwą', 55.00, 35, 10, '2026-04-10 10:15:00', '2026-04-15 09:00:00', 'ZREALIZOWANE'),
(2, 12, 'Strzyżenie dziecięce (do lat 12)', 40.00, 25, 5, '2026-04-12 13:00:00', '2026-04-18 14:00:00', 'NOWE'),
(2, 4,  'Combo (Włosy + Broda)', 85.00, 65, 10, '2026-04-14 08:30:00', '2026-04-20 16:00:00', 'NOWE'),
(2, 15, 'Przedłużanie brody (zagęszczanie)', 120.00, 75, 15, '2026-04-15 17:00:00', '2026-04-22 10:00:00', 'NOWE'),
(2, 6,  'Cover siwizny (Włosy)', 60.00, 35, 10, '2026-04-16 12:20:00', '2026-04-25 13:00:00', 'NOWE'),
(2, 10, 'Regulacja brwi nitką', 20.00, 10, 5, '2026-04-17 09:10:00', '2026-04-28 15:30:00', 'NOWE'),
(2, 7,  'Cover siwizny (Broda)', 40.00, 25, 5, '2026-04-18 14:00:00', '2026-04-29 11:00:00', 'NOWE'),
(2, 1,  'dreadlocks', 25.50, 120, 15, '2026-04-18 20:00:00', '2026-04-30 17:00:00', 'NOWE');

-- SIGNED UP USERS' ORDERS
INSERT INTO sample_registered (
    `id_user`,
    `id_offer`,
    `booked_offer_name`,
    `booked_offer_price`,
    booked_offer_duration_minutes,
    booked_offer_buffer_minutes,
    `order_date`,
    `visit_date`,
    `order_status`
) VALUES
(3, 2,  'Strzyżenie brody + gorący ręcznik', 45.00, 35, 10, '2026-04-10 10:00:00', '2026-04-20 12:00:00', 'ZREALIZOWANE'),
(4, 3,  'Strzyżenie męskie klasyczne', 50.00, 35, 10, '2026-04-11 11:30:00', '2026-04-21 14:00:00', 'NOWE'),
(5, 4,  'Combo (Włosy + Broda)', 85.00, 65, 10, '2026-04-12 09:00:00', '2026-04-22 10:30:00', 'NOWE'),
(6, 1,  'dreadlocks', 25.50, 120, 15, '2026-04-13 15:45:00', '2026-04-23 16:00:00', 'NOWE'),
(7, 8,  'Golenie głowy brzytwą', 55.00, 35, 10, '2026-04-14 12:00:00', '2026-04-24 11:00:00', 'ANULOWANE'),
(8, 5,  'Strzyżenie długich włosów', 70.00, 50, 10, '2026-04-15 14:20:00', '2026-04-25 13:30:00', 'NOWE'),
(9, 6,  'Cover siwizny (Włosy)', 60.00, 35, 10, '2026-04-16 08:15:00', '2026-04-26 09:00:00', 'NOWE'),
(10, 7, 'Cover siwizny (Broda)', 40.00, 25, 5, '2026-04-17 19:00:00', '2026-04-27 17:30:00', 'NOWE'),
(11, 10, 'Regulacja brwi nitką', 20.00, 10, 5, '2026-04-18 10:10:00', '2026-04-28 12:30:00', 'NOWE'),
(12, 11, 'Pielęgnacja twarzy (Peeling + Maska)', 40.00, 25, 5, '2026-04-19 13:05:00', '2026-04-29 15:00:00', 'NOWE'),
(13, 12, 'Strzyżenie dziecięce (do lat 12)', 40.00, 25, 5, '2026-04-20 16:40:00', '2026-04-30 18:00:00', 'NOWE'),
(14, 15, 'Przedłużanie brody (zagęszczanie)', 120.00, 75, 15, '2026-04-21 11:20:00', '2026-05-01 10:00:00', 'NOWE'),
(15, 3,  'Strzyżenie męskie klasyczne', 50.00, 35, 10, '2026-04-22 14:55:00', '2026-05-02 12:30:00', 'NOWE'),
(16, 2,  'Strzyżenie brody + gorący ręcznik', 45.00, 35, 10, '2026-04-23 17:30:00', '2026-05-03 14:00:00', 'NOWE'),
(17, 1,  'dreadlocks', 25.50, 120, 15, '2026-04-24 09:45:00', '2026-05-04 16:30:00', 'NOWE');


-- GUEST ORDERS
INSERT INTO sample_guest (
    `firstname`,
    `lastname`,
    `phonenumber`,
    `email`,
    `id_offer`,
    `booked_offer_name`,
    `booked_offer_price`,
    booked_offer_duration_minutes,
    booked_offer_buffer_minutes,
    `order_date`,
    `visit_date`,
    `order_status`
) VALUES
('Sophia', 'Smith', '555-0101', 'sophia.s@example.com', 3, 'Strzyżenie męskie klasyczne', 50.00, 35, 10, '2026-04-10 08:00:00', '2026-04-20 09:00:00', 'ZREALIZOWANE'),
('Charlotte', 'Jones', '555-0102', 'char.j@example.com', 5, 'Strzyżenie długich włosów', 70.00, 50, 10, '2026-04-11 12:00:00', '2026-04-21 10:00:00', 'NOWE'),
('Amelia', 'Brown', '555-0103', 'amelia.b@example.com', 16, 'Pakiet VIP (Komplet usług + drink)', 150.00, 105, 15, '2026-04-12 14:00:00', '2026-04-22 11:00:00', 'NOWE'),
('Evelyn', 'Miller', '555-0104', 'eve.miller@example.com', 4, 'Combo (Włosy + Broda)', 85.00, 65, 10, '2026-04-13 16:00:00', '2026-04-23 12:00:00', 'NOWE'),
('Abigail', 'Davis', '555-0105', 'abi.d@example.com', 2, 'Strzyżenie brody + gorący ręcznik', 45.00, 35, 10, '2026-04-14 10:00:00', '2026-04-24 13:00:00', 'ANULOWANE'),
('Mia', 'Garcia', '555-0106', 'mia.g@example.com', 7, 'Cover siwizny (Broda)', 40.00, 25, 5, '2026-04-15 15:00:00', '2026-04-25 14:00:00', 'NOWE'),
('Elizabeth', 'Rodriguez', '555-0107', 'liz.r@example.com', 10, 'Regulacja brwi nitką', 20.00, 10, 5, '2026-04-16 11:00:00', '2026-04-26 15:00:00', 'NOWE'),
('Sofia', 'Martinez', '555-0108', 'sofia.m@example.com', 13, 'Woskowanie uszu i nosa', 15.00, 10, 5, '2026-04-17 18:00:00', '2026-04-27 16:00:00', 'NOWE'),
('Avery', 'Hernandez', '555-0109', 'avery.h@example.com', 15, 'Przedłużanie brody (zagęszczanie)', 120.00, 75, 15, '2026-04-18 09:00:00', '2026-04-28 17:00:00', 'NOWE'),
('Scarlett', 'Lopez', '555-0110', 'scar.l@example.com', 8, 'Golenie głowy brzytwą', 55.00, 35, 10, '2026-04-19 20:00:00', '2026-04-29 08:00:00', 'NOWE'),
('Emily', 'Gonzalez', '555-0111', 'emily.g@example.com', 1, 'dreadlocks', 25.50, 120, 15, '2026-04-20 13:00:00', '2026-04-30 09:30:00', 'NOWE'),
('Aria', 'Wilson', '555-0112', 'aria.w@example.com', 12, 'Strzyżenie dziecięce (do lat 12)', 40.00, 25, 5, '2026-04-21 07:00:00', '2026-05-01 10:30:00', 'NOWE'),
('Penelope', 'Anderson', '555-0113', 'penn.a@example.com', 11, 'Pielęgnacja twarzy (Peeling + Maska)', 40.00, 25, 5, '2026-04-22 12:00:00', '2026-05-02 11:30:00', 'NOWE'),
('Chloe', 'Thomas', '555-0114', 'chloe.t@example.com', 14, 'Modelowanie włosów (Stylizacja)', 30.00, 25, 5, '2026-04-23 14:30:00', '2026-05-03 12:30:00', 'NOWE'),
('Layla', 'Taylor', '555-0115', 'layla.t@example.com', 6, 'Cover siwizny (Włosy)', 60.00, 35, 10, '2026-04-24 16:30:00', '2026-05-04 13:30:00', 'NOWE');

-- Keep old dates for identifying unedited pre-V15 examples.
CREATE TEMPORARY TABLE sample_moves (old_start DATETIME PRIMARY KEY, new_start DATETIME UNIQUE);
INSERT INTO sample_moves VALUES
    ('2026-04-05 10:00:00', '2026-04-06 10:00:00'),
    ('2026-04-12 11:00:00', '2026-04-13 11:00:00'),
    ('2026-04-22 10:30:00', '2026-04-22 11:30:00'),
    ('2026-04-25 13:30:00', '2026-04-25 13:45:00'),
    ('2026-04-26 09:00:00', '2026-04-27 09:00:00'),
    ('2026-04-30 18:00:00', '2026-04-30 19:15:00'),
    ('2026-05-03 14:00:00', '2026-05-04 14:45:00'),
    ('2026-04-22 11:00:00', '2026-04-22 13:00:00'),
    ('2026-04-25 14:00:00', '2026-04-25 14:45:00'),
    ('2026-04-26 15:00:00', '2026-04-27 15:00:00'),
    ('2026-04-29 08:00:00', '2026-04-29 09:00:00'),
    ('2026-05-01 10:30:00', '2026-05-01 11:30:00'),
    ('2026-05-03 12:30:00', '2026-05-04 12:30:00');

-- Repeatable migrations run independently. Only these orders may receive sample cash payments.
CREATE TABLE IF NOT EXISTS dev_sample_order (
    original_start DATETIME PRIMARY KEY,
    id_order BIGINT UNIQUE,
    id_guest_order BIGINT UNIQUE,
    FOREIGN KEY (id_order) REFERENCES user_order(id_order) ON DELETE CASCADE,
    FOREIGN KEY (id_guest_order) REFERENCES guest_order(id_guest_order) ON DELETE CASCADE
);

DROP PROCEDURE IF EXISTS seed_dev_appointments;
DELIMITER //
CREATE PROCEDURE seed_dev_appointments()
seed: BEGIN
    DECLARE legacy_seed BOOLEAN;
    DECLARE range_schema BOOLEAN;
    DECLARE EXIT HANDLER FOR SQLEXCEPTION
    BEGIN
        ROLLBACK;
        RESIGNAL;
    END;

    SET range_schema = EXISTS (SELECT 1 FROM information_schema.columns
        WHERE table_schema=DATABASE() AND table_name='appointment_slot' AND column_name='id_order');
    IF NOT EXISTS (SELECT 1 FROM dev_sample_order) THEN
        SET legacy_seed = EXISTS (
            SELECT 1 FROM flyway_schema_history WHERE script = 'R__sample_data.sql' AND success = 1
        );

        START TRANSACTION;
        IF NOT legacy_seed THEN
            -- Never overlay a first-time demo on an unrelated populated database.
            IF EXISTS (SELECT 1 FROM offer) OR EXISTS (SELECT 1 FROM user)
                OR EXISTS (SELECT 1 FROM user_order) OR EXISTS (SELECT 1 FROM guest_order)
                OR EXISTS (SELECT 1 FROM appointment_slot) THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'DEV seed requires an empty database or previous sample data';
            END IF;
            INSERT INTO offer (kind, cost, duration_minutes, buffer_minutes)
            SELECT kind, cost, duration_minutes, buffer_minutes FROM sample_offer ORDER BY id_offer;

            INSERT INTO user (firstname, lastname, email, password, role)
            SELECT firstname, lastname, email, password, role FROM sample_user ORDER BY id_user;

            INSERT INTO user_order (id_user, id_offer, booked_offer_name, booked_offer_price,
                booked_offer_duration_minutes, booked_offer_buffer_minutes, order_date, visit_date, order_status)
            SELECT u.id_user, o.id_offer, s.booked_offer_name, s.booked_offer_price,
                s.booked_offer_duration_minutes, s.booked_offer_buffer_minutes, s.order_date, s.visit_date, s.order_status
            FROM sample_registered s
            JOIN sample_user a ON a.id_user = s.id_user
            JOIN user u ON u.email = a.email
            JOIN offer o ON o.kind = s.booked_offer_name
            ORDER BY s.id_order;

            INSERT INTO guest_order (firstname, lastname, phonenumber, email, id_offer, booked_offer_name,
                booked_offer_price, booked_offer_duration_minutes, booked_offer_buffer_minutes,
                order_date, visit_date, order_status)
            SELECT s.firstname, s.lastname, s.phonenumber, s.email, o.id_offer, s.booked_offer_name,
                s.booked_offer_price, s.booked_offer_duration_minutes, s.booked_offer_buffer_minutes,
                s.order_date, s.visit_date, s.order_status
            FROM sample_guest s JOIN offer o ON o.kind = s.booked_offer_name
            ORDER BY s.id_guest_order;
        ELSE
            -- Upgrade pre-V15 DEV data from the same catalogue used for fresh seeds.
            -- Match snapshots by booked name even when the offer was renamed or deleted.
            UPDATE offer o JOIN sample_offer s ON s.kind = o.kind
            SET o.duration_minutes = s.duration_minutes, o.buffer_minutes = s.buffer_minutes
            WHERE o.duration_minutes = 30 AND o.buffer_minutes = 0;

            UPDATE user_order r JOIN sample_offer s ON s.kind = r.booked_offer_name
            SET r.booked_offer_duration_minutes = s.duration_minutes,
                r.booked_offer_buffer_minutes = s.buffer_minutes
            WHERE r.booked_offer_duration_minutes = 30 AND r.booked_offer_buffer_minutes = 0;

            UPDATE guest_order g JOIN sample_offer s ON s.kind = g.booked_offer_name
            SET g.booked_offer_duration_minutes = s.duration_minutes,
                g.booked_offer_buffer_minutes = s.buffer_minutes
            WHERE g.booked_offer_duration_minutes = 30 AND g.booked_offer_buffer_minutes = 0;
        END IF;

        -- A duplicate match fails on the primary key. Edited or deleted examples stay untouched.
        INSERT INTO dev_sample_order (original_start, id_order)
        SELECT s.visit_date, r.id_order FROM sample_registered s
        JOIN sample_user a ON a.id_user = s.id_user
        JOIN user u ON u.email = a.email
        JOIN user_order r ON r.id_user = u.id_user
        JOIN offer o ON o.id_offer = r.id_offer AND o.kind = s.booked_offer_name
        LEFT JOIN payment p ON p.id_order = r.id_order
        WHERE r.order_date = s.order_date AND r.visit_date = s.visit_date AND r.order_status = s.order_status
            AND r.booked_offer_name = s.booked_offer_name AND r.booked_offer_price = s.booked_offer_price
            AND r.booked_offer_duration_minutes = s.booked_offer_duration_minutes
            AND r.booked_offer_buffer_minutes = s.booked_offer_buffer_minutes
            AND (p.id_payment IS NULL OR (p.payment_method = 'GOTOWKA' AND p.payment_status = 'NIE_WYMAGANA'
                AND p.amount = s.booked_offer_price AND p.currency = 'PLN'));

        INSERT INTO dev_sample_order (original_start, id_guest_order)
        SELECT s.visit_date, r.id_guest_order FROM sample_guest s
        JOIN guest_order r ON r.email = s.email AND r.firstname = s.firstname
            AND r.lastname = s.lastname AND r.phonenumber = s.phonenumber
        JOIN offer o ON o.id_offer = r.id_offer AND o.kind = s.booked_offer_name
        LEFT JOIN payment p ON p.id_guest_order = r.id_guest_order
        WHERE r.order_date = s.order_date AND r.visit_date = s.visit_date AND r.order_status = s.order_status
            AND r.booked_offer_name = s.booked_offer_name AND r.booked_offer_price = s.booked_offer_price
            AND r.booked_offer_duration_minutes = s.booked_offer_duration_minutes
            AND r.booked_offer_buffer_minutes = s.booked_offer_buffer_minutes
            AND (p.id_payment IS NULL OR (p.payment_method = 'GOTOWKA' AND p.payment_status = 'NIE_WYMAGANA'
                AND p.amount = s.booked_offer_price AND p.currency = 'PLN'));


        CREATE TEMPORARY TABLE sample_active (
            old_start DATETIME PRIMARY KEY, new_start DATETIME UNIQUE, minutes_busy INT NOT NULL
        );
        INSERT INTO sample_active
        SELECT d.original_start, COALESCE(m.new_start, d.original_start),
            COALESCE(r.booked_offer_duration_minutes + r.booked_offer_buffer_minutes,
                     g.booked_offer_duration_minutes + g.booked_offer_buffer_minutes)
        FROM dev_sample_order d
        LEFT JOIN sample_moves m ON m.old_start = d.original_start
        LEFT JOIN user_order r ON r.id_order = d.id_order
        LEFT JOIN guest_order g ON g.id_guest_order = d.id_guest_order
        WHERE COALESCE(r.order_status, g.order_status) <> 'ANULOWANE';

        -- Validate every target against existing non-demo visits before moving any slots.
        IF EXISTS (
            SELECT 1 FROM sample_active a JOIN (
                SELECT r.visit_date, r.booked_offer_duration_minutes + r.booked_offer_buffer_minutes AS busy
                FROM user_order r LEFT JOIN dev_sample_order d ON d.id_order = r.id_order
                WHERE d.id_order IS NULL AND r.order_status <> 'ANULOWANE'
                UNION ALL
                SELECT g.visit_date, g.booked_offer_duration_minutes + g.booked_offer_buffer_minutes
                FROM guest_order g LEFT JOIN dev_sample_order d ON d.id_guest_order = g.id_guest_order
                WHERE d.id_guest_order IS NULL AND g.order_status <> 'ANULOWANE'
            ) other ON other.visit_date = a.old_start OR
                (other.visit_date < TIMESTAMPADD(MINUTE, a.minutes_busy, a.new_start)
                AND a.new_start < TIMESTAMPADD(MINUTE, other.busy, other.visit_date))
        ) THEN
            SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'Ambiguous or conflicting DEV appointment';
        END IF;

        IF range_schema THEN
            IF EXISTS (SELECT 1 FROM appointment_slot s JOIN dev_sample_order d
                    ON s.id_order = d.id_order OR s.id_guest_order = d.id_guest_order
                    JOIN sample_moves m ON m.old_start = d.original_start) THEN
                SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'DEV move requires pre-V16 correction';
            END IF;
        ELSE
            DELETE s FROM appointment_slot s JOIN sample_active a ON s.visit_date=a.old_start
                WHERE a.old_start <> a.new_start;
        END IF;

        UPDATE user_order r JOIN dev_sample_order d ON r.id_order = d.id_order
        JOIN sample_moves m ON d.original_start = m.old_start SET r.visit_date = m.new_start;
        UPDATE guest_order g JOIN dev_sample_order d ON g.id_guest_order = d.id_guest_order
        JOIN sample_moves m ON d.original_start = m.old_start SET g.visit_date = m.new_start;

        DROP TEMPORARY TABLE sample_active;
    ELSE
        START TRANSACTION;
    END IF;

    IF NOT range_schema THEN
        INSERT INTO appointment_slot(visit_date)
        SELECT COALESCE(r.visit_date,g.visit_date) FROM dev_sample_order d
        LEFT JOIN user_order r ON r.id_order=d.id_order
        LEFT JOIN guest_order g ON g.id_guest_order=d.id_guest_order
        LEFT JOIN appointment_slot s ON s.visit_date=COALESCE(r.visit_date,g.visit_date)
        WHERE COALESCE(r.order_status,g.order_status) <> 'ANULOWANE' AND s.visit_date IS NULL;
        COMMIT;
        LEAVE seed;
    END IF;

    -- Both fresh data and registered V15 examples use the actual stored snapshots.
    -- Duplicate times fail on the primary key even when both examples are new.
    CREATE TEMPORARY TABLE sample_units (
        visit_date DATETIME PRIMARY KEY, id_order BIGINT, id_guest_order BIGINT
    );
    INSERT INTO sample_units
    WITH RECURSIVE offsets(n) AS (SELECT 0 UNION ALL SELECT n + 5 FROM offsets WHERE n < 205)
    SELECT TIMESTAMPADD(MINUTE, n, COALESCE(r.visit_date, g.visit_date)), d.id_order, d.id_guest_order
    FROM dev_sample_order d
    LEFT JOIN user_order r ON r.id_order = d.id_order
    LEFT JOIN guest_order g ON g.id_guest_order = d.id_guest_order
    JOIN offsets ON n < COALESCE(r.booked_offer_duration_minutes + r.booked_offer_buffer_minutes,
                                  g.booked_offer_duration_minutes + g.booked_offer_buffer_minutes)
    WHERE COALESCE(r.order_status,g.order_status) <> 'ANULOWANE';

    IF EXISTS (SELECT 1 FROM sample_units u JOIN appointment_slot s USING (visit_date)
               WHERE NOT (s.id_order <=> u.id_order AND s.id_guest_order <=> u.id_guest_order)) THEN
        SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'DEV unit occupied by a different order';
    END IF;
    INSERT INTO appointment_slot (visit_date, id_order, id_guest_order)
    SELECT u.visit_date, u.id_order, u.id_guest_order FROM sample_units u
    LEFT JOIN appointment_slot s USING (visit_date)
    WHERE s.visit_date IS NULL ORDER BY u.visit_date;
    DROP TEMPORARY TABLE sample_units;
    COMMIT;
END//
DELIMITER ;
CALL seed_dev_appointments();
DROP PROCEDURE seed_dev_appointments;
DROP TEMPORARY TABLE sample_offer, sample_user, sample_registered, sample_guest, sample_moves;
