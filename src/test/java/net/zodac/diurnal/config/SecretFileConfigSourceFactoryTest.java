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

package net.zodac.diurnal.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.smallrye.config.PropertiesConfigSource;
import io.smallrye.config.SmallRyeConfig;
import io.smallrye.config.SmallRyeConfigBuilder;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.FieldSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Unit tests for {@link SecretFileConfigSourceFactory}, driven through a real {@link SmallRyeConfig} whose {@code secret} property is an expression
 * over the variable under test, exactly as {@code application.properties} declares each one.
 */
class SecretFileConfigSourceFactoryTest {

    private static final int ENVIRONMENT_ORDINAL = 300;
    private static final String SECRET = "s3cret-value";

    @TempDir
    private Path directory;

    @ParameterizedTest
    @FieldSource("net.zodac.diurnal.config.SecretFileConfigSourceFactory#SECRETS")
    void everySecret_isReadFromItsFile(final String variable) throws IOException {
        final Path file = write(SECRET);

        assertThat(secret(variable, Map.of(variable + "_FILE", file.toString())))
            .as("%s_FILE should supply %s", variable, variable)
            .isEqualTo(SECRET);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\n", "\r\n", "\n\n"})
    void trailingLineBreaks_areIgnored(final String lineBreak) throws IOException {
        final Path file = write(SECRET + lineBreak);

        assertThat(databasePassword(Map.of("DB_PASSWORD_FILE", file.toString())))
            .as("a trailing line break is not part of the secret")
            .isEqualTo(SECRET);
    }

    @ParameterizedTest
    @ValueSource(strings = {" padded ", "first\nsecond", "dollar$", "${x}", "back\\slash", "both\\${x}", "$${x}", "a$$b${x}", "a\\b${x}\\c", "a,b"})
    void everythingElse_isTakenLiterally(final String content) throws IOException {
        final Path file = write(content);

        assertThat(databasePassword(Map.of("DB_PASSWORD_FILE", file.toString())))
            .as("only a trailing line break should be removed from the file's content")
            .isEqualTo(content);
    }

    @Test
    void plainVariable_stillWorks() {
        assertThat(databasePassword(Map.of("DB_PASSWORD", SECRET)))
            .as("a plain variable should be used when no file is named")
            .isEqualTo(SECRET);
    }

    @Test
    void blankFileVariable_countsAsUnset() {
        assertThat(databasePassword(Map.of("DB_PASSWORD", SECRET, "DB_PASSWORD_FILE", " ")))
            .as("a blank file variable should leave the plain variable in use")
            .isEqualTo(SECRET);
    }

    @Test
    void blankPlainVariable_countsAsUnset() throws IOException {
        final Path file = write(SECRET);

        assertThat(databasePassword(Map.of("DB_PASSWORD", " ", "DB_PASSWORD_FILE", file.toString())))
            .as("a blank plain variable should not hide the file's content")
            .isEqualTo(SECRET);
    }

    @Test
    void bothSet_isRefused() throws IOException {
        final Path file = write("from-file");

        assertThatThrownBy(() -> databasePassword(Map.of("DB_PASSWORD", SECRET, "DB_PASSWORD_FILE", file.toString())))
            .as("two sources for one secret should be refused, naming both and revealing neither")
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("Both DB_PASSWORD and DB_PASSWORD_FILE ('" + file + "') are set - set only one of them");
    }

    @Test
    void missingFile_isRefused() {
        final Path file = directory.resolve("absent");

        assertThatThrownBy(() -> databasePassword(Map.of("DB_PASSWORD_FILE", file.toString())))
            .as("a missing file should be refused")
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("DB_PASSWORD_FILE points to '" + file + "', which does not exist");
    }

    @Test
    void unreadableFile_isRefused() {
        // A directory rather than a file without read permission, which a test running as root could read anyway.
        assertThatThrownBy(() -> databasePassword(Map.of("DB_PASSWORD_FILE", directory.toString())))
            .as("a path that cannot be read should be refused")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageStartingWith("DB_PASSWORD_FILE points to '" + directory + "', which cannot be read (IOException)");
    }

    @Test
    void binaryFile_isRefusedWithoutRevealingIt() throws IOException {
        final Path file = Files.write(directory.resolve("secret"), new byte[] {'c', 'a', 'f', (byte) 0xE9});

        assertThatThrownBy(() -> databasePassword(Map.of("DB_PASSWORD_FILE", file.toString())))
            .as("content that is not UTF-8 should be refused rather than silently altered")
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("which cannot be read (MalformedInputException)")
            .hasMessageNotContaining("caf");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n", "  \n"})
    void emptyFile_isRefused(final String content) throws IOException {
        final Path file = write(content);

        assertThatThrownBy(() -> databasePassword(Map.of("DB_PASSWORD_FILE", file.toString())))
            .as("a file with nothing in it should be refused")
            .isInstanceOf(IllegalStateException.class)
            .hasMessage("DB_PASSWORD_FILE points to '" + file + "', which is empty");
    }

    @Test
    void factory_isRegistered() {
        assertThat(ServiceLoader.load(io.smallrye.config.ConfigSourceFactory.class))
            .as("without its META-INF/services entry the factory is never invoked and every _FILE variable is silently ignored")
            .hasAtLeastOneElementOfType(SecretFileConfigSourceFactory.class);
    }

    private Path write(final String content) throws IOException {
        return Files.writeString(directory.resolve("secret"), content);
    }

    private static String databasePassword(final Map<String, String> environment) {
        return secret("DB_PASSWORD", environment);
    }

    private static String secret(final String variable, final Map<String, String> environment) {
        final Map<String, String> properties = new HashMap<>(environment);
        properties.put("secret", "${" + variable + "}");
        final SmallRyeConfig config = new SmallRyeConfigBuilder()
            .addDefaultInterceptors()
            .withSources(new PropertiesConfigSource(properties, "environment", ENVIRONMENT_ORDINAL))
            .withSources(new SecretFileConfigSourceFactory())
            .build();
        return config.getConfigValue("secret").getValue();
    }
}
