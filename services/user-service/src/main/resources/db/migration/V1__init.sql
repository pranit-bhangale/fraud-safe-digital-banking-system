-- User Service Consolidated Initial Schema (V1): Users & RBAC in Strict BCNF

-- 1. Registered Users
CREATE TABLE IF NOT EXISTS users
(
    id         UUID         NOT NULL,
    username   VARCHAR(50)  NOT NULL,
    password   VARCHAR(255) NOT NULL,
    email      VARCHAR(255) NOT NULL,
    first_name VARCHAR(100) NOT NULL,
    last_name  VARCHAR(100) NOT NULL,
    version    BIGINT       NOT NULL DEFAULT 0,

    CONSTRAINT pk_users
        PRIMARY KEY (id),

    CONSTRAINT uq_users_username
        UNIQUE (username),

    CONSTRAINT uq_users_email
        UNIQUE (email),

    CONSTRAINT ck_users_username_not_blank
        CHECK (length(btrim(username)) > 0),

    CONSTRAINT ck_users_password_not_blank
        CHECK (length(btrim(password)) > 0),

    CONSTRAINT ck_users_email_not_blank
        CHECK (length(btrim(email)) > 0),

    CONSTRAINT ck_users_first_name_not_blank
        CHECK (length(btrim(first_name)) > 0),

    CONSTRAINT ck_users_last_name_not_blank
        CHECK (length(btrim(last_name)) > 0),

    CONSTRAINT ck_users_version_non_negative
        CHECK (version >= 0)
);

CREATE INDEX IF NOT EXISTS idx_users_username
    ON users(username);

CREATE INDEX IF NOT EXISTS idx_users_email
    ON users(email);

COMMENT ON TABLE users
    IS 'Stores registered digital banking users';
COMMENT ON COLUMN users.id
    IS 'Primary key generated as UUID';
COMMENT ON COLUMN users.password
    IS 'Stores BCrypt or Argon2 encoded password hash';
COMMENT ON COLUMN users.version
    IS 'Optimistic locking version';

-- 2. Roles (Normalized RBAC Reference Table)
CREATE TABLE IF NOT EXISTS roles
(
    id          SMALLINT                 NOT NULL,
    name        VARCHAR(20)              NOT NULL,
    description VARCHAR(100),
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT pk_roles PRIMARY KEY (id),
    CONSTRAINT uq_roles_name UNIQUE (name),
    CONSTRAINT ck_roles_name CHECK (name IN ('ADMIN', 'MANAGER', 'CUSTOMER'))
);

INSERT INTO roles (id, name, description)
VALUES
    (1, 'ADMIN', 'System Administrator with full management and audit privileges'),
    (2, 'MANAGER', 'Bank Branch Manager with operational review and override authority'),
    (3, 'CUSTOMER', 'Standard Banking Customer with personal account and transfer access')
ON CONFLICT (id) DO NOTHING;

-- 3. User-Role Mapping Table
CREATE TABLE IF NOT EXISTS user_roles
(
    user_id     UUID                     NOT NULL,
    role_id     SMALLINT                 NOT NULL,
    assigned_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT pk_user_roles PRIMARY KEY (user_id, role_id),
    CONSTRAINT fk_user_roles_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_user_roles_role FOREIGN KEY (role_id) REFERENCES roles (id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_user_roles_role_id
    ON user_roles(role_id);
