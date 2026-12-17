# rc-native-io — project rules

[README.md](README.md) describes the library, its modules, and how to build and test it; keep it
up to date. This file holds the rules.

The first user of the library is the direct-style tapir server of scivolo
([reactivecore/scala-interpreter#813](https://gitlab.rcxt.de/reactivecore/scala-interpreter/-/work_items/813)),
so the library must later also compile with scivolo. Until then it builds with Scala 3.9.x.

Priorities, in order, when they conflict: robustness > maintainability > conciseness >
performance.

## Build / test

`sbt lint` and `sbt test` must pass before every commit. All warnings are errors. The commands are
in [README.md](README.md#build-and-test).

## Platforms

- Keep JVM and Native as alike as possible; diverge only with a good reason.
- Shared API and logic live in a module's `shared` directory; `jvm` and `native` hold only what
  differs. Within Native, epoll and kqueue sit behind one interface; the generic flow never
  branches on the OS.
- Use Scala Native's `posixlib` bindings (`scala.scalanative.posix`, `bsd.kevent`,
  `linux.epoll`) before writing own externs. No C glue files.
- No `stackalloc` memory across a point where a virtual thread may park: its stack may be
  moved.

## Coding guidelines

- **Don't write code nobody asked for.** Implement what was requested.
- **Reuse before writing**: the standard library, the JDK API Scala Native's javalib offers
  (`java.net` exceptions, `java.util.concurrent`), then own code.
- **Speak up on design.** Recommend architectural improvements, but ask before implementing them.
- **Look things up** (current versions, API docs) instead of guessing.
- **Top-down reading order.** Public entry points first; a calling method stands before the
  methods it calls; referenced types live below their first caller. When adding a helper type,
  append it after its consumer.
- **Read like an IDE.** A package goes from broad and public to fine and private. A file is
  named after what it contains, never `Utils.scala` or `Helpers.scala`.
- **File size**: ≤ 200 lines of non-test code per file, doc comments not counted; split by meaning, not by size.
- Group by meaning, not by syntactic form: no `Types.scala`, `Enums.scala`.
- No magic numbers: a limit is a named constant with a doc comment.

### Scala

- Old syntax, as in the sshforward app: braces, `if (…)` / `while (…)`, `new` for classes,
  `with` for mixins, `import a._`. The compiler enforces braces and conditions (`-no-indent`,
  `-old-syntax`).
- Scala Native has no `java.time`; shared code avoids it.
- Methods have an explicit return type.
- All warnings are errors: no unused imports or values.
- Deprecated APIs are errors.
- When a function has several parameters of the same type (especially booleans and strings),
  use named arguments at call sites.
- Weigh a wildcard import once more than four elements come from the same package.
- A closure passed to a stateful call (`descriptor.use`) gets its own `{ … }` block.

### Comments

- Minimal. State what code does, never why: no rationale, history, alternatives or reviewer
  notes. A comment with "so that", "because", "in order to", "to avoid" is rewritten or deleted.
- Comment the generic case, not today's call sites or platforms.
- Don't restate the code; don't duplicate docs — link to the canonical source in one line.
- Public items carry a doc comment. A method's starts with a verb ("Accepts the next connection
  …"); a type's or constant's says what it is ("A listening TCP socket.").
  Public operations name what they throw and when.
- Parameters, results and exceptions of public methods are described with `@param`, `@return` and
  `@throws`; trivial getters and `close()` keep one sentence. Internal code uses the tags where it
  describes these one by one, and one-line comments otherwise.
- A private field gets a one-line comment when it carries core logic, such as the state of a
  protocol, and its name does not explain it.
- Own types are linked with `[[…]]` in public docs; other code within a sentence stands in
  backticks.
- Public docs describe behaviour, not implementation details: no poller, backend or system call
  in them.
- Rationale goes in `docs/adr/`: one or more related decisions per file, kept short, sections
  `Status`, `Context`, `Decisions`, `Consequences`. Each decision is a `###` heading with its open
  question, then `Options` (every alternative with its trade-off) and `Decision` (the choice and
  why). A choice without a real alternative is no decision and is left out. An ADR never
  describes the implementation. It stands on its own, without links to tickets.

## Tests

- munit, in `shared/src/test` of the module unless a test is about one platform only.
- Test invariants, samples and corner cases — never structure. A test that echoes a
  declaration back is deleted.
- A test must not be much more complex than the code it covers: shrink the test or fix the seam, otherwise
  leave the test out. Not everything in an infrastructure library can be tested automatically, e.g. races.
- A fixed bug gets a regression test that fails without the fix, within the limit above.
- Build and check for the current platform only; Linux (epoll) belongs to CI.

## Tooling

Create and change files with the Write/Edit tools, read them with the Read tool, never with
shell redirection, heredocs, `cat` or `sed`. Scratch files go to a gitignored `tmp/` in this
repo, never `/tmp`.

## Commits

Very short messages: one summary line starting with the issue number (`#12: …`); body only
when essential. Without an issue, ask for one. No Claude/Anthropic attribution trailers.

## GitLab

Work is tracked in GitLab issues of `reactivecore/rc-native-io` (`glab`).

Issues and comments:

- Texts stay short. Numbers and bullets rather than paragraphs.
- An issue has these sections, in this order; all but the summary are bullets, and an
  optional section without content is left out:
  1. **Summary**: two to four sentences of prose.
  2. **Context**: where it belongs (parent issue, scivolo issue, ADR).
  3. **Problem**
  4. **Example** (optional): self-complete, pasted unchanged into a file it shows the claim.
  5. **Acceptance Criteria**: checkable, e.g. named tests.
  6. **Solution Idea** (optional)
  7. **Notes** (optional): anything else, e.g. what is out of scope.
- An issue expected to take more than ~10 MRs is split into sub-issues; the parent lists them
  as a checklist.
- A bug is described by how to reproduce it (a self-complete program or a named test, with the
  command), the expected and the observed behaviour.

Merge requests:

- Review your own code before raising one.
- The title starts with the issue number (`#123`).
- The description summarizes; it does not repeat the issue text. Sections, written as in
  issues:
  1. **Summary**
  2. **Context**: the issue(s), ADR.
  3. **Problem**
  4. **Solution**: a short note on *how* it was done, measured numbers.
  5. **Notes** (optional): what is left, out of scope.
- A Draft MR lists its planned parts as checkboxes, checked once a part is in.
- It carries the checkboxes, which are not exclusive:

  ```markdown
  - [ ] AI Code Review
  - [ ] Human Code Review
  - [ ] Human Test
  ```

Review comments for a coding agent start with `CLAUDE`:

```bash
glab api --paginate "projects/:fullpath/merge_requests/<iid>/discussions" \
  | jq '.[].notes[] | select(.body | startswith("CLAUDE")) | {body, path: .position.new_path, line: .position.new_line}'
```
