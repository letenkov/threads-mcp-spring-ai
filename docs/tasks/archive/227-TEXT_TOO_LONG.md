# Report TEXT_TOO_LONG with the weighted length, limit and excess

[Issue #227](https://github.com/letenkov/threads-mcp-spring-ai/issues/227) · [Roadmap](../../ROADMAP.md) · Implemented · [v0.17.1](../../development/v0.17.1-review.md)

## Problem

The local validator reports INVALID_ARGUMENT with “Check tool arguments.” for an oversized post. An agent counting Unicode code points can miss the limit and repeat the same invalid request. This is separate from the upstream rejection handled in #210.

## Offline reproduction

On Java 21, validate 493 ASCII letters followed by 🚀😁. This is 495 code points but 501 units under PublishingService.validateText. The local validator rejected this length in v0.14.0 and v0.17.0. No live post is needed.

## Baseline on v0.17.0

A local Java 21 probe called `PublishingService.validateText` directly on the packaged classes.
No MCP client or Meta request was involved.

| ASCII letters followed by 🚀😁 | Weighted length | Observed | Required |
|---|---:|---|---|
| 491 | 499 | Accepted | Accepted |
| 492 | 500 | Accepted | Accepted |
| 493 | 501 | INVALID_ARGUMENT | TEXT_TOO_LONG, exceededBy 1 |
| 505 | 513 | INVALID_ARGUMENT | TEXT_TOO_LONG, exceededBy 13 |

Whitespace-only input returned INVALID_ARGUMENT and should keep that code.
Update the local validation assertion in `DesktopPostTest.distinguishPublishRejectionFromLocalValidation`.
Retain the checks for zero upstream calls and the distinct publish-stage error from #210.

## Acceptance criteria

- [x] Return TEXT_TOO_LONG with numeric actualLength, limit and exceededBy, plus retryable=false, for over-limit posts, replies and optional image captions. Explain the unit in the safe message.
- [x] Use the existing grapheme weighting and count the full input within the safety bound, including spaces, URLs and line breaks. Preserve the UTF-16 guard and other validation errors. Never echo text or silently truncate it.
- [x] Verify 499, 500 and 501 units, a larger overage, multiline text, compound emoji and unchanged handling of blank input and malformed Unicode. The example must report 501, 500 and 1.
- [x] Check the MCP error payload with offline fixtures. Reject before any Meta request. Keep confirmation requirements and upstream error mapping unchanged.
- [x] Update EN/RU troubleshooting, error examples and changelog.
