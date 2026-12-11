# Security notes

## Historical JWT signing-key fallback

Gitleaks identifies the same high-entropy JWT signing-key fallback in two historical revisions of
`src/main/resources/application.yml`:

- `7166f22fc6867c1a77c70bff129836b3cb6758bf`, line 162.
- `367fb060aee9b1d474afda1181fb22aa9324061a`, line 171.

The value is identical in both revisions. It is no longer present in the current application configuration: `jwt.secret` now requires `JWT_SECRET` from the runtime environment and has no committed fallback.

`.gitleaksignore` contains only these two exact historical fingerprints. Full-history scanning, current-tree scanning, Trivy, and all other Gitleaks rules remain enabled. Any different finding remains blocking.

**Residual risk:** the old signing key remains in published Git history. This exception does not erase it or prove that it was never used. The deployment owner must treat it as compromised: provision a new independent high-entropy `JWT_SECRET` through the secret manager, verify that no environment still uses the old value, and invalidate tokens/sessions signed with it where applicable. Rotation has not been independently verified in this workflow. Do not reuse the old value.

Removing these exceptions requires a coordinated history rewrite across every affected ref, clone, fork, and retained artifact, followed by a fresh full-history scan.
