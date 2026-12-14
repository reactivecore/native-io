---
name: address-review
description: Address a reviewer's CLAUDE-prefixed comments on a GitLab MR — fetch, discuss, plan, implement after approval, push, update the MR, reply to each comment. Use when the user asks to handle review comments on an MR.
argument-hint: "[!MR | branch | #issue]"
---

# Address Review

Address the `CLAUDE`-prefixed review comments on a GitLab MR. Follow the root `CLAUDE.md` throughout (coding guidelines, tests, commits, GitLab).

1. **Find the MR** from `$ARGUMENTS`:
   - `!12` or a plain number — the MR with that IID;
   - a branch — `glab mr list --source-branch <branch>`;
   - an issue `#12` — the MR of its `12-*` branch;
   - nothing — the MR of the current branch.

   If none or several match, ask. Check out the MR's source branch and make sure it is up to date.
2. **Fetch** the comments with the `glab` command from `CLAUDE.md` ("Review comments for a coding agent"), adding the discussion `id` and the `resolved` state to the output. Skip resolved threads.
3. **Discuss.** For each comment give your opinion: agree, disagree, or trade-offs — with alternatives and a recommendation where there is a real choice. Answer questions. Ask about anything unclear. Change nothing yet.
4. **Plan.** Once the discussion settles, present a short plan (numbered steps, files touched, how the commits change). Always wait for the user's explicit approval before changing code. When the user changes or extends the plan, present the revised plan and wait for approval again.
5. **Execute** the plan. Run `sbt lint` and `sbt test`.
6. **Commit.** Amend trivial fixes into the commit they belong to; give more complex changes their own commit. Messages start with the issue number (`#12: `).
7. **Push** the branch (`--force-with-lease` after a history rewrite). Update the MR title/description with `glab mr update` if the summary or *how* no longer matches. Check that the pipeline passes.
8. **Reply** to each comment in its discussion thread: `glab api -X POST "projects/:fullpath/merge_requests/<iid>/discussions/<id>/notes" -f body="…"`. Say what was done, or why not. Do not resolve threads — the reviewer does.
