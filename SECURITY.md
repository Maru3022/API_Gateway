# Security notes

## Historical Gitleaks findings

The full-history scan identified two historical findings. Both source paths are absent from the current branch tree; neither is part of the current runtime source.

1. `src/test/java/com/example/api_gateway/JwtUtilTest.java`, commit
   `3917fddab56d04bb0c0476b84647a7f936ddbf61`, line 51, rule `jwt`.
   The value was a fixed JWT used only by `validateTokenRejectsExpiredToken()`; the test asserts that validation returns false. The test file and token are not present in the current branch tree.

2. `pr5-fail.log`, commit
   `fa8b2b80c2513c6b68c5bf042cf872424b88b2cf`, line 1535, rule `generic-api-key`.
   The finding was Spring Boot's generated default security password printed during an application startup in a failed CI run. It was not supplied by a deployment secret or external account. The log file is not present in the current branch tree; the associated CI process has ended, so that generated in-process password is no longer usable.

`.gitleaksignore` contains only those two exact historical fingerprints. The workflow still scans full Git history and the current tree, and Trivy/CodeQL remain enabled. No rule is disabled, and any different finding remains blocking.

These exceptions do not erase the historical strings from published Git history. Removing them requires a coordinated history rewrite across every affected ref, clone, fork, and retained artifact, followed by a fresh full-history scan.
