ALTER TABLE lesson_cancellation ADD COLUMN block_plan_id BIGINT NULL;

-- Bei Bestandsdaten ist nur die aktuelle Planzuordnung der Klasse gespeichert.
UPDATE lesson_cancellation lc
JOIN school_class c ON c.id = lc.class_id
SET lc.block_plan_id = c.block_plan_id;

ALTER TABLE lesson_cancellation
    MODIFY block_plan_id BIGINT NOT NULL,
    ADD CONSTRAINT fk_lesson_cancellation_plan
        FOREIGN KEY (block_plan_id) REFERENCES block_plan(id),
    ADD CONSTRAINT uq_lesson_cancellation_plan
        UNIQUE (class_id, block_plan_id, lesson_date, start_time);

ALTER TABLE lesson_cancellation DROP INDEX uq_lesson_cancellation;
