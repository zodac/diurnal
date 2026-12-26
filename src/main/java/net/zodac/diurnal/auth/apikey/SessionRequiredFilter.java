/*
 * BSD Zero Clause License
 *
 * Copyright (c) 2026-2026 zodac.net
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

package net.zodac.diurnal.auth.apikey;

import io.quarkus.security.identity.SecurityIdentity;
import jakarta.inject.Inject;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import net.zodac.diurnal.openapi.ApiErrorResponse;

/**
 * Refuses an API key on every operation marked {@link SessionRequired}.
 */
@Provider
@SessionRequired
public class SessionRequiredFilter implements ContainerRequestFilter {

    private final SecurityIdentity identity;

    /**
     * Injects the current request's security identity.
     *
     * @param identity the authenticated caller's security identity
     */
    @Inject
    public SessionRequiredFilter(final SecurityIdentity identity) {
        this.identity = identity;
    }

    @Override
    public void filter(final ContainerRequestContext requestContext) {
        if (ApiKeyIdentities.isApiKey(identity)) {
            requestContext.abortWith(Response.status(Response.Status.FORBIDDEN)
                .type(MediaType.APPLICATION_JSON_TYPE)
                .entity(new ApiErrorResponse("An API key cannot be used for this operation; use a session token"))
                .build());
        }
    }
}
