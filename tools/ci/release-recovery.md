# Recover an interrupted publication

A second build can produce a different digest even for the same commit. The promotion step refuses to replace a version tag.

1. Record the release SHA, candidate digest and workflow identity from the original job. Inspect the version and latest tags with `docker buildx imagetools inspect`.
2. Verify the existing digest using the exact Cosign identity and issuer from that job. Check the version and revision, then use `bash tools/ci/check-candidate.sh IMAGE@DIGEST VERSION` on the original digest with the PR smoke workflow prerequisites installed.
3. If the version already points to the verified digest, recover only the missing release assets from that same build. Check their provenance and checksums before uploading individual missing files. Preserve all existing files.
4. If the original artifacts or provenance are unavailable, or the version points elsewhere, stop. Publish a new patch version after investigating. Never replace a version to make a retry pass.
5. If only latest is missing, confirm that no newer version has shipped before promoting the original signed digest.

Use **Release candidate smoke** in Actions to test the complete Docker path without publishing an image, signing it or creating a release.
