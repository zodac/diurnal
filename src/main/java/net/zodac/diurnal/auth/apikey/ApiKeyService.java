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

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import net.zodac.diurnal.auth.session.SessionTokens;
import net.zodac.diurnal.note.NoteKeys;
import net.zodac.diurnal.time.AppClock;
import net.zodac.diurnal.user.User;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * The single owner of a user's API key - making, reading, replacing, deleting and resolving it - shared by the Settings page
 * ({@link ApiKeyInternalResource}) and the public API ({@link ApiKeyApiResource}).
 *
 * <p>
 * Works for every account, however it signs in. A key has no expiry: it stops working when it is replaced or deleted, or when its account is
 * deleted. Logging out from everywhere and changing the password deliberately leave it alone - both end sessions, and a nightly job that stops
 * because somebody signed out of their phone is a failure nobody is watching for.
 *
 * <p>
 * The key is stored sealed under the owner's data key, the same one their notes are sealed under, so it can be shown to them again while a copy of
 * the database alone reveals nothing. It must never reach the application log.
 *
 * <p>
 * The two writes assume the caller's transaction is active. {@link #resolve(String)} must NOT be given one, for the reason
 * {@code PostgresSessionStore} sets out: the account it loads has to survive into the request that follows.
 */
@ApplicationScoped
public class ApiKeyService {

    private static final Logger LOGGER = LogManager.getLogger(ApiKeyService.class);

    private final AppClock clock;
    private final NoteKeys noteKeys;

    /**
     * Injects the application clock and the data key service.
     *
     * @param clock    the application clock, for the creation stamp
     * @param noteKeys the service that opens the data key an API key is sealed under
     */
    @Inject
    public ApiKeyService(final AppClock clock, final NoteKeys noteKeys) {
        this.clock = clock;
        this.noteKeys = noteKeys;
    }

    /**
     * Reads the user's current key.
     *
     * @param user the owning user
     * @return the key, or empty when the user has none
     */
    public Optional<ApiKeyDetails> find(final User user) {
        return ApiKey.<ApiKey>findByIdOptional(user.id)
            .map(stored -> new ApiKeyDetails(
                noteKeys.forUser(user.id).flatMap(dataKey -> ApiKeySeal.open(dataKey, user.id, stored.keyEncrypted)).orElse(null),
                stored.createdAt));
    }

    /**
     * Makes a new key for the user, replacing (and so revoking) any previous one.
     *
     * @param user the owning user
     * @return the new key
     */
    public ApiKeyDetails issue(final User user) {
        // Two simultaneous requests would otherwise both find nothing to delete and collide on the insert. Locking the owner makes them queue.
        User.findById(user.id, LockModeType.PESSIMISTIC_WRITE);
        final boolean replaced = ApiKey.deleteByUser(user.id);

        final byte[] dataKey = noteKeys.forUserCreatingIfAbsent(user.id)
            .orElseThrow(() -> new IllegalStateException("Unable to open the account's data key - check NOTE_ENCRYPTION_KEY"));
        final String rawKey = ApiKeys.generate();
        final ApiKey apiKey = new ApiKey();
        apiKey.userId = user.id;
        apiKey.keyHash = SessionTokens.hash(rawKey);
        apiKey.keyEncrypted = ApiKeySeal.seal(dataKey, user.id, rawKey);
        apiKey.createdAt = clock.now();
        apiKey.persist();

        LOGGER.info("API key {} for user: {}", replaced ? "replaced" : "created", user.email);
        return new ApiKeyDetails(rawKey, apiKey.createdAt);
    }

    /**
     * Deletes the user's key.
     *
     * @param user the owning user
     * @return whether the user had a key to delete
     */
    public boolean delete(final User user) {
        final boolean deleted = ApiKey.deleteByUser(user.id);
        if (deleted) {
            LOGGER.info("API key deleted for user: {}", user.email);
        }
        return deleted;
    }

    /**
     * Resolves a raw key to its owner.
     *
     * @param rawKey the key presented by the client
     * @return the owning user, or empty when the key is unknown
     */
    Optional<User> resolve(final String rawKey) {
        return ApiKey.findOwner(SessionTokens.hash(rawKey));
    }
}
