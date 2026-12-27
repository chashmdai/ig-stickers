# Security policy

## Reporting a vulnerability

Please do not open a public issue. Use
[private vulnerability reporting](https://github.com/chashmdai/ig-stickers/security/advisories/new): only the
maintainer can read it. You can write in English or Spanish.

Include the app version, the Android version, the steps to reproduce the problem and its impact. **Never attach a
password, a cookie, a session token or a full network capture.** Replace those values before sending a log.

This is a personal project maintained in spare time, so there is no guaranteed response time.

## Supported versions

Only the [latest release](https://github.com/chashmdai/ig-stickers/releases/latest) receives fixes.

## What is in scope

- Exposure of the Instagram session: storage, logs, backups, screenshots or requests to the wrong host.
- Uploads that happen without confirmation, or that create duplicates.
- Memory safety or crashes when opening a crafted image, video or audio file.
- An APK published here whose signature does not match the certificate below.

Vulnerabilities in Instagram itself belong to [Meta's bug bounty program](https://bugbounty.meta.com/).

## Verifying a release

Every APK is signed with the same certificate. Its SHA-256 fingerprint is:

```text
7ca00a438e4222f9118837d8793eb2d515df9788508370ad60f5ddbb1bbe93cf
```

```bash
apksigner verify --print-certs IG-Stickers-1.0.2.apk
```
