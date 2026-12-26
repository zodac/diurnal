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
import io.quarkus.security.runtime.QuarkusSecurityIdentity;
import net.zodac.diurnal.auth.session.UserIdentities;
import net.zodac.diurnal.user.User;

/**
 * Builds, and recognises, the {@link SecurityIdentity} of a request authenticated by an API key.
 *
 * <p>
 * It never carries the {@code admin} role, whoever the key belongs to. A key is long-lived and sits in a script's configuration, so what it opens is
 * limited to its owner's own data: an administrator's leaked key must not be able to delete other people's accounts.
 */
final class ApiKeyIdentities {

    private static final String API_KEY_ATTRIBUTE = "apiKey";

    private ApiKeyIdentities() {

    }

    /**
     * Builds the identity for the key's owner.
     *
     * @param user the key's owner
     * @return the identity
     */
    static SecurityIdentity of(final User user) {
        return QuarkusSecurityIdentity.builder(UserIdentities.withoutAdmin(user))
            .addAttribute(API_KEY_ATTRIBUTE, Boolean.TRUE)
            .build();
    }

    /**
     * Whether the identity was authenticated by an API key rather than a session.
     *
     * @param identity the identity to check
     * @return {@code true} for an API key
     */
    static boolean isApiKey(final SecurityIdentity identity) {
        return Boolean.TRUE.equals(identity.getAttribute(API_KEY_ATTRIBUTE));
    }
}
