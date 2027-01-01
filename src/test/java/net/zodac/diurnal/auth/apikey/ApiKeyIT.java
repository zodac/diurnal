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

import static io.restassured.RestAssured.given;
import static net.zodac.diurnal.http.HttpStatusCodes.CREATED;
import static net.zodac.diurnal.http.HttpStatusCodes.FORBIDDEN;
import static net.zodac.diurnal.http.HttpStatusCodes.FOUND;
import static net.zodac.diurnal.http.HttpStatusCodes.NOT_FOUND;
import static net.zodac.diurnal.http.HttpStatusCodes.NO_CONTENT;
import static net.zodac.diurnal.http.HttpStatusCodes.OK;
import static net.zodac.diurnal.http.HttpStatusCodes.UNAUTHORIZED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.notNullValue;

import io.quarkus.test.junit.QuarkusTest;
import io.restassured.http.ContentType;
import io.restassured.specification.RequestSpecification;
import jakarta.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import net.zodac.diurnal.IntegrationTestBase;
import net.zodac.diurnal.auth.session.Session;
import net.zodac.diurnal.auth.session.SessionStore;
import net.zodac.diurnal.auth.session.SessionTokens;
import net.zodac.diurnal.user.Role;
import net.zodac.diurnal.user.User;
import org.junit.jupiter.api.Test;

/**
 * Integration tests for API keys end to end: making, replacing and deleting one on both surfaces, what it opens, and what it is refused.
 */
@QuarkusTest
@SuppressWarnings("NullAway.Init") // fields populated in createDbState(), called from the base @BeforeEach
class ApiKeyIT extends IntegrationTestBase {

    private static final String API_KEY_PATH = "/api/v1/users/me/api-key";
    private static final String INTERNAL_PATH = "/internal/settings/api-key";
    private static final String EXPORT_PATH = "/api/v1/data/export";
    private static final String ME_PATH = "/api/v1/users/me";

    @Inject
    private SessionStore sessionStore;

    private User user;
    private User admin;

    @Override
    protected void createDbState() {
        user = newUser("api-key@lt.test", "API Key User");
        admin = newUser("api-key-admin@lt.test", "API Key Admin", Role.ADMIN.storageValue());
    }

    @Test
    void key_opensTheExportAsItsOwner() {
        final String key = createKey(user);

        bearer(key).get(EXPORT_PATH)
            .then().statusCode(OK)
            .contentType("application/zip");
        bearer(key).get(ME_PATH)
            .then().statusCode(OK)
            .body("email", equalTo(user.email));
    }

    @Test
    void key_worksForAnAccountWithNoPassword() {
        runInTx(() -> {
            final User oidcUser = User.findById(user.id);
            oidcUser.passwordHash = null; // NOPMD: NullAssignment - seeding a password-less OIDC-only account
            oidcUser.oidcIssuer = "https://diurnal.example.com";
            oidcUser.oidcSubject = "api-key-subject";
        });

        bearer(createKey(user)).get(EXPORT_PATH)
            .then().statusCode(OK);
    }

    @Test
    void key_outlivesEverySessionTimeout() {
        final String key = createKey(user);
        freezeInstant(clock.now().plus(Duration.ofDays(3650L)), ZoneId.of("UTC"));

        bearer(key).get(ME_PATH)
            .then().statusCode(OK);
    }

    @Test
    void key_isNeverStoredInTheClear() {
        final String key = createKey(user);

        runInTx(() -> {
            final ApiKey stored = ApiKey.findById(user.id);
            assertThat(stored.keyHash)
                .as("The key must be resolved through its hash")
                .isEqualTo(SessionTokens.hash(key));
            assertThat(new String(stored.keyEncrypted, StandardCharsets.ISO_8859_1))
                .as("The readable copy must be sealed, not the key itself")
                .doesNotContain(key);
        });
    }

    @Test
    void unknownKey_isUnauthorized() {
        bearer("diurnal_not-a-real-key").get(ME_PATH)
            .then().statusCode(UNAUTHORIZED);
    }

    @Test
    void create_replacesThePreviousKey() {
        final String first = createKey(user);
        final String second = createKey(user);

        bearer(first).get(ME_PATH)
            .then().statusCode(UNAUTHORIZED);
        bearer(second).get(ME_PATH)
            .then().statusCode(OK);
    }

    @Test
    void create_simultaneously_leavesExactlyOneKey() {
        final String token = session(user);
        final Runnable create = () -> bearer(token).post(API_KEY_PATH)
            .then().statusCode(CREATED);
        runSimultaneously(create, create);

        runInTx(() -> assertThat(ApiKey.count("userId", user.id))
            .as("Racing requests must both succeed and leave one key")
            .isOne());
    }

