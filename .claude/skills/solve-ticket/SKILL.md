---
name: solve-ticket
description: Solve a GitLab issue end to end — fetch, plan, branch, open a draft MR, implement, commit, self-review, mark the MR ready. Use when the user says "Solve #12" or "Solve ticket 12".
argument-hint: "#issue"
---

# Solve Ticket

Solve GitLab issue `$ARGUMENTS` of `reactivecore/rc-native-io` end to end. Follow the root `CLAUDE.md` throughout (platforms, coding guidelines, tests, commits, GitLab). `<n>` is the issue number without `#`.

1. **Fetch** the issue with its comments (`glab issue view <n> --comments`) and its linked issues (`glab api "projects/:fullpath/issues/<n>/links"`). If `glab` fails, stop and tell the user.
2. **Plan.** Explore the affected code, then present a short plan (numbered steps, files touched, intended commits). Show new or changed public API as a sketch. Ask about anything unclear. Always wait for the user's explicit approval of the plan before changing code. When the user changes or extends the plan, present the revised plan and wait for approval again.
3. **Branch** from an up-to-date `main`: `<n>-short-description` — 1–4 words in kebab-case (e.g. `3-tcp-connector`). Move the issue to the Progress lane: `glab issue update <n> --label Progress --unlabel TODO`.
4. **Open a draft MR** right away with `glab`: push the branch, then `glab mr create --draft --target-branch main --remove-source-branch` with title `#<n>: …` and a description per the GitLab rules in `CLAUDE.md`: its sections, `Closes #<n>` under Context, the planned parts as checkboxes, and the review checkboxes:

   ```markdown
   - [ ] AI Code Review
   - [ ] Human Code Review
   - [ ] Human Test
   ```

   If GitLab refuses an MR without commits, open it right after the first commit. Report the MR URL.
5. **Execute** the plan. Record a design decision in `docs/adr/` when one was made. Run `sbt lint` and `sbt test`.
6. **Commit** in logical steps: a small issue is one commit, a larger one is split into self-contained commits that each build. Messages start with `#<n>: `. Push them to the MR and check off its finished parts.
7. **Review** the branch diff against `main` with the `code-review` skill and against the rules in `CLAUDE.md`. Fix the findings, commit and push the fixes, and summarize anything left open for the user.
8. **Mark the MR ready** once the review is through and the pipeline passes on Linux and macOS: update the description to what was actually done, tick `AI Code Review`, and drop the draft flag (`glab mr update <iid> --ready`). The issue stays in the Progress lane; merging the MR closes it.
