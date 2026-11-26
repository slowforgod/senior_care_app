# Basic QA candidate freeze — carefull-app-foundation-2026-10-07

Recorded 2026-10-09 before any QA execution. Orca task_ef74980cd409 / dispatch ctx_c6cee6b73978. Mode REPORT_ONLY.

| Item | Code Review value | QA observed |
|---|---|---|
| HEAD | 1dfb70f2fa446a392947d31b2fb445b20bdd8b4a | same |
| `git status --short --untracked-files=all -z` (excluding review.md, added after review freeze) | 45db89d3…a21e1fd, 185 entries | 45db89d347cd7e87107c77a6916940c2828853d264d5b865c8557db6ba21e1fd, 185 entries (186 incl. review.md) |
| baseline-status.txt | 35c6a1de…90d0e5 | same |
| baseline-sha256.txt | ea60e7cb…b137b92 | same |
| candidate-sha256.txt (127 entries) | 2177151…a79a | same; `shasum -a 256 -c` all OK |
| evidence-set digest (25 files) | 0c11603d…2f7f | same |

Exclusive QA write paths: `harness/05-basic-qa/carefull-app-foundation-2026-10-07/**` only (QA reports/evidence), plus gitignored
`build/` outputs produced by the project's own verifier and a scratch copy outside the repository for QA-only XCUITest probes.
Re-check rule: status fingerprint excluding review.md and this QA directory must stay 45db89d3… and the 127-entry manifest must verify.
No QA subagents used; the lead ran all cases (shared Simulator/emulator/Gradle state made parallel runners unsafe).
