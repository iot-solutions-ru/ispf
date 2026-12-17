CREATE TABLE report_archive (
    archive_id VARCHAR(36) NOT NULL PRIMARY KEY,
    owner_scope VARCHAR(64) NOT NULL,
    created_ms BIGINT NOT NULL,
    expires_ms BIGINT NOT NULL,
    row_count INTEGER NOT NULL,
    is_truncated INTEGER NOT NULL,
    result_bytes VARBINARY(MAX) NOT NULL
);
CREATE INDEX ix_report_archive_owner ON report_archive(owner_scope, created_ms);
CREATE INDEX ix_report_archive_expiry ON report_archive(expires_ms);
