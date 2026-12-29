# Security

## Reporting a problem

Use a private channel with [the maintainer](https://github.com/Sal7one). If GitHub offers **Report a vulnerability** on the repository's Security tab, use it. If you have no private contact, request one through an issue with no technical details. Include the affected revision, Android version, impact and minimal reproduction using synthetic media in the private report.

Never attach access tokens, signing keys, private media, full chat transcripts, unredacted diagnostics or live server URLs. If a credential was exposed, revoke or rotate it immediately.

## Maintaining the source

- Keep provider credentials in app settings. Keep release keys and signing properties outside the checkout. Avoid putting passwords on command lines.
- Use HTTPS for remote services. HTTP is supported for local deployments and transmits content and credentials in plaintext. Changing a server address clears its saved token. Configure the final URL directly because the LayerGen and SVG clients disable automatic redirects.
- Verify the [pinned sources](backends/craft/sources.lock.json) before native builds. Update both the wrapper checksums and the [inventory policy](scripts/check-source.py) when upgrading Gradle.
- Inspect the exact Git index and history before publication. The [source checks](.github/workflows/source-checks.yml) run with read-only repository access and no provider credentials. A clean automated scan still requires manual review of binary assets and attribution.
