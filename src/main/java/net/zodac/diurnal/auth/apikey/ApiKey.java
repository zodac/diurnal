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

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.zodac.diurnal.persistence.JpqlQuery;
import net.zodac.diurnal.persistence.QueryParameter;
import net.zodac.diurnal.user.User;

/**
 * One user's API key: the long-lived credential a script sends to {@code /api/v1}, where a session token would expire underneath it.
 *
 * <p>
 * Held twice, neither of them usable from a copy of the database alone: the SHA-256 {@link #keyHash} a request is resolved through, and
 * {@link #keyEncrypted}, which only its owner's data key opens. The owner's id is the primary key, which is what limits an account to one key.
 */
@Entity
@Table(name = "api_keys")
public class ApiKey extends PanacheEntityBase {

    private static final QueryParameter<byte[]> KEY_HASH = QueryParameter.of("keyHash");

    @Id
    @Column(name = "user_id", nullable = false)
    public UUID userId;

    // SHA-256 of the raw key the client presents.
    @Column(name = "key_hash", nullable = false, unique = true)
    public byte[] keyHash;

    // The raw key sealed under the owner's data key, so Settings can show it again. See ApiKeySeal.
    @Column(name = "key_encrypted", nullable = false)
    public byte[] keyEncrypted;

    @Column(name = "created_at", nullable = false, updatable = false)
    public Instant createdAt;

    /**
     * Finds the account whose key has the given hash, in a single statement.
     *
     * @param keyHash the SHA-256 hash of the presented key
     * @return the key's owner, or empty when no key has that hash
     */
    static Optional<User> findOwner(final byte[] keyHash) {
        final List<User> owners = JpqlQuery.of("""
                    SELECT u
                    FROM User u
                    JOIN ApiKey k ON k.userId = u.id
                    WHERE k.keyHash = :keyHash""", User.class)
            .bind(KEY_HASH, keyHash)
            .resultList();
        return owners.stream().findFirst();
    }

    /**
     * Deletes the given user's key, if they have one.
     *
     * @param userId the owning user
     * @return whether there was a key to delete
     */
    static boolean deleteByUser(final UUID userId) {
        return delete("userId", userId) > 0L;
    }
}
