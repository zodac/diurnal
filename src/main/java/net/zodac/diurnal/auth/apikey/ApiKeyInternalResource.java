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

import io.quarkus.qute.Location;
import io.quarkus.qute.Template;
import io.quarkus.qute.i18n.MessageBundles;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import net.zodac.diurnal.http.RollbackOnErrorStatus;
import net.zodac.diurnal.time.AppClock;
import net.zodac.diurnal.user.CurrentUser;
import net.zodac.diurnal.user.Language;
import net.zodac.diurnal.user.Role;
import net.zodac.diurnal.user.User;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/**
 * The web UI's internal endpoints for the Settings page's API key row. Each answers with the row re-rendered in its new state.
 */
@Path("/internal/settings/api-key")
@RolesAllowed(Role.Values.USER_INTERNAL_VALUE)
@Produces(MediaType.TEXT_HTML)
@RollbackOnErrorStatus
@Schema(hidden = true)
public class ApiKeyInternalResource {

    private final ApiKeyService apiKeyService;
    private final AppClock clock;
    private final CurrentUser currentUser;
    private final Template panelTemplate;

    /**
     * Injects the shared API key service, the clock, the current-user accessor and the row's template.
     *
     * @param apiKeyService the shared API key service
     * @param clock         the application clock, for the timezone the creation date is shown in
     * @param currentUser   the current-user accessor
     * @param panelTemplate the API key row partial template
     */
    @Inject
    public ApiKeyInternalResource(final ApiKeyService apiKeyService, final AppClock clock, final CurrentUser currentUser,
        @Location("partials/api-key-panel") final Template panelTemplate) {
        this.apiKeyService = apiKeyService;
        this.clock = clock;
        this.currentUser = currentUser;
        this.panelTemplate = panelTemplate;
    }

    /**
     * Makes a new API key, replacing any previous one.
     *
     * @return the rendered row
     */
    @POST
    @Transactional
    public Response create() {
        final User user = currentUser.get();
        return panel(user, apiKeyService.issue(user));
    }

    /**
     * Deletes the API key. Surface policy: deleting a key that is already gone is not an error here, since the row shows what was asked for.
     *
     * @return the rendered row
     */
    @DELETE
    @Transactional
    public Response delete() {
        final User user = currentUser.get();
        apiKeyService.delete(user);
        return panel(user, null);
    }

    private Response panel(final User user, final @Nullable ApiKeyDetails details) {
        final String created = details == null
            ? null
            : ApiKeyLabels.createdOn(details.createdAt(), clock.zoneFor(user.timezone), Language.fromValue(user.language));
        return Response.ok(panelTemplate
            .data("apiKeyValue", details == null ? null : details.key(), "apiKeyCreated", created)
            .setAttribute(MessageBundles.ATTRIBUTE_LOCALE, user.locale())
            .render()).build();
    }
}
