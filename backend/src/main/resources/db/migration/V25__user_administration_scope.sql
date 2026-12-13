ALTER TABLE access_token
    DROP CONSTRAINT access_token_scope_check,
    ADD CONSTRAINT access_token_scope_check
        CHECK (scope IN ('READ_ONLY', 'PORTFOLIO_WRITE', 'CATALOG_WRITE', 'USER_ADMIN'));
