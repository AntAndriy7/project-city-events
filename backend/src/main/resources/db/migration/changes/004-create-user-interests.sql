--liquibase formatted sql

--changeset cityevents:004-create-user-interests
CREATE TABLE user_interest_tags (
    user_id BIGINT NOT NULL,
    tag_id BIGINT NOT NULL,
    CONSTRAINT pk_user_interest_tags PRIMARY KEY (user_id, tag_id),
    CONSTRAINT fk_user_interest_tags_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_user_interest_tags_tag FOREIGN KEY (tag_id) REFERENCES tags (id) ON DELETE RESTRICT
);

CREATE INDEX idx_user_interest_tags_tag_id ON user_interest_tags (tag_id);

--rollback DROP TABLE user_interest_tags;
