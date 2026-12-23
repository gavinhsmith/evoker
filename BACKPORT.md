# Java 8 backport

Moving evoker from Java 21 to Java 8. `sdk env install` (then `sdk env`) in the repo picks the JDK in `.sdkmanrc`,
Temurin 8.

## The first build on Java 8

`./mvnw clean compile` on the untouched 21 sources with Temurin 8.0.514 fails. `javac` 8 stops at the syntax, after its
limit of 100 errors:

| File | Errors | | Message | Errors |
|---|---|---|---|---|
| `Installer` | 42 | | `';' expected` | 29 |
| `Lock` | 20 | | `class, interface, or enum expected` | 22 |
| `Http` | 19 | | `illegal start of expression` | 12 |
| `Main` | 11 | | `: expected` | 9 |
| `DataFixer`, `Apis` | 3 each | | `not a statement` | 7 |
| `Dialogs` | 2 | | others | 21 |

They come from records, `switch` expressions, text blocks and `instanceof` patterns. Because parsing fails, `javac`
never reports what's behind it. Compiling one line against Jackson does:

```
bad class file: jackson-databind-3.3.0.jar(tools/jackson/databind/json/JsonMapper.class)
  class file has wrong version 61.0, should be 52.0
```

So Jackson 3 and JUnit 6 (both Java 17 bytecode) have to go too. The rest was found by searching the sources:

| Needs | What | Where |
|---|---|---|
| 21 | `getFirst` / `getLast` | `Dialogs`, tests |
| 17 | Jackson 3, JUnit 6, `HexFormat` | JSON everywhere, `Http`, `Packwiz`, tests |
| 16 | records, `instanceof` patterns, `Stream.toList` | nearly every class |
| 15 | text blocks | `Main`, `Installer`, tests |
| 14 | `switch` expressions and arrows | 9 classes |
| 11 | `java.net.http`, `Files.readString` / `writeString`, `Path.of`, `strip`, `isBlank`, `repeat` | `Http`, tests, everywhere |
| 10 | `var`, `List.copyOf`, `URLEncoder` with a charset | everywhere |
| 9 | `List.of` / `Map.of` / `Set.of`, `ProcessHandle`, `Redirect.DISCARD`, `Enumeration.asIterator`, `setTimeLocal`, `try (existing)`, `requireNonNullElse` | everywhere |

What no compiler reports: before Java 18 the default charset is the system's, not UTF-8; `HttpURLConnection` doesn't
follow redirects between http and https; and `java -version` says `1.8.0`, which the install scripts have to read.

## Steps

All done. Each is a commit that passes `./mvnw verify` on a newer JDK with `maven.compiler.release` at the level
reached, so it can be bisected; from step 7 on it also passes on Java 8 itself.

1. Jackson 3 → 2 and JUnit 6 → 5, the last lines that run on Java 8
2. `release` 17: no `getFirst` / `getLast`
3. `release` 15: no records, `instanceof` patterns, `Stream.toList`, `HexFormat`
4. `release` 11: no text blocks, `switch` expressions
5. `java.net.http` → `HttpURLConnection`
6. `release` 9: no `var` or Java 10 / 11 library calls
7. `release` 8: no Java 9 library calls; then build and test on Java 8 itself
8. CI, install scripts and documentation

## What's different afterwards

- An upstream answering with invalid JSON is an error message instead of a crash, and so is a redirect from https to http.
- HTTP/2 is no longer used.
- `evoker server start` runs the server with the `java` setting as before, so where that is Java 8, newer Minecraft
  versions need it pointed at a newer Java.
- On Java 8, the test that starts a NeoForge server is skipped: `java` reads its `@argument` files from version 9.
