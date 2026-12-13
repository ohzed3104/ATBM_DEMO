CREATE TABLE IF NOT EXISTS schema_marker (version INTEGER PRIMARY KEY);
CREATE TABLE IF NOT EXISTS users (
    id UUID PRIMARY KEY, email VARCHAR(254) NOT NULL UNIQUE, password_hash VARCHAR(100) NOT NULL,
    role VARCHAR(10) NOT NULL CHECK (role IN ('USER', 'ADMIN')), locked BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE TABLE IF NOT EXISTS sessions (
    id UUID PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id),
    expires_at BIGINT NOT NULL, revoked BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE TABLE IF NOT EXISTS refresh_tokens (
    token_hash CHAR(64) PRIMARY KEY, session_id UUID NOT NULL REFERENCES sessions(id),
    used BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE TABLE IF NOT EXISTS rate_limits (
    bucket VARCHAR(80) PRIMARY KEY, window_end BIGINT NOT NULL, attempts INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS folders (
    id UUID PRIMARY KEY, owner_id UUID NOT NULL REFERENCES users(id),
    parent_id UUID REFERENCES folders(id), name VARCHAR(200) NOT NULL
);
CREATE TABLE IF NOT EXISTS audit_events (
    id UUID PRIMARY KEY, happened_at BIGINT NOT NULL, actor_id UUID, document_id UUID,
    owner_id UUID, link_id UUID, action VARCHAR(40) NOT NULL, outcome VARCHAR(20) NOT NULL
);
ALTER TABLE folders ADD COLUMN IF NOT EXISTS deleted BOOLEAN NOT NULL DEFAULT FALSE;
CREATE TABLE IF NOT EXISTS documents (
    id UUID PRIMARY KEY, owner_id UUID NOT NULL REFERENCES users(id),
    folder_id UUID REFERENCES folders(id), name VARCHAR(200) NOT NULL, size_bytes BIGINT NOT NULL,
    key_id VARCHAR(80) NOT NULL, wrapped_key BYTEA NOT NULL, key_nonce BYTEA NOT NULL,
    content_nonce BYTEA NOT NULL, deleted BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX IF NOT EXISTS documents_owner_folder ON documents(owner_id, folder_id, deleted);
CREATE INDEX IF NOT EXISTS folders_owner_parent ON folders(owner_id, parent_id, deleted);
CREATE TABLE IF NOT EXISTS document_grants (
    id UUID PRIMARY KEY, document_id UUID NOT NULL REFERENCES documents(id),
    recipient_email VARCHAR(254) NOT NULL, recipient_id UUID REFERENCES users(id),
    permission VARCHAR(10) NOT NULL CHECK (permission IN ('VIEW','DOWNLOAD')),
    UNIQUE(document_id, recipient_email)
);
CREATE INDEX IF NOT EXISTS grants_recipient ON document_grants(recipient_id, document_id);
CREATE TABLE IF NOT EXISTS share_links (
    id UUID PRIMARY KEY, document_id UUID NOT NULL REFERENCES documents(id),
    token_hash CHAR(64) NOT NULL UNIQUE,
    permission VARCHAR(10) NOT NULL CHECK (permission IN ('VIEW','DOWNLOAD')),
    expires_at BIGINT NOT NULL, revoked BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE INDEX IF NOT EXISTS share_links_document ON share_links(document_id);
CREATE INDEX IF NOT EXISTS audit_document ON audit_events(document_id, happened_at);
