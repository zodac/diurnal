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

import net.zodac.diurnal.auth.session.SessionTokens;
import org.jspecify.annotations.Nullable;

/**
 * Pure helpers for API keys: minting one, and recognising one on a request. Kept free of persistence and request state so the branching is unit
 * testable.
 */
final class ApiKeys {

    // Every key starts with this, so a key is told apart from a session token without a database lookup, and a leaked one is recognisable on sight.
    private static final String KEY_PREFIX = "diurnal_";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String API_PATH_PREFIX = "/api/v1/";

    private ApiKeys() {

    }

    /**
     * Mints a fresh key, carrying the same 256 bits of entropy as a session token.
     *
     * @return the raw key
     */
    static String generate() {
        return KEY_PREFIX + SessionTokens.generate();
    }

    /**
     * Reads the API key off a request. A key is only ever recognised on the public API, which is what stops one opening the web UI or its internal
     * endpoints: anywhere else it is just a Bearer value that matches no session.
     *
     * @param path          the request's normalised path
     * @param authorization the {@code Authorization} header, or {@code null} when absent
     * @return the raw key, or {@code null} when the request does not carry one that applies
     */
    @Nullable
    static String fromRequest(final String path, final @Nullable String authorization) {
        if (authorization == null || !path.startsWith(API_PATH_PREFIX) || !authorization.startsWith(BEARER_PREFIX)) {
            return null;
        }

        final String token = authorization.substring(BEARER_PREFIX.length()).strip();
        return token.startsWith(KEY_PREFIX) ? token : null;
    }
}
