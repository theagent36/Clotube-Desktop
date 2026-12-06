---
description: Run a mandatory CodeRabbit pre-commit review, safely sanitize, audit, commit, and push the current Clotube Desktop project files to GitHub (main branch) without creating or publishing any releases.
---

Act as a Principal Desktop Systems & DevSecOps Release Engineer.

PROJECT TARGET:
"Clotube Windows" (`com.clotube.desktop` — Standalone Windows 10/11 64-bit desktop application).
Repository: https://github.com/theagent36/Clotube-Desktop.git
Target Branch: `main`

TASK:
Review all uncommitted changes with **CodeRabbit** first, apply any required fixes, and update the remote GitHub repository (`origin/main`) with the sanitized source code and configuration files in the project workspace.
- **DO NOT** create any Git tags (`git tag`).
- **DO NOT** create, draft, or publish any GitHub Releases (`gh release create`).
- **DO NOT** build or upload `.msi` / `.exe` installers.

STRICT SECURITY & ZERO-LEAK GUARDRAILS:
Under NO circumstances must any personal credentials, OAuth tokens, local user profiles, media caches, or compiled installers be staged, committed, or pushed:
- `client_secrets.json`, `*client_secrets*.json`, `client_secret*.json`, `credentials.json`, `token.json`, `google-services.json`
- `auth_state.json`, `tokens/`, `*.token`, `*oauth*token*`
- `cache/`, `cache/**`, `clotube_library_cache.json`, `clotube_metadata_cache.json`, `clotube_watch_history.json`, `clotube_watchlist.json`, `local_recent_searches.json`
- `clotube_source_bundle.md`, `project_source_bundle.md`
- `build/`, `*/build/`, `.gradle/`, `*/.gradle/`, `.idea/`, `out/`, `bin/`, `*.msi`, `*.exe`

EXECUTION STEPS (POWERSHELL):

1. **Check for Uncommitted Changes:**
   Run `git status --short` in PowerShell from the project root.
   - If the working tree is completely clean, report `"Repository is already up to date — nothing to review or commit"` and stop immediately.

2. **Mandatory Pre-Commit CodeRabbit Review Gate:**
   Before staging or committing anything to GitHub, run the installed **CodeRabbit review skill** (`code-review`) on all uncommitted changes, enforcing `.coderabbit.yaml` rules (Kotlin coroutine concurrency safety, Compose Desktop / Obsidian Cinema theme invariants, native LibVLC / Skia lifecycle safety, and credential/storage isolation, while ignoring routine `chore(release)` bumps).
   - **If CodeRabbit reports required edits (`Critical`, `Major`, security leaks, concurrency bugs, or UI regressions):**
     1. Apply surgical fixes to resolve every flagged issue without altering unrelated UI layouts or lifecycles.
     2. Run `.\gradlew.bat compileKotlin` in PowerShell and confirm `BUILD SUCCESSFUL` with zero errors.
     3. Re-run the CodeRabbit review skill on the updated diff until zero blocking issues remain.
   - **If CodeRabbit confirms no edits are needed:**
     - Proceed directly to Step 3.

3. **Ensure `.gitignore` Protects All Sensitive Files:**
   Verify `.gitignore` in the project root includes exclusions for `*client_secrets*.json`, `auth_state.json`, `tokens/`, `cache/`, `clotube_*_cache.json`, `clotube_watch_history.json`, `clotube_source_bundle.md`, `build/`, `.gradle/`, `.idea/`, `*.msi`, and `*.exe`.

4. **Untrack Any Accidentally Indexed Secrets, Caches, or Build Outputs (Without Deleting Local Files):**
   Run in PowerShell from the project root:
   ```powershell
   git rm --cached -r -f cache/ 2>$null
   git rm --cached -f client_secrets.json src/main/resources/client_secrets.json auth_state.json token.json credentials.json 2>$null
   git rm --cached -f clotube_watch_history.json clotube_library_cache.json clotube_metadata_cache.json clotube_watchlist.json 2>$null
   git rm --cached -f clotube_source_bundle.md project_source_bundle.md 2>$null
   git rm --cached -r -f tokens/ build/ .gradle/ .idea/ 2>$null
Stage Current Project Files:
Stage all clean source code, build scripts, and documentation:

PowerShell
git add .gitignore
git add -A
(If git add -A stages any sensitive or binary file due to an incomplete .gitignore, unstage it immediately and add its pattern to .gitignore.)

Mandatory Security & Binary Audit Before Commit:
Inspect git status --short and run a strict regex check across all staged files. Abort immediately if any restricted file is detected:

PowerShell
$leaks = git diff --cached --name-only | Select-String -Pattern "secret|credentials|token|cache|auth_state|source_bundle\.md|\.msi$|\.exe$|\.jks$|\.keystore$"
if ($leaks) {
    Write-Error "CRITICAL SECURITY ABORT: Sensitive or binary files detected in Git staging:`n$leaks"
    git reset HEAD
    exit 1
}
git status --short
Commit & Push to origin/main:

If git diff --cached --quiet exits with 0 (no changes to commit), report that the repository is already up to date and stop.

Otherwise, summarize the staged changes into a clear Conventional Commit message (e.g., feat(sync): ... or fix(player): ...), pull with rebase, and push to main:

PowerShell
git commit -m "<generated-commit-message>"
git pull --rebase origin main
git push origin main
Post-Push Verification:
Print the CodeRabbit pre-commit review verdict summary, the latest commit hash (git rev-parse --short HEAD), branch status (git status -sb), and confirm that zero tags or releases were published.