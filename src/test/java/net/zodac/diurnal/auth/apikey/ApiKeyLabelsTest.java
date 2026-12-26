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

import java.time.Instant;
import java.time.ZoneId;
import net.zodac.diurnal.user.Language;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link ApiKeyLabels}.
 */
class ApiKeyLabelsTest {

    private static final Instant LATE_EVENING_UTC = Instant.parse("2026-06-15T23:30:00Z");

    @Test
    void createdOn_isTheDayInTheViewersTimezone() {
        assertThat(ApiKeyLabels.createdOn(LATE_EVENING_UTC, ZoneId.of("Pacific/Auckland"), Language.ENGLISH_GB))
            .as("The date must be the viewer's own day, not the UTC one")
            .isEqualTo("16 Jun 2026");
    }

    @Test
    void createdOn_usesTheLanguagesOwnDigits() {
        assertThat(ApiKeyLabels.createdOn(LATE_EVENING_UTC, ZoneId.of("UTC"), Language.ARABIC))
            .as("Arabic must render its own digit glyphs")
            .contains("٢٠٢٦")
            .doesNotContain("2026");
    }
}
