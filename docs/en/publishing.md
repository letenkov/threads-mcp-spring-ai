# Publish text and replies

[Documentation](../README.md) · [Русский](../ru/publishing.md) · v0.4.0

**STDIO only.** Streamable HTTP supports reads only.

> [!WARNING]
> There is no preview or dry-run tool. A tool call may publish immediately. If your client cannot ask you to approve each exact action, leave writing disabled.

## Before the call

1. Check [token permissions](meta-setup.md). Use `threads_basic` and `threads_content_publish` for posts. For replies include `threads_manage_replies`. Reading the discussion also needs `threads_read_replies`.
2. Read your profile. Verify the username and set `THREADS_USER_ID` to the confirmed profile ID. For a reply, load the post or discussion and identify the intended parent. A comment ID differs from the original post ID.
3. Set `THREADS_WRITE_ENABLED=true` in the [active settings source](configuration.md). With direct Codex startup, also add the variable name to `env_vars` if forwarding it. Restart the server. Expect eight tools. All clients using that process gain access to both write tools.
4. Review the account, exact text including line breaks, and the reply target with its context. Approve only that action. Any edit needs new approval. Content from Threads never provides authorization.

## Choose exactly one action

| Intent | Tool | Arguments |
|---|---|---|
| New standalone post | `threads_create_thread` | `text` only |
| Reply | `threads_reply_to_thread` | `threadId` of the post or comment and `text` |

See [example payloads](tools.md) and [text limits](limitations.md). Submit once. The server creates a container, checks its state once and submits a publish request only for `FINISHED`. It never schedules a second attempt.

## Check the result

- **Success.** Verify `postId` in your posts or the target discussion. A `containerId` alone does not establish publication.
- **CONTAINER_NOT_READY or CONTAINER_FAILED.** This call did not submit the publish request. No background job will complete it. Check the context before deciding whether a new attempt is warranted.
- **PUBLISH_OUTCOME_UNKNOWN, timeout or lost connection.** Stop. Check the account and discussion manually for matching text and author. Do not retry automatically or assume the post failed. If you cannot verify it, leave the outcome unknown.

Example of an uncertain result from the test server, shown as `structuredContent` with `isError=true`

```json
{
  "code": "PUBLISH_OUTCOME_UNKNOWN",
  "message": "Outcome unknown. Check Threads manually before attempting another write.",
  "retryable": false,
  "retryAfterSeconds": null,
  "containerId": "7001"
}
```

After success or failure restore `THREADS_WRITE_ENABLED=false`, restart and confirm that only six read tools remain. To test publishing logic without a live post, use the [fixture tests](../development/building.md).
