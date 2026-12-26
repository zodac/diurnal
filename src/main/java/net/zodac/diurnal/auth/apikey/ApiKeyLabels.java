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

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import net.zodac.diurnal.user.Language;

/**
 * Words an API key's creation date for the Settings page, which renders it both in the full page and in the row the key's own endpoints re-render.
 */
public final class ApiKeyLabels {

    private ApiKeyLabels() {

    }

    /**
     * Formats the day a key was made.
     *
     * @param createdAt when the key was made
     * @param zone      the viewer's timezone
     * @param language  the viewer's language
     * @return the date, in the language's own field order and digits
     */
    public static String createdOn(final Instant createdAt, final ZoneId zone, final Language language) {
        return language.localizeNumerals(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(language.locale()))
            .format(createdAt.atZone(zone));
    }
}
