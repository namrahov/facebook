---
name: commit
description: Commit the current changes in the facebook project with a "FACEBOOK-#: <summary>" message. Use when the user runs /commit or asks to commit. Stages and commits locally; never pushes.
allowed-tools: Bash(git status:*), Bash(git diff:*), Bash(git log:*), Bash(git branch:*), Bash(git rev-parse:*), Bash(git show:*), Bash(git add:*), Bash(git commit:*), Bash(git grep:*)
---

# Commit

Stage and commit the current changes of the `facebook` project.

## Hard rules

- Commit **locally only**. Never run `git push`, `git reset`, `git stash`, `git rebase`, `git checkout`/`git switch`, or `git commit --amend`.
- Never use `--no-verify` or skip signing. If a hook fails, show its output and stop.
- Never commit `build/`, `.gradle/`, `.idea/`, `*.iml`, `*.log`, `.env` or `.claude/settings.local.json`, even if they are not ignored.
- Nothing changed → say so and stop; do not create an empty commit.

`$ARGUMENTS` (optional, combinable):

| Argument | Meaning |
|---|---|
| _(empty)_ | Commit everything currently changed (staged + unstaged + new files). |
| `staged` | Commit only what is already staged. |
| `az` | Write the message in Azerbaijani instead of English. |
| `FACEBOOK-12` | Use this ticket key instead of the one from the branch name. |
| any other text | Treat it as a hint about what the change is about. |

## 1. Collect context

Run these together:

```bash
git branch --show-current
git status --porcelain=v1
git diff --stat && git diff                     # unstaged
git diff --cached --stat && git diff --cached   # staged
git log -n 15 --pretty=format:'%s'
```

Read the actual diff, not just file names — the message describes **behaviour**, not files. Read new
(untracked) files directly.

## 2. Stop and ask before committing when

Ask the user in one short question and wait for the answer if any of these is true:

- A file to be committed contains a literal password or secret (e.g. `password: <value>` in
  `src/main/resources/application*.yml` instead of `${DB_PASSWORD}`), or is a `.env` file.
- An already-committed Liquibase changeset (`src/main/resources/db/changelog/changes/*.sql`) was edited
  instead of a new changeset being added.
- The changes contain two clearly unrelated pieces of work → offer to split them into two commits.
- The current branch is `master`/`main` and the repository already has commits → the work probably belongs
  on a `feature/facebook-#` branch.

Otherwise do not ask — commit.

## 3. Ticket key

1. From `$ARGUMENTS` if it contains a `FACEBOOK-\d+` token (case-insensitive).
2. Otherwise from the branch name, case-insensitive: `feature/facebook-3` → `FACEBOOK-3`. Always uppercase it.
3. If neither yields a key, commit without a prefix and mention that afterwards.

## 4. Message format

```
FACEBOOK-1: Add per-device delivery cursors

- Store last_delivered_sequence per (device, conversation) instead of a row per message
- Advance the cursor with GREATEST so duplicate or late ACKs cannot move it back
- Add Liquibase changeset 002-device-cursors.sql
```

- Subject: `<TICKET>: <imperative summary>`, ≤ 72 characters, no trailing dot. English by default.
- Body only when there is more than one meaningful point: `- ` bullets, one fact per line, ~100 chars wide,
  saying *what changed and why*.
- No filler ("update files", "fix bug", "changes"). No `Co-Authored-By` or other trailer: the user authors the commit.

## 5. Commit

- Default: `git add -A`, then `git status --porcelain=v1` to check that nothing from the "never commit" list is staged
  (if it is, stop and tell the user).
- With `staged`: do not run `git add`.
- Commit with the message passed through a heredoc so newlines survive:

```bash
git commit -F - <<'EOF'
FACEBOOK-1: <summary>

- <point>
EOF
```

## 6. Report

Show `git log -1 --stat` in short form: the commit hash, the subject and the number of files. Remind the user that
nothing was pushed.
