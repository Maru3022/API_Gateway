# Security notes

## Historical Gitleaks finding: synthetic JWT test fixture

Gitleaks reports one historical JWT-shaped fixture in
`src/test/java/com/example/api_gateway/JwtUtilTest.java`, commit
`3917fddab56d04bb0c0476b84647a7f936ddbf61`, line 51.

The old value was an invalid test fixture with a deliberately fake signature. It was not signed with the Gateway signing key and is not a usable bearer token. The current test constructs an expired JWT with a test-only key and verifies the validation path; the old literal is not present in the current source tree.

`.gitleaksignore` contains only the exact historical fingerprint for that fixture. It does not disable JWT detection or suppress other findings. The historical object remains in published Git history; this exception documents a non-secret test fixture and is not a claim that Git history was rewritten.

The full-history Gitleaks job remains enabled.
