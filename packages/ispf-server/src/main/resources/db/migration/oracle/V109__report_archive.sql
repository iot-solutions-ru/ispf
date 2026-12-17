CREATE TABLE report_archive (
    archive_id VARCHAR2(36) NOT NULL PRIMARY KEY,
    owner_scope VARCHAR2(64) NOT NULL,
    created_ms NUMBER(19) NOT NULL,
    expires_ms NUMBER(19) NOT NULL,
    row_count INTEGER NOT NULL,
    is_truncated INTEGER NOT NULL,
    result_bytes BLOB NOT NULL
);
CREATE INDEX ix_report_archive_owner ON report_archive(owner_scope, created_ms);
CREATE INDEX ix_report_archive_expiry ON report_archive(expires_ms);
