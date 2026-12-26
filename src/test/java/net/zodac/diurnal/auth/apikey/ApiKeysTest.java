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

import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link ApiKeys}: minting a key, and recognising one only where a key applies.
 */
class ApiKeysTest {

    private static final String API_PATH = "/api/v1/data/export";
    private static final String KEY = "diurnal_a-key";

    @Test
    void generate_isPrefixedAndCarriesFullToken() {
        assertThat(ApiKeys.generate())
            .as("A key must be the recognisable prefix followed by a 43-character token")
            .startsWith("diurnal_")
            .hasSize("diurnal_".length() + 43);
    }

    @Test
    void generate_isDistinctEachCall() {
        assertThat(ApiKeys.generate())
            .as("Each key must be unique")
            .isNotEqualTo(ApiKeys.generate());
    }

    @Test
    void fromRequest_keyOnThePublicApi_isReturned() {
        assertThat(ApiKeys.fromRequest(API_PATH, "Bearer " + KEY))
            .as("A key sent to the public API must be recognised")
            .isEqualTo(KEY);
    }

    @Test
    void fromRequest_keyWithSurroundingWhitespace_isStripped() {
        assertThat(ApiKeys.fromRequest(API_PATH, "Bearer  " + KEY + " "))
            .as("Whitespace around the key must be ignored")
            .isEqualTo(KEY);
    }

    @Test
    void fromRequest_noHeader_isNull() {
        assertThat(ApiKeys.fromRequest(API_PATH, null))
            .as("A request without an Authorization header carries no key")
            .isNull();
    }

    @Test
    void fromRequest_keyOutsideThePublicApi_isNull() {
        assertThat(ApiKeys.fromRequest("/internal/settings/api-key", "Bearer " + KEY))
            .as("A key must never be recognised outside /api/v1")
            .isNull();
    }

    @Test
    void fromRequest_otherScheme_isNull() {
        assertThat(ApiKeys.fromRequest(API_PATH, "Digest " + KEY))
            .as("Only the Bearer scheme carries a key")
            .isNull();
    }

    @Test
    void fromRequest_sessionToken_isNull() {
        assertThat(ApiKeys.fromRequest(API_PATH, "Bearer a-session-token"))
            .as("A session token must be left for the session mechanism")
            .isNull();
    }
}
