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

package net.zodac.diurnal.config;

import io.smallrye.config.ConfigSourceContext;
import io.smallrye.config.ConfigSourceFactory;
import io.smallrye.config.ConfigValue;
import io.smallrye.config.PropertiesConfigSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.eclipse.microprofile.config.spi.ConfigSource;
import org.jspecify.annotations.Nullable;

/**
 * Lets each of the deployment's secrets be read from a file instead of an environment variable: setting {@code DB_PASSWORD_FILE} to a path supplies
 * {@code DB_PASSWORD} from that file's content, and likewise for every other entry in {@link #SECRETS}. An environment variable is shown by
 * {@code docker inspect} and recorded in a JFR recording; a mounted file is in neither.
 *
 * <p>
 * A config source rather than a step in {@code scripts/start.sh}, because a script could only hand the value on by exporting it - which puts the
 * secret back into the environment of the running process. Every {@code ${DB_PASSWORD}} in {@code application.properties} resolves through this
 * source exactly as it does through the environment, so nothing that reads a secret knows which of the two supplied it.
 *
 * <p>
 * <strong>A bad file stops the application here, not in {@code AppLifecycle}</strong> where the other configuration guards live: the datasource is
 * opened before any bean exists, so a later check would be beaten to it by a misleading authentication failure. Every message names the variable and
 * the path, and never the content.
 *
 * <p>
 * Registered through {@code META-INF/services/io.smallrye.config.ConfigSourceFactory}. It reads its variables by raw lookup rather than through a
 * {@code @ConfigMapping}, since it runs while the configuration that a mapping would be bound from is still being built.
 */
public class SecretFileConfigSourceFactory implements ConfigSourceFactory {

    /**
     * The settings that may be supplied by a file, each through a variable of the same name with {@code _FILE} appended.
     */
    static final List<String> SECRETS = List.of("DB_PASSWORD", "NOTE_ENCRYPTION_KEY", "NOTE_ENCRYPTION_PREVIOUS_KEYS", "OIDC_CLIENT_SECRET");

    private static final String FILE_SUFFIX = "_FILE";

    // Above the environment (300), so that a plain variable declared but left blank does not hide the file's content.
    private static final int ORDINAL = 350;
    private static final Pattern TRAILING_LINE_BREAKS = Pattern.compile("[\\r\\n]+$");

    @Override
    public Iterable<ConfigSource> getConfigSources(final ConfigSourceContext context) {
        final Map<String, String> secrets = new HashMap<>();
        for (final String variable : SECRETS) {
            final String fileVariable = variable + FILE_SUFFIX;
            final String path = lookup(context, fileVariable);
            if (path == null) {
                continue;
            }
            if (lookup(context, variable) != null) {
                throw new IllegalStateException("Both " + variable + " and " + fileVariable + " ('" + path + "') are set - set only one of them");
            }
            secrets.put(variable, read(fileVariable, path));
        }
        return List.of(new PropertiesConfigSource(secrets, "SecretFileConfigSource", ORDINAL));
    }

    // Blank counts as unset, as it does for every other setting: Compose passes "" for a variable it was given no value for.
    @Nullable
    private static String lookup(final ConfigSourceContext context, final String name) {
        final ConfigValue configValue = context.getValue(name);
        if (configValue == null) {
            return null;
        }
        final String value = configValue.getValue();
        return value == null || value.isBlank() ? null : value;
    }

    private static String read(final String fileVariable, final String path) {
        final String content;
        try {
            content = TRAILING_LINE_BREAKS.matcher(Files.readString(Path.of(path))).replaceFirst("");
        } catch (final NoSuchFileException e) {
            throw new IllegalStateException(fileVariable + " points to '" + path + "', which does not exist", e);
        } catch (final IOException e) {
            throw new IllegalStateException(fileVariable + " points to '" + path + "', which cannot be read (" + e.getClass().getSimpleName()
                + ") - it must be a UTF-8 text file readable by the user the application runs as", e);
        }

        if (content.isBlank()) {
            throw new IllegalStateException(fileVariable + " points to '" + path + "', which is empty");
        }
        return escapeExpressions(content);
    }

    // A value containing "${" is parsed as a configuration expression, and only then do its backslashes and dollars mean anything.
    private static String escapeExpressions(final String content) {
        return content.contains("${") ? content.replace("\\", "\\\\").replace("$", "\\$") : content;
    }
}
