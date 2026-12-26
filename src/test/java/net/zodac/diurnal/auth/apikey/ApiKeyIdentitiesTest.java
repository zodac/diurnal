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

import static org.assertj.core.api.Assertions.assertThat;

import io.quarkus.security.identity.SecurityIdentity;
import java.util.UUID;
import net.zodac.diurnal.auth.session.UserIdentities;
import net.zodac.diurnal.user.Role;
import net.zodac.diurnal.user.User;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link ApiKeyIdentities}: what a key's identity carries, and telling it apart from a session's.
 */
class ApiKeyIdentitiesTest {

    @Test
    void of_administrator_isGrantedOnlyTheUserRole() {
        assertThat(ApiKeyIdentities.of(administrator()).getRoles())
            .as("An administrator's key must not carry the admin role")
            .containsExactly(Role.USER.storageValue());
    }

    @Test
    void of_namesTheOwner() {
        final User user = administrator();
        final SecurityIdentity identity = ApiKeyIdentities.of(user);
        assertThat(identity.getPrincipal().getName())
            .as("The principal must be the owner's email")
            .isEqualTo(user.email);
        assertThat(identity.<String>getAttribute("userId"))
            .as("The owner's id must be carried for CurrentUser")
            .isEqualTo(user.id.toString());
    }

    @Test
    void isApiKey_keyIdentity_isTrue() {
        assertThat(ApiKeyIdentities.isApiKey(ApiKeyIdentities.of(administrator())))
            .as("A key's identity must be recognised as one")
            .isTrue();
    }

    @Test
    void isApiKey_sessionIdentity_isFalse() {
        assertThat(ApiKeyIdentities.isApiKey(UserIdentities.withoutAdmin(administrator())))
            .as("An identity not built from a key must not be taken for one")
            .isFalse();
    }

    private static User administrator() {
        final User user = new User();
        user.id = UUID.fromString("00000000-0000-0000-0000-000000000001");
        user.email = "key-owner@lt.test";
        user.displayName = "Key Owner";
        user.role = Role.ADMIN.storageValue();
        return user;
    }
}
