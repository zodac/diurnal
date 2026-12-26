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

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import net.zodac.diurnal.note.crypto.Aes256Gcm;

/**
 * Seals and opens an API key under its owner's data key.
 *
 * <p>
 * The owner and the purpose are bound in as associated data, so a sealed key moved to another account's row does not open, and neither it nor a
 * sealed note can be passed off as the other.
 */
final class ApiKeySeal {

    private ApiKeySeal() {

    }

    /**
     * Seals a raw key.
     *
     * @param dataKey the owner's data key
     * @param userId  the owning user, bound into the seal
     * @param rawKey  the raw API key
     * @return the sealed form to store
     */
    static byte[] seal(final byte[] dataKey, final UUID userId, final String rawKey) {
        return Aes256Gcm.seal(dataKey, rawKey.getBytes(StandardCharsets.UTF_8), associatedData(userId));
    }

    /**
     * Opens a sealed key.
     *
     * @param dataKey the owner's data key
     * @param userId  the owning user the stored row claims
     * @param sealed  the stored sealed form
     * @return the raw API key, or empty when it does not open
     */
    static Optional<String> open(final byte[] dataKey, final UUID userId, final byte[] sealed) {
        return Aes256Gcm.open(dataKey, sealed, associatedData(userId))
            .map(plaintext -> new String(plaintext, StandardCharsets.UTF_8));
    }

    private static byte[] associatedData(final UUID userId) {
        return (userId + "|api-key").getBytes(StandardCharsets.UTF_8);
    }
}
