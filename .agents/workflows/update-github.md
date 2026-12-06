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

2. **Ensure `.gitignore` Protects All Sensitive Files:**
   Verify `.gitignore` in the project root includes exclusions for `*client_secrets*.json`, `auth_state.json`, `tokens/`, `cache/`, `clotube_*_cache.json`, `clotube_watch_history.json`, `clotube_watchlist.json`, `local_recent_searches.json`, `clotube_source_bundle.md`, `build/`, `.gradle/`, `.idea/`, `*.msi`, and `*.exe`.

3. **Untrack Any Accidentally Indexed Secrets, Caches, or Build Outputs (Before Review):**
   Run in PowerShell from the project root before any CodeRabbit upload so tracked credential, cache, or build files are never sent during a Sidebar or CLI review:
   ```powershell
   git rm --cached -r -f cache/ 2>$null
   git rm --cached -f client_secrets.json src/main/resources/client_secrets.json auth_state.json token.json credentials.json 2>$null
   git rm --cached -f clotube_watch_history.json clotube_library_cache.json clotube_metadata_cache.json clotube_watchlist.json local_recent_searches.json 2>$null
   git rm --cached -f clotube_source_bundle.md project_source_bundle.md 2>$null
   git rm --cached -r -f tokens/ build/ .gradle/ .idea/ 2>$null
   ```

4. **Mandatory Pre-Commit CodeRabbit Review Gate:**
   Before staging or committing anything to GitHub, audit all uncommitted changes (including newly created untracked files) against `.coderabbit.yaml`:
   - Save existing proxy variables, run `coderabbit` without the agent HTTP proxy, and restore all three variables inside `finally { ... }` so `git pull` and `git push` retain proxy access:
     ```powershell
     $prevHttp = $env:HTTP_PROXY
     $prevHttps = $env:HTTPS_PROXY
     $prevAll = $env:ALL_PROXY
     try {
         $env:HTTP_PROXY = $null
         $env:HTTPS_PROXY = $null
         $env:ALL_PROXY = $null
         coderabbit review --agent --uncommitted --include-untracked
         $reviewExit = $LASTEXITCODE
     } finally {
         $env:HTTP_PROXY = $prevHttp
         $env:HTTPS_PROXY = $prevHttps
         $env:ALL_PROXY = $prevAll
     }
     ```
   - **Stop immediately on CLI failure or incomplete review:** If the CLI review fails, exits non-zero (`$reviewExit -ne 0`), or returns an incomplete status (such as `review_skipped`, an error event, or interrupted output), **STOP** workflow execution before staging anything and prompt the user to run either:
     - **CodeRabbit Sidebar** (`Uncommitted changes -> Review selected files`), or
     - `coderabbit review --uncommitted --include-untracked` in their own PowerShell terminal (`Ctrl + ~`).
   - **Require explicit verdict & findings (never proceed on a bare confirmation):** Wait for the user to provide the actual CodeRabbit review verdict and any reported findings.
   - **If CodeRabbit reports required edits (`Critical`, `Major`, security leaks, concurrency bugs, UI regressions, or other blocking issues):**
     1. Apply surgical fixes without altering unrelated UI layouts or lifecycles.
     2. Run `.\gradlew.bat compileKotlin` and confirm `BUILD SUCCESSFUL`.
     3. Re-verify the updated diff with CodeRabbit until zero blocking issues remain before staging.

5. **Stage Current Project Files:**
   Stage all clean source code, build scripts, and documentation:
   ```powershell
   git add .gitignore
   git add -A
   ```
   *(If `git add -A` stages any sensitive or binary file due to an incomplete `.gitignore`, unstage it immediately and add its pattern to `.gitignore`.)*

6. **Mandatory Security & Binary Audit Before Commit:**
   Inspect `git status --short` and run a strict regex check across all staged files. Abort immediately if any restricted file is detected:
   ```powershell
   $leaks = git diff --cached --name-only | Select-String -Pattern "secret|credentials|token|cache|auth_state|source_bundle\.md|\.msi$|\.exe$|\.jks$|\.keystore$"
   if ($leaks) {
       Write-Error "CRITICAL SECURITY ABORT: Sensitive or binary files detected in Git staging:`n$leaks"
       git reset HEAD
       exit 1
   }
   git status --short
   ```

7. **Commit & Push to `origin/main`:**
   - If `git diff --cached --quiet` exits with `0` (no changes to commit), report that the repository is already up to date and stop.
   - Otherwise, summarize the staged changes into a clear Conventional Commit message (e.g., `feat(sync): ...` or `fix(player): ...`), pull with rebase, and push to `main`:
     ```powershell
     git commit -m "<generated-commit-message>"
     git pull --rebase origin main
     git push origin main
     ```

8. **Post-Push Verification:**
   Print the CodeRabbit pre-commit review verdict summary, the latest commit hash (`git rev-parse --short HEAD`), branch status (`git status -sb`), and confirm that zero tags or releases were published.