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

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.zodac.diurnal.note.crypto.Aes256Gcm;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link ApiKeySeal}: the round trip, and what a sealed key is bound to.
 */
class ApiKeySealTest {

    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID SOMEBODY_ELSE = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final String KEY = "diurnal_a-key";

    private final byte[] dataKey = Aes256Gcm.randomKey();

    @Test
    void open_returnsTheSealedKey() {
        assertThat(ApiKeySeal.open(dataKey, OWNER, ApiKeySeal.seal(dataKey, OWNER, KEY)))
            .as("A sealed key must open to exactly what was sealed")
            .contains(KEY);
    }

    @Test
    void open_withAnotherDataKey_isEmpty() {
        assertThat(ApiKeySeal.open(Aes256Gcm.randomKey(), OWNER, ApiKeySeal.seal(dataKey, OWNER, KEY)))
            .as("Another data key must not open it")
            .isEmpty();
    }

    @Test
    void open_forAnotherOwner_isEmpty() {
        assertThat(ApiKeySeal.open(dataKey, SOMEBODY_ELSE, ApiKeySeal.seal(dataKey, OWNER, KEY)))
            .as("A key moved to another account's row must not open")
            .isEmpty();
    }

    @Test
    void seal_isBoundToItsPurpose() {
        final byte[] ownerOnly = OWNER.toString().getBytes(StandardCharsets.UTF_8);
        assertThat(Aes256Gcm.open(dataKey, ApiKeySeal.seal(dataKey, OWNER, KEY), ownerOnly))
            .as("The seal must be bound to being an API key, not to the owner alone")
            .isEmpty();
    }
}
