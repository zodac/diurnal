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

package net.zodac.diurnal.auth;

import io.vertx.ext.web.RoutingContext;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.HeaderParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import net.zodac.diurnal.auth.apikey.SessionRequired;
import net.zodac.diurnal.auth.lockout.LockoutMessages;
import net.zodac.diurnal.auth.session.Session;
import net.zodac.diurnal.auth.session.SessionStore;
import net.zodac.diurnal.http.ClientAddress;
import net.zodac.diurnal.openapi.ApiErrorResponse;
import net.zodac.diurnal.time.AppClock;
import net.zodac.diurnal.user.CurrentUser;
import net.zodac.diurnal.user.Role;
import net.zodac.diurnal.user.User;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.security.SecurityRequirement;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;

/**
 * REST API authentication endpoints: register a new password user, exchange credentials for an opaque session token, and revoke the current
 * token ({@code /logout}) or every session for the account ({@code /revoke}).
 */
@Tag(name = "Auth", description = "Create an account and exchange credentials for a Bearer session token.")
@Path("/api/v1/auth")
@Produces(MediaType.APPLICATION_JSON)
@Consumes(MediaType.APPLICATION_JSON)
public class AuthResource {

    private static final Logger LOGGER = LogManager.getLogger(AuthResource.class);
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String SETUP_REQUIRED_MESSAGE = "The initial administrator account must be created via the setup page";

    private final AuthenticationService authenticationService;
    private final ClientAddress clientAddress;
    private final AppClock clock;
    private final CurrentUser currentUser;
    private final LocalRegistrationConfig localRegistrationConfig;
    private final PasswordAuthConfig passwordAuthConfig;
    private final RegistrationService registrationService;
    private final SessionStore sessionStore;

    /**
     * Injects the shared authentication and registration services, the session store, the current-user accessor, the relevant config views and the
     * application clock.
     *
     * @param authenticationService the shared credential-verification service
     * @param clientAddress the resolver for the requesting client's IP
     * @param clock the application clock for date-boundary logic
     * @param currentUser the current-user accessor
     * @param localRegistrationConfig the local-registration settings
     * @param passwordAuthConfig the password-auth settings
     * @param registrationService the shared registration service
     * @param sessionStore the session store used to mint and revoke session tokens
     */
    @Inject
    public AuthResource(final AuthenticationService authenticationService, final ClientAddress clientAddress, final AppClock clock,
        final CurrentUser currentUser, final LocalRegistrationConfig localRegistrationConfig, final PasswordAuthConfig passwordAuthConfig,
        final RegistrationService registrationService, final SessionStore sessionStore) {
        this.authenticationService = authenticationService;
        this.clientAddress = clientAddress;
        this.clock = clock;
        this.currentUser = currentUser;
        this.localRegistrationConfig = localRegistrationConfig;
        this.passwordAuthConfig = passwordAuthConfig;
        this.registrationService = registrationService;
        this.sessionStore = sessionStore;
    }

