# Demo Apps

`examples/` has four apps. Each one is written five times: for Java 8, 11, 17, 21 and 25.

| App | What it is |
|---|---|
| `taskboard` | A kanban board with drag and drop, uploads, CSV import and an admin console |
| `roster` | A hospital's shifts, swap requests and time off |
| `coop` | A cooperative's savings, loans and approvals |
| `site` | A tea shop with a catalogue, a cart and a checkout |

| Java version | Folder |
|---|---|
| 8 | `examples/<app>` |
| 11 | `examples/java11/<app>` |
| 17 | `examples/java17/<app>` |
| 21 | `examples/java21/<app>` |
| 25 | `examples/java25/<app>` |

All five versions of an app have the same pages, data and behaviour. A small label on the page names the Java version.

## Run One

`bin/lynj` uses the JDK in `JAVA_HOME`:

```bash
JAVA_HOME=/path/to/jdk17 ./bin/lynj serve examples/java17/taskboard --port 8084
```

Open `http://127.0.0.1:8084/`.

The JDK must have the app's Java version or a newer one. The Java 17 apps run on JDK 17, 21, 25 and 27. They don't
compile on JDK 11. To see if an app compiles:

```bash
JAVA_HOME=/path/to/jdk17 ./bin/lynj check examples/java17/taskboard
```

## What Differs

The differences are in the stores in `src/` and in the server functions. Each version keeps what the one before it has.

**Java 8** keeps its data in maps and lists made with `mapOf` and `listOf`. All types are written out.

**Java 11** adds:

- `var` for local variables.
- `List.of` and `Set.of` for fixed lists.
- `isBlank`, `lines`, `Optional.stream` and `Objects.requireNonNullElse`.

**Java 17** adds:

- Records in place of maps. Each record is a file in `src/`.
- Sealed interfaces where a value is one of a few kinds: a line of a CSV file (`taskboard`), a request of the staff (`roster`), an application to decide (`coop`).
- `instanceof` with a variable, in `taskboard`, `roster` and `coop`.
- A text block for the week's shifts (`roster`) and for the product texts (`site`), and a switch expression for the times of a shift (`roster`).

**Java 21** adds:

- `switch` over the kinds of a sealed interface, in `taskboard`, `roster` and `coop`. The compiler reports a kind that is missing.
- A record pattern that takes a CSV line apart (`taskboard`).
- `addFirst`, `getFirst` and `reversed` on lists.
- `SequencedMap` for the catalogue and the cart, and `Math.clamp` for quantities (`site`).

No app has work in the background, so none uses virtual threads.

**Java 25** adds:

- `import module java.base;` in place of a list of imports.
- `_` for a value that isn't used, in `coop` and `site`.

The apps use no preview features.

## What Stays the Same

The components are almost the same in all versions. Lyn compiles parts of them to JavaScript, and that code can't use
the newest Java. So the markup reads a record as it reads a map: `get(task, "title")`. See
[Getting Started](getting-started.md#java-8-through-latest-compatibility) for the rules.
