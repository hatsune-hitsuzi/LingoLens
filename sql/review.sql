DROP TABLE IF EXISTS review_records;

CREATE TABLE review_records (
    id BIGINT PRIMARY KEY,
    user_pk_id BIGINT NOT NULL,
    word_id BIGINT NOT NULL,
    word_asset_id BIGINT NOT NULL,
    is_recognized BOOLEAN NOT NULL,
    answer_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_review_records_user_create
    ON review_records(user_pk_id, create_time DESC, id DESC);
CREATE INDEX idx_review_records_user_word_day
    ON review_records(user_pk_id, word_id, create_time DESC);
CREATE INDEX idx_review_records_user_asset_day
    ON review_records(user_pk_id, word_asset_id, create_time DESC);

CREATE TABLE IF NOT EXISTS review_word_progress (
    user_pk_id BIGINT NOT NULL,
    word_asset_id BIGINT NOT NULL,
    last_word_id BIGINT,
    last_result SMALLINT NOT NULL DEFAULT 0,
    correct_count INTEGER NOT NULL DEFAULT 0,
    wrong_count INTEGER NOT NULL DEFAULT 0,
    total_count INTEGER NOT NULL DEFAULT 0,
    last_answer_time TIMESTAMPTZ,
    last_review_date DATE,
    create_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_review_word_progress PRIMARY KEY (user_pk_id, word_asset_id),
    CONSTRAINT ck_review_word_progress_last_result CHECK (last_result IN (0, 1))
);

CREATE INDEX IF NOT EXISTS idx_review_word_progress_user_day
    ON review_word_progress(user_pk_id, last_review_date DESC, update_time DESC);