    @Test
    void details_returnTheKeyToItsOwner() {
        bearer(session(user)).get(API_KEY_PATH)
            .then().statusCode(NOT_FOUND);

        final String key = createKey(user);
        bearer(session(user)).get(API_KEY_PATH)
            .then().statusCode(OK)
            .body("createdAt", notNullValue())
            .body("key", equalTo(key));
        bearer(session(admin)).get(API_KEY_PATH)
            .then().statusCode(NOT_FOUND);
    }

    @Test
    void delete_stopsTheKeyWorking() {
        final String key = createKey(user);

        bearer(session(user)).delete(API_KEY_PATH)
            .then().statusCode(NO_CONTENT);
        bearer(key).get(ME_PATH)
            .then().statusCode(UNAUTHORIZED);
        bearer(session(user)).delete(API_KEY_PATH)
            .then().statusCode(NOT_FOUND);
    }

    @Test
    void anonymous_isUnauthorized() {
        given().post(API_KEY_PATH)
            .then().statusCode(UNAUTHORIZED);
    }

    @Test
    void key_cannotManageCredentials() {
        final String key = createKey(user);

        bearer(key).post(API_KEY_PATH)
            .then().statusCode(FORBIDDEN);
        bearer(key).delete(API_KEY_PATH)
            .then().statusCode(FORBIDDEN);
        bearer(key).post("/api/v1/auth/revoke")
            .then().statusCode(FORBIDDEN);
        bearer(key).post("/api/v1/auth/logout")
            .then().statusCode(FORBIDDEN);
        bearer(key).contentType(ContentType.JSON)
            .body("{\"currentPassword\":\"" + TEST_PASSWORD + "\",\"newPassword\":\"another password\"}")
            .put("/api/v1/users/me/password")
            .then().statusCode(FORBIDDEN);

        bearer(key).get(ME_PATH)
            .then().statusCode(OK);
    }

    @Test
    void administratorsKey_cannotReachTheAdminApi() {
        final String key = createKey(admin);

        bearer(key).get("/api/v1/admin/users")
            .then().statusCode(FORBIDDEN);
        bearer(session(admin)).get("/api/v1/admin/users")
            .then().statusCode(OK);
    }

    @Test
    void key_cannotOpenTheWebUi() {
        final String key = createKey(user);

        bearer(key).redirects().follow(false).get("/settings")
            .then().statusCode(FOUND);
        bearer(key).redirects().follow(false).post(INTERNAL_PATH)
            .then().statusCode(FOUND);
        given().cookie("diurnal_session", key).redirects().follow(false).get("/")
            .then().statusCode(FOUND);
    }

    @Test
    void logOutEverywhere_leavesTheKeyWorking() {
        final String key = createKey(user);

        bearer(session(user)).post("/api/v1/auth/revoke")
            .then().statusCode(NO_CONTENT);
        bearer(key).get(ME_PATH)
            .then().statusCode(OK);
    }

    @Test
    void deletingTheAccount_deletesItsKey() {
        final String key = createKey(user);

        bearer(session(admin)).delete("/api/v1/admin/users/" + user.id)
            .then().statusCode(NO_CONTENT);
        bearer(key).get(ME_PATH)
            .then().statusCode(UNAUTHORIZED);
    }

    @Test
    void settingsPage_makesShowsHiddenAndDeletesTheKey() {
        final String token = session(user);
        web(token).get("/settings")
            .then().statusCode(OK)
            .body(containsString("Lets a script use the API as you."));

        final String key = web(token).post(INTERNAL_PATH)
            .then().statusCode(OK)
            .body(containsString("Created on 15 Jun 2026"))
            .extract().htmlPath().getString("**.find { it.@id == 'api-key-value' }.@value");
        bearer(key).get(ME_PATH)
            .then().statusCode(OK);

        web(token).get("/settings")
            .then().statusCode(OK)
            .body(containsString("Created on 15 Jun 2026"))
            .body("**.find { it.@id == 'api-key-value' }.@type", equalTo("password"))
            .body("**.find { it.@id == 'api-key-value' }.@value", equalTo(key));

        web(token).delete(INTERNAL_PATH)
            .then().statusCode(OK)
            .body(containsString("Lets a script use the API as you."));
        bearer(key).get(ME_PATH)
            .then().statusCode(UNAUTHORIZED);
    }

    private String createKey(final User owner) {
        return bearer(session(owner)).post(API_KEY_PATH)
            .then().statusCode(CREATED)
            .extract().path("key");
    }

    private String session(final User owner) {
        final Instant now = clock.now();
        return sessionStore.create(owner, Session.AUTH_SOURCE_PASSWORD, null, null, now);
    }

    private static RequestSpecification bearer(final String token) {
        return given().header("Authorization", "Bearer " + token);
    }

    private static RequestSpecification web(final String token) {
        return given().cookie("diurnal_session", token);
    }
}
