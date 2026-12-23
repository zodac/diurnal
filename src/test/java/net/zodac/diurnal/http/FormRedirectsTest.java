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

package net.zodac.diurnal.http;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.net.URI;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link FormRedirects}: the response must end the form submission rather than redirect it, or the browser applies the
 * {@code form-action 'self'} policy to the target and blocks a cross-origin one.
 */
class FormRedirectsTest {

    @Test
    void navigateTo_crossOriginTarget_refreshesInsteadOfRedirecting() {
        try (final Response response = FormRedirects.navigateTo(URI.create("https://diurnal.example.com/logout?rd=1")).build()) {
            assertThat(response.getStatus())
                .as("a 3xx would continue the form submission, which the CSP blocks off-origin")
                .isEqualTo(HttpStatusCodes.OK);
            assertThat(response.getHeaderString("Refresh"))
                .as("the browser must navigate to the target immediately")
                .isEqualTo("0;url=https://diurnal.example.com/logout?rd=1");
            assertThat(response.getMediaType())
                .as("the empty page must be served as HTML")
                .isEqualTo(MediaType.TEXT_HTML_TYPE);
        }
    }
}
