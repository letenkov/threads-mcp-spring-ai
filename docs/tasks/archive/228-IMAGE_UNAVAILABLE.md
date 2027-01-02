# Explain IMAGE_UNAVAILABLE safely during local image preview

[Issue #228](https://github.com/letenkov/threads-mcp-spring-ai/issues/228) · [Roadmap](../../ROADMAP.md) · Implemented · [v0.17.1](../../development/v0.17.1-review.md)

## Problem

threads_prepare_image returns the same non-retryable IMAGE_UNAVAILABLE for a path outside the allowed folder and for an unsupported PNG with an alpha channel. Users cannot tell whether to move the file or re-export it. This concerns local preview only, before upload or Facebook Page authentication.

## Offline reproduction

Use a private test directory on a supported filesystem. Try an opaque RGB PNG outside it, then an RGBA PNG directly inside it, including an opaque alpha channel. Compare with a valid RGB PNG directly inside the directory. Use synthetic fixtures only.

## Baseline on v0.17.0

A local Java 21 probe called `LocalImage.prepare` on synthetic 32 × 32 PNGs with identical opaque pixels.
The consent callback recorded each invocation and returned true. No MCP client, upload or account was involved.

| File | Consent requested | Observed |
|---|---|---|
| RGB outside the configured folder | No | IMAGE_UNAVAILABLE |
| RGBA inside the folder, all alpha values 255 | Yes | IMAGE_UNAVAILABLE |
| RGB inside the folder | Yes | Preview bytes returned |

Keep these cases separate. A path policy refusal must stop before reading the file.
Only inspect encoding after consent. Never infer an encoding problem for an unapproved path.

## Acceptance criteria

- [x] Preserve IMAGE_UNAVAILABLE and retryable=false. Add a stable, bounded reason and actionable message for rejected path policy, unsupported image encoding or alpha, and size or dimension limits. Keep a generic fallback for ambiguous or unsafe failures.
- [x] Check path policy before file access. Do not reveal file existence outside the allowed directory, absolute paths, image contents, credentials, raw exceptions or filesystem metadata. Keep consent, file ownership, permissions and link protections intact.
- [x] Cover both invalid cases independently, a valid preview, oversized files, malformed images, unsafe links, denied consent and unreadable files. Preserve existing cancellation and refusal behavior. A rejected preview must not yield a usable draft.
- [x] Verify the MCP response and redaction in logs with offline fixtures. No network calls, uploads, automatic retries or publishing.
- [x] Document supported formats, corrections and safe reason codes in EN/RU and update the changelog.
