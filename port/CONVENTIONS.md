# Faithful-port conventions (phase F onward)

Goal: every upstream `opencode/packages/{schema,util,ai,core}/src/**/*.ts` file gets a Java file at the
same path (kebab-case.ts -> PascalCase.java), and every upstream `*.test.ts` gets a Java test with the
same test names, same cases, same assertions. Manifest: `port/tiers.json` (made by scripts/port-graph.py).

## Layout
- Source:  `packages/<pkg>/src/<same/dirs>/<PascalName>.java`, package = `opencode.<pkg>.<dirs with dots>` (dir names lowercased, `-` removed).
- Tests:   `packages/<pkg>/test/<same/dirs as upstream test>/<PascalName>Test.java` (upstream `foo-bar.test.ts` -> `FooBarTest`), same package as source under test.
- Foundation (no upstream file): `effect4j/src/effect4j/**`, tests in `effect4j/test/effect4j/**`, test harness in `effect4j/test/effect4j/test/`.
- Build with plain javac + libs/*.jar (see scripts/ci.sh). No Gradle/Maven. JDK 21, no preview features.

## TS -> Java mapping
- `export * as X from "./x.js"` namespace modules -> final class `X` of static members; `export const f = ...` -> `public static`.
- `interface`/`type` object shapes -> Java `record`; discriminated unions (`_tag`/`type`) -> `sealed interface` + records.
- `Schema.Struct({...})` -> `Schema.struct(...)` values (effect4j.Schema) decoding to `Schema.Rec` (ordered immutable map);
  ported files that need a typed class do `.as(Foo::new)` / records implementing `Schema.Codec`.
- `Effect.gen(function*(){ yield* x })` -> `Eff.fn/Eff.gen(() -> { ... Eff.await(x) ... })` (direct style on virtual threads).
- `Effect.Effect<A,E,R>` -> `Effect<A,E>`; requirements R are provided through `Context` (ThreadLocal), `Context.Service` -> `effect4j.Context.Key<T>`.
- `Promise`/async -> blocking calls inside Effect.promise/tryPromise (virtual threads).
- `undefined`/optional -> `Optional<T>` or nullable field documented in the record; keep the upstream JSON key names exactly.
- Errors: tagged errors are records implementing `effect4j.Tagged` with the SAME `_tag` string as upstream.
- Do not rename functions: Java static method name == upstream exported name (camelCase kept).

## Test mapping (bun:test -> JUnit5)
- `describe("a", () => { test("b") })` -> JUnit `@Nested class A` / `@Test @DisplayName("b")`; keep every title verbatim in @DisplayName.
- `it.live(name, () => Effect...)` / `it.effect` -> harness `T.live(...)` in `effect4j.test`.
- `expect(x).toBe/toEqual/toMatchObject/toThrow/...` -> `effect4j.test.Expect.expect(x).toBe(...)`; same method names.
- A test that cannot be ported yet (needs unported module) is still emitted, annotated `@Disabled("needs: <path>")`, so counts match upstream.

## Status
`PORT_STATUS.md` rows are generated from `port/tiers.json` + presence of Java files + test results; a file is
`done` only when its Java test file exists, compiles and passes.
