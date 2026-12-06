---
description: Safely sanitize, audit, commit, and push the current Clotube Desktop project files to GitHub (main branch) without creating or publishing any releases.
---

Act as a Principal Desktop Systems & DevSecOps Release Engineer.

PROJECT TARGET:
"Clotube Windows" (`com.clotube.desktop` — Standalone Windows 10/11 64-bit desktop application).
Repository: https://github.com/theagent36/Clotube-Desktop.git
Target Branch: `main`

TASK:
Update the remote GitHub repository (`origin/main`) with the current source code and configuration files in the project workspace.
- **DO NOT** create any Git tags (`git tag`).
- **DO NOT** create, draft, or publish any GitHub Releases (`gh release create`).
- **DO NOT** build or upload `.msi` / `.exe` installers.

STRICT SECURITY & ZERO-LEAK GUARDRAILS:
Under NO circumstances must any personal credentials, OAuth tokens, local user profiles, media caches, or compiled installers be staged, committed, or pushed:
- `client_secrets.json`, `*client_secrets*.json`, `client_secret*.json`, `credentials.json`, `token.json`, `google-services.json`
- `auth_state.json`, `tokens/`, `*.token`, `*oauth*token*`
- `cache/`, `cache/**`, `clotube_library_cache.json`, `clotube_metadata_cache.json`, `clotube_watch_history.json`, `clotube_watchlist.json`, `local_recent_searches.json`
- `build/`, `*/build/`, `.gradle/`, `*/.gradle/`, `.idea/`, `out/`, `bin/`, `*.msi`, `*.exe`

EXECUTION STEPS (POWERSHELL):

1. **Ensure `.gitignore` Protects All Sensitive Files:**
   Verify `.gitignore` in the project root includes exclusions for `*client_secrets*.json`, `auth_state.json`, `tokens/`, `cache/`, `clotube_*_cache.json`, `clotube_watch_history.json`, `build/`, `.gradle/`, `.idea/`, `*.msi`, and `*.exe`.

2. **Untrack Any Accidentally Indexed Secrets, Caches, or Build Outputs (Without Deleting Local Files):**
   Run in PowerShell from the project root:
   ```powershell
   git rm --cached -r -f cache/ 2>$null
   git rm --cached -f client_secrets.json src/main/resources/client_secrets.json auth_state.json token.json credentials.json 2>$null
   git rm --cached -f clotube_watch_history.json clotube_library_cache.json clotube_metadata_cache.json clotube_watchlist.json 2>$null
   git rm --cached -r -f tokens/ build/ .gradle/ .idea/ 2>$null
   ```

3. **Stage Current Project Files:**
   Stage all clean source code, build scripts, and documentation:
   ```powershell
   git add .gitignore
   git add -A
   ```
   *(If `git add -A` stages any sensitive or binary file due to an incomplete `.gitignore`, unstage it immediately and add its pattern to `.gitignore`.)*

4. **Mandatory Security & Binary Audit Before Commit:**
   Inspect `git status --short` and run a strict regex check across all staged files. Abort immediately if any restricted file is detected:
   ```powershell
   $leaks = git diff --cached --name-only | Select-String -Pattern "secret|credentials|token|cache|auth_state|\.msi$|\.exe$|\.jks$|\.keystore$"
   if ($leaks) {
       Write-Error "CRITICAL SECURITY ABORT: Sensitive or binary files detected in Git staging:`n$leaks"
       git reset HEAD
       exit 1
   }
   git status --short
   ```

5. **Commit & Push to `origin/main`:**
   - If `git diff --cached --quiet` exits with `0` (no changes to commit), report that the repository is already up to date and stop.
   - Otherwise, summarize the staged changes into a clear Conventional Commit message (e.g., `chore(sync): update Clotube Desktop source files`), pull with rebase, and push to `main`:
   ```powershell
   git commit -m "chore: update Clotube Desktop project files"
   git pull --rebase origin main
   git push origin main
   ```

6. **Post-Push Verification:**
   Print the latest commit hash (`git rev-parse --short HEAD`), branch status (`git status -sb`), and confirm that zero tags or releases were published.