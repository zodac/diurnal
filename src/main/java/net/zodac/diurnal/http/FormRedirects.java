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

import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.net.URI;

/**
 * Answers a native form {@code POST} whose next page may be on another origin, namely the identity provider.
 *
 * <p>
 * A {@code 303} cannot be used for these. The app's {@code Content-Security-Policy} carries {@code form-action 'self'}, and Chromium applies that
 * directive to every redirect following a form submission, not only to the form's own target. A chain that leaves the origin at any hop (including
 * {@code /login} auto-redirecting into the OIDC flow) is therefore blocked, leaving the user on the old page even though the {@code POST} was already
 * processed. A {@code Refresh} header ends the submission with a {@code 200} and starts an ordinary navigation instead, which the directive does not
 * govern, so the policy needs no exception naming the provider (or any further host the provider itself forwards to).
 */
public final class FormRedirects {

    private static final String IMMEDIATE_REFRESH_PREFIX = "0;url=";

    private FormRedirects() {

    }

    /**
     * Builds an empty page that immediately navigates the browser to the target as a new navigation, detached from the form submission.
     *
     * @param target the URL to navigate to, on any origin
     * @return the response builder, for the caller to add cookies to
     */
    public static Response.ResponseBuilder navigateTo(final URI target) {
        return Response.ok("", MediaType.TEXT_HTML_TYPE)
            .header(HttpHeader.REFRESH.headerName(), IMMEDIATE_REFRESH_PREFIX + target);
    }
}
