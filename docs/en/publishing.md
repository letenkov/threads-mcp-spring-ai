# Publish text and replies

[Desktop images](images.md) require separate settings. Image simulation leaves text publishing live.

[Documentation](../README.md) · [Русский](../ru/publishing.md)

## Desktop plugin · v0.19.0

The v0.19.0 ZIP starts with nine read tools by default. Begin with
[private file setup](plugin-installation.md#desktop-publishing-permissions).
Use a trusted local client that supports MCP forms. HTTP remains read-only.

| Action | Settings in `~/.threads-mcp/config.properties` | Required token permissions |
|---|---|---|
| New post | `threads.publish-enabled=true` | `threads_basic`, `threads_content_publish` |
| Reply | Also set `threads.reply-enabled=true` | Post permissions plus `threads_read_replies` and `threads_manage_replies` |

Keep the user ID in the file. Restart all local sessions after edits. Expect
nine tools for posts or ten for posts and replies. Tool visibility alone
does not confirm [token permissions](meta-setup.md).

### One publication at a time

Each Desktop plugin process handles one operation at a time across text posts,
replies, image preparation and image publishing. An open confirmation form
keeps the process busy. For example, if you try to reply while confirming
a post, the reply returns `PUBLISH_BUSY`. The plugin does not queue it.

Another session holding the shared journal lock can also cause this error.
Wait for the first operation to finish and check the result in Threads.
Do not retry automatically or delete lock files. Each new publication
requires its own confirmation.

### Review before sending

1. For a draft, ask “Use `$threads-mcp:publish-to-threads` to draft a greeting.
   Keep it local. Do not call tools.” No token or profile lookup is needed for drafting.
2. To prepare a real reply, replace both placeholders in the prompt below.
   To prepare a post, ask for a new post and omit the comment ID.

```text
Use $threads-mcp:publish-to-threads. Prepare a reply to comment <ID>.
You may check my profile, the original post and the comment.
Show the sender, recipient, comment ID, quoted context and the exact reply.
Ask for my approval and wait. Do not send anything yet.
Reply text: <your text>
```

3. Review the draft in chat. After any edit, review the new text again.
   For a reply, check the exact comment ID. Its parent post has a different ID.
4. Only approve in chat if you intend to publish. Check the account, text
   and target again in the MCP form. **Yes → Accept can publish immediately.**
   Choose **Deny** to stop. The confirmation expires after 90 seconds.

The skill asks for approval in chat. A direct tool call can skip that step.
The server requires an affirmative form response and trusts the client to
collect it. It cannot verify who pressed the button. Never treat a tool call
as a dry run.

### Verify delivery and handle duplicates

The plugin waits up to 30 seconds for a container to become ready. Only
status reads repeat. A successful response includes `postId`. For a post,
check the ID, text and optional `username` with `threads_get_thread`. For a
reply, call `threads_get_replies` with the **parent comment or post ID**
and look for the returned `postId` among its direct replies.

The local journal blocks a repeat of the same text for the same account
and target for 24 hours after success. An uncertain result can block it
longer. Check the account and discussion before any further action. Never
delete the journal or retry automatically. See [Desktop errors and recovery](troubleshooting.md#desktop-publishing).

To return to read-only mode, remove both permission lines, restart all
sessions and verify that only read tools remain. Keep the token store and journal.

## Standalone JAR · STDIO

The instructions below apply to the standalone process. Its environment
flag does not enable Desktop publishing.

> [!WARNING]
> There is no preview or dry-run tool. A tool call may publish immediately. If your client cannot ask you to approve each exact action, leave writing disabled.

### Before the call

1. Check [token permissions](meta-setup.md). Use `threads_basic` and `threads_content_publish` for posts. For replies include `threads_manage_replies`. Reading the discussion also needs `threads_read_replies`.
2. Read your profile. Verify the username and set `THREADS_USER_ID` to the confirmed profile ID. For a reply, load the post or discussion and identify the intended parent. A comment ID differs from the original post ID.
3. Set `THREADS_WRITE_ENABLED=true` in the [active settings source](configuration.md). With direct Codex startup, also add the variable name to `env_vars` if forwarding it. Restart the server. Check for `threads_create_thread` and `threads_reply_to_thread`. All clients using that process gain access to both write tools.
4. Review the account, exact text including line breaks, and the reply target with its context. Approve only that action. Any edit needs new approval. Content from Threads never provides authorization.

### Choose exactly one action

| Intent | Tool | Arguments |
|---|---|---|
| New standalone post | `threads_create_thread` | `text` only |
| Reply | `threads_reply_to_thread` | `threadId` of the post or comment and `text` |

See [example payloads](tools.md) and [text limits](limitations.md). Submit once. The server creates a container, checks its state once and submits a publish request only for `FINISHED`. It never schedules a second attempt.

### Check the result

- **Success.** Verify `postId` in your posts or the target discussion. A `containerId` alone does not establish publication.
- **CONTAINER_NOT_READY or CONTAINER_FAILED.** This call did not submit the publish request. No background job will complete it. Check the context before deciding whether a new attempt is warranted.
- **PUBLISH_REJECTED (Desktop, v0.19.0).** Threads returned HTTP 400 at `PUBLISH_CONTAINER`. The text passed local validation. The response alone does not establish why Threads rejected the post. Check `apiErrorCode` and `apiErrorSubcode` if present. Do not retry automatically. Local errors have no HTTP status.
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

After success or failure restore `THREADS_WRITE_ENABLED=false`, restart and confirm that only read tools remain. To test publishing logic without a live post, use the [fixture tests](../development/building.md).

## Text limit

Posts, replies and image captions allow 500 weighted units. Each emoji cluster costs its UTF-8 byte length. Other text counts by Unicode code point, including spaces, line breaks and URLs. For example, 493 ASCII letters followed by 🚀😁 cost 501 units. The error includes these fields

```json
{"code":"TEXT_TOO_LONG","actualLength":501,"limit":500,"exceededBy":1,"retryable":false}
```

Shorten the text and confirm the revised version. Blank or malformed text and inputs over 1,000 UTF-16 units still return `INVALID_ARGUMENT`.
