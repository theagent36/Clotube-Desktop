---
description: Safely sanitize, audit for secrets, commit, and push the current Clotube Desktop project files to GitHub (main branch) without running CodeRabbit CLI or creating/publishing any releases.
---

Act as a Principal Desktop Systems & DevSecOps Release Engineer.

PROJECT TARGET:
"Clotube Windows" (`com.clotube.desktop` — Standalone Windows 10/11 64-bit desktop application).
Repository: https://github.com/theagent36/Clotube-Desktop.git
Target Branch: `main`

TASK:
Safely sanitize, stage, audit, commit, and update the remote GitHub repository (`origin/main`) with the clean source code and configuration files in the project workspace.
- **DO NOT** invoke `coderabbit` or `coderabbit.exe` inside the agent shell (CodeRabbit reviews are run manually via the IDE Sidebar outside the agent sandbox proxy).
- **DO NOT** run `clean` or `--rerun-tasks` with Gradle; use fast incremental checks only if needed.
- **DO NOT** create any Git tags (`git tag`).
- **DO NOT** create, draft, or publish any GitHub Releases (`gh release create`).
- **DO NOT** build or upload `.msi` / `.exe` installers.

STRICT SECURITY & ZERO-LEAK GUARDRAILS:
Under NO circumstances must any personal credentials, OAuth tokens, local user profiles, media caches, source bundles, or compiled installers be staged, committed, or pushed:
- `client_secrets.json`, `*client_secrets*.json`, `client_secret*.json`, `credentials.json`, `token.json`, `google-services.json`, `.env`, `*.env`
- `auth_state.json`, `tokens/`, `*.token`, `*oauth*token*`, `*.jks`, `*.keystore`
- `cache/`, `cache/**`, `clotube_library_cache.json`, `clotube_metadata_cache.json`, `clotube_watch_history.json`, `clotube_watchlist.json`, `local_recent_searches.json`
- `clotube_source_bundle.md`, `clotube_desktop_source_bundle.md`, `project_source_bundle.md`
- `build/`, `*/build/`, `.gradle/`, `*/.gradle/`, `.idea/`, `out/`, `bin/`, `*.msi`, `*.exe`, `*.apk`

EXECUTION STEPS (POWERSHELL):

1. **Check for Uncommitted Changes:**
   Run `git status --short` in PowerShell from the project root.
   - If the working tree is completely clean, report `"Repository is already up to date — nothing to commit"` and stop immediately.

2. **Ensure `.gitignore` Protects All Sensitive Files:**
   Verify `.gitignore` in the project root includes exclusions for `.env`, `*client_secrets*.json`, `auth_state.json`, `tokens/`, `cache/`, `clotube_*_cache.json`, `clotube_watch_history.json`, `clotube_watchlist.json`, `local_recent_searches.json`, `*source_bundle.md`, `build/`, `.gradle/`, `.idea/`, `*.msi`, `*.exe`, and `*.apk`.

3. **Untrack Any Accidentally Indexed Secrets, Caches, Bundles, or Build Outputs:**
   Run in PowerShell from the project root so tracked credential, cache, bundle, or build files are never staged (local files on disk remain untouched):
   ```powershell
   git rm --cached -r -f cache/ 2>$null
   git rm --cached -f .env client_secrets.json src/main/resources/client_secrets.json auth_state.json token.json credentials.json google-services.json 2>$null
   git rm --cached -f clotube_watch_history.json clotube_library_cache.json clotube_metadata_cache.json clotube_watchlist.json local_recent_searches.json 2>$null
   git rm --cached -f clotube_source_bundle.md clotube_desktop_source_bundle.md project_source_bundle.md 2>$null
   git rm --cached -r -f tokens/ build/ .gradle/ .idea/ 2>$null
   ```

4. **Stage Current Project Files:**
   Stage all clean source code, build scripts, and documentation:
   ```powershell
   git add .gitignore
   git add -A
   ```
   *(If `git add -A` stages any sensitive or binary file due to an incomplete `.gitignore`, unstage it immediately and add its pattern to `.gitignore`.)*

5. **Mandatory Security & Binary Audit Before Commit:**
   Inspect `git status --short` and run a strict regex check across all staged files. Abort immediately if any restricted file is detected:
   ```powershell
   $leaks = git diff --cached --name-only | Select-String -Pattern "\.env|secret|credentials|token|cache|auth_state|source_bundle\.md|\.msi$|\.exe$|\.apk$|\.jks$|\.keystore$"
   if ($leaks) {
       Write-Error "CRITICAL SECURITY ABORT: Sensitive or binary files detected in Git staging:`n$leaks"
       git reset HEAD
       exit 1
   }
   git status --short
   ```

6. **Commit & Push to `origin/main`:**
   - If `git diff --cached --quiet` exits with `0` (no changes to commit), report that the repository is already up to date and stop.
   - Otherwise, inspect `git diff --cached --stat`, summarize the staged changes into a clear Conventional Commit message (e.g., `feat(sync): ...`, `fix(player): ...`, or `chore(workflow): ...`), pull with rebase, and push to `main`:
     ```powershell
     git commit -m "<generated-commit-message>"
     git pull --rebase origin main
     git push origin main
     ```

7. **Post-Push Verification:**
   Print the latest commit hash (`git rev-parse --short HEAD`), branch status (`git status -sb`), and confirm that zero tags or releases were published.