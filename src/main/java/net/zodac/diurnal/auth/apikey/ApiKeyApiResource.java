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

import io.quarkus.security.Authenticated;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import net.zodac.diurnal.http.RollbackOnErrorStatus;
import net.zodac.diurnal.openapi.responses.UnauthenticatedApiResponse;
import net.zodac.diurnal.user.CurrentUser;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

/**
 * REST API endpoints for the authenticated user's own API key - the API twin of the Settings page's API key row, over the same
 * {@link ApiKeyService}.
 */
@Tag(name = "API key", description = "The authenticated user's API key, for scripts that call this API unattended.")
@Path("/api/v1/users/me/api-key")
@Authenticated
@Produces(MediaType.APPLICATION_JSON)
@RollbackOnErrorStatus
public class ApiKeyApiResource {

    private final ApiKeyService apiKeyService;
    private final CurrentUser currentUser;

    /**
     * Injects the shared API key service and the current-user accessor.
     *
     * @param apiKeyService the shared API key service
     * @param currentUser   the current-user accessor
     */
    @Inject
    public ApiKeyApiResource(final ApiKeyService apiKeyService, final CurrentUser currentUser) {
        this.apiKeyService = apiKeyService;
        this.currentUser = currentUser;
    }

    /**
     * Returns the caller's API key.
     *
     * @return the key, or {@code 404}
     */
    @GET
    @Operation(
        summary = "Get the API key",
        description = "Returns the account's API key and when it was made.")
    @SecurityRequirement(name = "BearerAuth")
    @APIResponse(responseCode = "200", description = "The API key.",
        content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = ApiKeyDetails.class)))
    @UnauthenticatedApiResponse
    @APIResponse(responseCode = "404", description = "The account has no API key.")
    public Response details() {
        return apiKeyService.find(currentUser.get())
            .map(details -> Response.ok(details).build())
            .orElseGet(() -> Response.status(Response.Status.NOT_FOUND).build());
    }

    /**
     * Makes a new API key, replacing any previous one.
     *
     * @return {@code 201} with the new key
     */
    @POST
    @Consumes(MediaType.WILDCARD)
    @SessionRequired
    @Transactional
    @Operation(
        summary = "Create or replace the API key",
        description = "Makes a new API key and returns it. Any previous key stops working immediately. The key does not "
        + "expire, and logging out from everywhere does not remove it.")
    @SecurityRequirement(name = "BearerAuth")
    @APIResponse(responseCode = "201", description = "The new API key.",
        content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = ApiKeyDetails.class)))
    @UnauthenticatedApiResponse
    @APIResponse(responseCode = "403", description = "The request was authenticated with an API key; this operation needs a session token.")
    public Response create() {
        return Response.status(Response.Status.CREATED).entity(apiKeyService.issue(currentUser.get())).build();
    }

    /**
     * Deletes the caller's API key.
     *
     * @return {@code 204}, or {@code 404} when there was none
     */
    @DELETE
    @SessionRequired
    @Transactional
    @Operation(summary = "Delete the API key", description = "Deletes the account's API key, which stops working immediately.")
    @SecurityRequirement(name = "BearerAuth")
    @APIResponse(responseCode = "204", description = "The API key was deleted.")
    @UnauthenticatedApiResponse
    @APIResponse(responseCode = "403", description = "The request was authenticated with an API key; this operation needs a session token.")
    @APIResponse(responseCode = "404", description = "The account has no API key.")
    public Response delete() {
        final Response.Status status = apiKeyService.delete(currentUser.get()) ? Response.Status.NO_CONTENT : Response.Status.NOT_FOUND;
        return Response.status(status).build();
    }
}
