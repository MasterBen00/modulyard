-- Company sign-in for services that speak SAML 2.0.
ALTER TABLE platform.sso ADD COLUMN kind text NOT NULL DEFAULT 'OIDC' CHECK (kind IN ('OIDC', 'SAML')),
    -- Where the service describes itself, or null when an owner pasted the description.
    ADD COLUMN saml_metadata text,
    ADD COLUMN saml_address text,
    ADD COLUMN saml_certificates text[] NOT NULL DEFAULT '{}',
    ADD COLUMN saml_read_at timestamptz;
ALTER TABLE platform.sso DROP CONSTRAINT sso_check,
    ADD CONSTRAINT sso_check CHECK (NOT active OR issuer IS NOT NULL AND CASE kind WHEN 'OIDC' THEN client_id IS NOT NULL AND sealed IS NOT NULL ELSE saml_address IS NOT NULL AND cardinality(saml_certificates) > 0 END);
-- What the service said, checked, until the browser that asked comes for it.
ALTER TABLE platform.sso_try ADD COLUMN answer jsonb;