    /**
     * Registers a new password-based user, returning {@code 201} with a session token, or {@code 409} if the email exists. Returns {@code 404} when
     * password auth is disabled and {@code 403} when either registration is disabled or the initial account has not yet been created. The first
     * (administrator) account can never be created through this endpoint — it must be created locally via the web setup flow ({@code /welcome} →
     * {@code POST /register}), so an unauthenticated caller can never seize it. Validation and account creation go through the shared
     * {@link RegistrationService} the web form also calls, so the rules cannot diverge; the {@code PASSWORD_AUTH_ENABLED}/
     * {@code ENABLE_LOCAL_REGISTRATION} guards are enforced here too, so the API can never bypass them. Only LOCAL accounts are created here - an
     * OIDC account is provisioned by its own sign-in flow, which neither endpoint nor switch governs.
     */
    @POST
    @Path("/register")
    @Operation(
        summary = "Register a new user",
        description = "Creates an account and returns a Bearer session token for it. The initial administrator account cannot be created here — it "
        + "must be created locally through the setup page first."
    )
    @APIResponse(responseCode = "201", description = "The account was created; returns a Bearer session token and basic profile.",
        content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TokenResponse.class)))
    @APIResponse(responseCode = "400", description = "The email, display name or password is missing or invalid.")
    @APIResponse(responseCode = "403",
        description = "Registration is disabled, or the initial administrator account has not been created via the setup page yet.",
        content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = ApiErrorResponse.class)))
    @APIResponse(responseCode = "404", description = "Password-based authentication is disabled on this deployment.")
    @APIResponse(responseCode = "409", description = "The email is already registered.",
        content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = ApiErrorResponse.class)))
    @APIResponse(responseCode = "429",
        description = "Too many failed attempts; retry after the period in the Retry-After header.",
        content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = ApiErrorResponse.class)))
    public Response register(final @Nullable RegisterRequest request, @Context @Nullable final RoutingContext routingContext) {
        // Surface policy (deliberately different from the web form): the API can never create the first
        // (administrator) account — that must be done locally through the web setup flow
        // (/welcome → POST /register), so an unauthenticated caller cannot claim it. Shared
        // validation/creation rules live in RegistrationService.
        if (!passwordAuthConfig.enabled()) {
            return Response.status(Response.Status.NOT_FOUND).build();
        }
        if (User.count() == 0L) {
            LOGGER.warn("Refusing API registration before the initial account exists - it must be created via the setup page");
            return Response.status(Response.Status.FORBIDDEN)
                    .entity(new ApiErrorResponse(SETUP_REQUIRED_MESSAGE))
                    .build();
        }
        if (!localRegistrationConfig.enabled()) {
            return Response.status(Response.Status.FORBIDDEN)
                    .entity(new ApiErrorResponse("Registration is disabled"))
                    .build();
        }

        // No confirmPassword: an API client confirms the password on its own side.
        final RegistrationResult result = registrationService.register(
            request == null ? null : request.email(),
            request == null ? null : request.displayName(),
            request == null ? null : request.password(),
            null, clientAddress.of(routingContext), clock.now());

        return switch (result) {
            case final RegistrationResult.Success success -> {
                final User user = success.user();
                yield Response.status(Response.Status.CREATED)
                        .entity(new TokenResponse(newSession(user, routingContext), user.email, user.displayName))
                        .build();
            }
            case final RegistrationResult.LockedOut locked -> lockedResponse(locked.remaining());
            case final RegistrationResult.Invalid invalid -> Response.status(Response.Status.BAD_REQUEST)
                    .entity(new ApiErrorResponse(invalidMessage(invalid)))
                    .build();
            case final RegistrationResult.DuplicateEmail _ -> Response.status(Response.Status.CONFLICT)
                    .entity(new ApiErrorResponse("Email already registered"))
                    .build();
        };
    }

    private static String invalidMessage(final RegistrationResult.Invalid invalid) {
        final List<String> parts = new ArrayList<>();
        if (!invalid.missingFields().isEmpty()) {
            final String fields = invalid.missingFields().stream().map(RegistrationService::label).collect(Collectors.joining(", "));
            parts.add("Missing required fields: " + fields);
        }
        parts.addAll(invalid.errors().stream().map(RegistrationService::message).toList());
        return String.join(" ", parts);
    }

    /**
     * Validates credentials, returning {@code 200} with an opaque session token on success or {@code 401} otherwise. Returns {@code 429} (with a
     * {@code Retry-After} header) when the client is temporarily locked out after too many failed attempts — the response is otherwise
     * indistinguishable from a {@code 401} so a locked account is never disclosed.
     */
    @POST
    @Path("/login")
    @Operation(
        summary = "Log in and obtain a token",
        description = "Validates an email and password and returns an opaque Bearer session token for the Authorization header on later calls."
    )
    @APIResponse(responseCode = "200", description = "Credentials accepted; returns a Bearer session token and basic profile.",
        content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = TokenResponse.class)))
    @APIResponse(responseCode = "400",
        description = "The request body is missing the email/password or the email is malformed.")
    @APIResponse(responseCode = "401", description = "Invalid email or password.",
        content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = ApiErrorResponse.class)))
    @APIResponse(responseCode = "429",
        description = "Too many failed attempts; retry after the period in the Retry-After header.",
        content = @Content(mediaType = MediaType.APPLICATION_JSON, schema = @Schema(implementation = ApiErrorResponse.class)))
    public Response login(final @Nullable LoginRequest request, @Context @Nullable final RoutingContext routingContext) {
        // No bean validation: LoginRequest's constraints are @Schema attributes describing the published
        // document, never enforcement. The guard lives here so a 400 carries the shared ApiErrorResponse
        // body (@Valid would emit the framework's default violation report instead) and a missing body can
        // never reach authenticate() as a null (which would NPE into a 500).
        final String email = request == null ? null : request.email();
        final String password = request == null ? null : request.password();
        if (email == null || email.isBlank() || password == null || password.isBlank()) {
            return Response.status(Response.Status.BAD_REQUEST)
                    .entity(new ApiErrorResponse("Email and password are required"))
                    .build();
        }

        final String clientIp = clientAddress.of(routingContext);
        final Instant now = clock.now();
        LOGGER.debug("API login attempt from {} - forwarded headers: {}", clientIp, ClientAddress.forwardedSummary(routingContext));
        final LoginResult result = authenticationService.authenticate(email, password, clientIp, now);

        return switch (result) {
            case final LoginResult.Success success -> {
                final User user = success.user();
                LOGGER.debug("Successful API login: {}", user.email);
                yield Response.ok(new TokenResponse(newSession(user, routingContext), user.email, user.displayName)).build();
            }
            case final LoginResult.LockedOut locked -> lockedResponse(locked.remaining());
            case final LoginResult.InvalidCredentials _ -> Response.status(Response.Status.UNAUTHORIZED)
                    .entity(new ApiErrorResponse("Invalid email or password"))
                    .build();
        };
    }

    /**
     * Revokes the session token used to make this request, returning {@code 204}. A missing or malformed Authorization header is a no-op (still
     * {@code 204}); an unauthenticated request is challenged with {@code 401} before it reaches here.
     */
    @POST
    @Path("/logout")
    // Overrides the class-level JSON @Consumes: this endpoint takes no body, so any (or no)
    // Content-Type must be accepted rather than rejected with a 415 (same as /revoke).
    @Consumes(MediaType.WILDCARD)
    @RolesAllowed(Role.Values.USER_INTERNAL_VALUE)
    @SessionRequired
    @SecurityRequirement(name = "BearerAuth")
    @Operation(summary = "Log out", description = "Revokes the Bearer session token used to make this request.")
    @APIResponse(responseCode = "204", description = "The session token was revoked (a missing/malformed header is a no-op).")
    @APIResponse(responseCode = "401", description = "No valid session token was supplied.")
    @APIResponse(responseCode = "403", description = "The request was authenticated with an API key; this operation needs a session token.")
    public Response logout(@HeaderParam(HttpHeaders.AUTHORIZATION) @Nullable final String authorization) {
        if (authorization != null && authorization.startsWith(BEARER_PREFIX)) {
            sessionStore.revoke(authorization.substring(BEARER_PREFIX.length()).strip());
        }
        return Response.noContent().build();
    }

    /**
     * Revokes <strong>every</strong> session for the authenticated account — web logins and API tokens alike, including the token used to make this
     * request — returning {@code 204}. The account's API key is not a session, so it survives.
     *
     * <p>
     * The API twin of the Settings page's "Log out from everywhere": both call the same {@link SessionStore#revokeAllForUser(java.util.UUID)}, so the
     * semantics cannot diverge. Intended as the panic switch after a suspected token leak; the caller must log in again afterwards.
     */
    @POST
    @Path("/revoke")
    // Overrides the class-level JSON @Consumes: this endpoint takes no body, so any (or no)
    // Content-Type must be accepted rather than rejected with a 415.
    @Consumes(MediaType.WILDCARD)
    @RolesAllowed(Role.Values.USER_INTERNAL_VALUE)
    @SessionRequired
    @SecurityRequirement(name = "BearerAuth")
    @Operation(
        summary = "Revoke all sessions (log out from everywhere)",
        description = "Revokes EVERY session for the account — web logins and API tokens alike, including the token used to make this request. "
        + "Equivalent to the Settings page's 'Log out from everywhere'. All clients must re-authenticate afterwards. The account's API key is not a "
        + "session and keeps working; delete it separately."
    )
    @APIResponse(responseCode = "204", description = "Every session for the account was revoked, including this request's token.")
    @APIResponse(responseCode = "401", description = "No valid session token was supplied.")
    @APIResponse(responseCode = "403", description = "The request was authenticated with an API key; this operation needs a session token.")
    public Response revokeAllSessions() {
        final User user = currentUser.get();
        sessionStore.revokeAllForUser(user.id);
        LOGGER.info("All sessions revoked for user: {} (log out from everywhere)", user.email);
        return Response.noContent().build();
    }

    private String newSession(final User user, final @Nullable RoutingContext routingContext) {
        final String userAgent = routingContext == null ? null : routingContext.request().getHeader(HttpHeaders.USER_AGENT);
        return sessionStore.create(user, Session.AUTH_SOURCE_PASSWORD, userAgent, clientAddress.of(routingContext), clock.now());
    }

    // Shared by both the login and registration lockouts — the message is neutral across surfaces (one
    // shared per-IP counter feeds both), so there is a single 429 response builder.
    private static Response lockedResponse(final Duration remaining) {
        return Response.status(Response.Status.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, Math.max(1L, remaining.toSeconds()))
                .entity(new ApiErrorResponse(LockoutMessages.retryMessage(remaining)))
                .build();
    }
}
