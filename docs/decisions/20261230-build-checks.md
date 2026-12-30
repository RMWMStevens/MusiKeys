# Build checks

Source: what the build on GitHub checks. Only Roel's decisions are here.

## 1. How does GitHub check that the song files match the script that makes them?

**Decision:** the build itself checks it, only on GitHub (Roel, 2026-12-30).

**Alternatives**
- **A step in the build (chosen):** works with the access the machine already has; not run on your own computer.
- A separate step in GitHub's workflow file, added later.
- Give the machine's GitHub access the right to change workflow files.
- No check.

**Why:** not said; GitHub refused a change to the workflow file from the machine that made it. **Undo:** easy.
