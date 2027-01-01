/*
 * BSD Zero Clause License
 *
 * Copyright (c) 2026-2027 zodac.net
 *
 * Permission to use, copy, modify, and/or distribute this software for any
 * purpose with or without fee is hereby granted.
 *
 * THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
 * WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
 * MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR ANY
 * SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
 * WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
 * ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF OR
 * IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.
 */

package net.zodac.diurnal.openapi;

import jakarta.ws.rs.core.Application;
import org.eclipse.microprofile.openapi.annotations.OpenAPIDefinition;
import org.eclipse.microprofile.openapi.annotations.enums.SecuritySchemeType;
import org.eclipse.microprofile.openapi.annotations.info.Contact;
import org.eclipse.microprofile.openapi.annotations.info.Info;
import org.eclipse.microprofile.openapi.annotations.info.License;
import org.eclipse.microprofile.openapi.annotations.security.SecurityScheme;

/**
 * Document-level OpenAPI metadata for the Diurnal API: the {@link Info} block plus the single HTTP authentication scheme that Swagger UI's
 * "Authorize" dialog offers.
 *
 * <p>
 * One scheme, {@code BearerAuth}, is declared so the docs (and "Try it out") can authenticate. It carries either of two credentials:
 * <ul>
 *   <li>an opaque session token obtained from {@code POST /api/v1/auth/login}, sent
 *       as {@code Authorization: Bearer <token>}; revoked by {@code POST /api/v1/auth/logout} (this token) or
 *       {@code POST /api/v1/auth/revoke} (every session for the account);</li>
 *   <li>an API key, made on the Settings page or by {@code POST /api/v1/users/me/api-key}. It does not expire, opens only its owner's own data (never
 *       the admin endpoints), and is refused by the operations that manage credentials.</li>
 * </ul>
 *
 * <p>
 * HTTP Basic is deliberately NOT offered: it would run Argon2id on every {@code /api/*} request carrying a Basic header — an unthrottled
 * password-guessing and CPU/memory-exhaustion surface. The API authenticates with a Bearer token alone (a cheap hashed-index lookup, no
 * per-request hashing).
 *
 * <p>
 * Declaring it here (rather than via the {@code quarkus.smallrye-openapi.security-scheme} config) pins it to a plain HTTP bearer scheme instead of
 * the {@code openIdConnect} scheme SmallRye would otherwise auto-derive from the enabled OIDC extension. Operations opt in per-endpoint with
 * {@code @SecurityRequirement(name = "BearerAuth")} ({@code auto-add-security-requirement=false}).
 *
 * <p>
 * It is an otherwise-empty JAX-RS {@link Application}, purely to give these document-level annotations a home SmallRye reliably scans. With no
 * {@code @ApplicationPath} and no overridden {@code getClasses()}, it keeps the default {@code /} base path and does not restrict resource
 * scanning.
 *
 * <p>
 * The {@code version} declared below is only a build-time fallback: {@code PublicApiFilter} overwrites {@code info.version} with the authoritative
 * release version from the packaged {@code VERSION} file (the same source the footer uses), so it stays in step with the running release
 * automatically.
 *
 * <p>
 * The {@code license} and {@code contact} entries deliberately use a URL rather than an email address: a generated API document is a public
 * artefact, and a contact link to the issue tracker routes a consumer to the same place the README does. Security problems go through
 * {@code SECURITY.md} instead, never the issue tracker.
 */
@OpenAPIDefinition(
    info = @Info(
    title = "Diurnal API",
    version = "0.0.1",
    description = "The public REST API for Diurnal, a self-hosted daily habit tracker.",
    license = @License(name = "BSD Zero Clause License", url = "https://github.com/zodac/diurnal/blob/master/LICENSE"),
    contact = @Contact(name = "zodac", url = "https://github.com/zodac/diurnal/issues")
    )
)
@SecurityScheme(
    securitySchemeName = "BearerAuth",
    type = SecuritySchemeType.HTTP,
    scheme = "bearer",
    bearerFormat = "Opaque",
    description = "Sent as 'Authorization: Bearer <token>', where the token is a session token from POST /api/v1/auth/login, or an API key made "
    + "on the Settings page or by POST /api/v1/users/me/api-key. An API key does not expire, but cannot be used for the admin endpoints or to manage "
    + "passwords, sessions or the key itself."
)
public class DiurnalApiDefinition extends Application {
}
