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

package net.zodac.diurnal.auth.apikey;

import io.quarkus.security.identity.request.BaseAuthenticationRequest;

/**
 * Carries a raw API key from {@link ApiKeyAuthMechanism} to {@link ApiKeyIdentityProvider}, so the blocking database lookup runs off the IO thread.
 */
public final class ApiKeyAuthenticationRequest extends BaseAuthenticationRequest {

    private final String key;

    private ApiKeyAuthenticationRequest(final String key) {
        super();
        this.key = key;
    }

    /**
     * Wraps the raw key presented by the client.
     *
     * @param key the raw API key
     * @return the authentication request to hand to the identity providers
     */
    public static ApiKeyAuthenticationRequest of(final String key) {
        return new ApiKeyAuthenticationRequest(key);
    }

    /**
     * The raw API key to resolve.
     *
     * @return the key
     */
    public String getKey() {
        return key;
    }
}
