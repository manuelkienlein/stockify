package de.stockify.auth;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** Endpoints without a declaration are unavailable to personal tokens. */
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.METHOD})
public @interface TokenAccess {
    enum Area { IDENTITY, READ, PORTFOLIO, CATALOG, USERS }
    Area value();
}
