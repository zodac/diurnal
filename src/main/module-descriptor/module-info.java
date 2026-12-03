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

/**
 * A NAME-ONLY module descriptor, compiled on its own after the tests and never used as one: the app runs on the classpath, where a JVM ignores
 * module-info.class. It exists for one reader - from Quarkus 4 the build resolves a JPMS module name for every artifact, the application
 * included, and for the application it reads that name from target/classes, where it honours only a module-info.class (a directory's
 * META-INF/MANIFEST.MF and its Automatic-Module-Name are never read). Without this, every build warns that it had to compute one.
 *
 * <p>
 * It is deliberately NOT in src/main/java: a module-info.java there makes javac compile the whole application as a named module, which needs
 * a requires clause for every dependency (most of them filename-derived automatic modules), warns on every compile about a Quarkus jar that
 * cannot be read as a module, and moves the tests onto the module path. See the module-descriptor executions in pom.xml.
 */
module net.zodac.diurnal {
}
