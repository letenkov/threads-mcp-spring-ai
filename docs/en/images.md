# Desktop images

[Русский](../ru/images.md) · [Tools](tools.md) · [Plan](../development/v0.6.0-plan.md)

Enable images separately. **Images default to offline simulation.** Only explicit live mode can send an image to Meta. **Text posts and replies are still live.** Use a synthetic Page credential and a test image. Desktop receives the PNG and may include it in chat context.

Local build — `target/desktop-import/threads-mcp-0.18.0.zip`

## Enable the preview

1. Only proceed if you intend to enable real text posting. The existing private `~/.threads-mcp/config.properties` needs `threads.publish-enabled=true`. Replies are optional. Keep all other settings and `token.json`.
2. Create a dedicated private directory directly under your home directory, for example `mkdir -m 700 "$HOME/Threads Media"`. Place an opaque PNG or JPEG directly inside. No links or nested files. The [supported subset](../development/v0.6.0-plan.md) limits both input and output PNG to 8,000,000 bytes each, with up to 4096 pixels per side and 16 million pixels total.
3. Create `images.properties` with mode 0600 under `~/.threads-mcp` (0700). You must own both. No links. Use UTF-8 and a literal absolute path without quotes or environment variables. Example for offline testing with synthetic values

```properties
images.enabled=true
images.directory=/Users/demo/Threads Media
facebook.page-id=73
facebook.page-access-token=synthetic-page-credential-123
```

4. Restart the server and check the tool count for your build. Invalid settings disable images alone. Registration happens at startup. Calls without client forms return `FORM_UNAVAILABLE`.

| Desktop configuration | v0.18.0 |
|---|---:|
| Read only | 9 |
| Text posts | 10 |
| Text posts and replies | 11 |
| Image simulation, without / with replies | 12 / 13 |
| Live images, without / with replies | 12 / 13 |

## Try the simulation

Ask “Preview /Users/demo/Threads Media/same.png without a caption and stop.” Check the full path before allowing one read. Expand the tool result to see the PNG.

- `threads_prepare_image(path, text?)` returns `PREVIEW_ONLY`, `mode` (`simulation` or `live`), a PNG, `draftId`, `ttlSeconds` and `details` with configured IDs, path, caption, dimensions and byte count. There is no online identity check. A new snapshot replaces the previous one.
- Only for an explicit simulation, after separate consent in chat, use `threads_publish_image(draftId)`. The form needs three independent positive choices to simulate upload, publication and deletion. `SIMULATED_ONLY` returns an `operationId`. No post exists. Stop on refusal or error without retrying.

Expand the simulation result. On success, expect `simulation.stage=COMPLETE`, `verified=true`, `cleanup=CONFIRMED` and `rechecked=true`. These fields describe local fixtures only. The first verification compares the post image with the snapshot. The second runs after simulated deletion of the Facebook copy. On `SIMULATION_STOPPED`, record the stage and stop. There is no real post ID or link.

Each form allows up to 90 seconds. A single-use snapshot stays in memory for up to five minutes in the same session. The server never reopens the file for simulation. Edits require a fresh preview. Real uploads could be transcoded, accessible by link and leave residual copies.

## Interrupted simulations

After all three confirmations the server uses `~/.threads-mcp/image-simulation.json` and its sibling `image-simulation.lock` (0600). Keep both files. The journal stores operation IDs, timestamps, phases, synthetic object IDs and a fingerprint. It contains no caption, image, path, URL or token. Anyone with the file could test guesses about the inputs. Keep it private.

A new draft with the same account, exact caption and prepared PNG returns `ALREADY_SIMULATED` for 24 hours after completion, even after changing the Page or token. [`PUBLISH_BUSY`](publishing.md#one-publication-at-a-time) means another operation is in progress or the journal is locked. On `PUBLISH_STATE_UNAVAILABLE` check permissions and free space. Never reset a damaged journal to bypass a block.

For `SIMULATION_STOPPED` or `SIMULATION_UNRESOLVED` stop and inspect the operation locally. From the extracted plugin directory run

```sh
java -jar server/threads-mcp-spring-ai.jar --inspect-image-simulations
```

This reads the existing journal without starting the server. No operation resumes automatically. A phase ending in ING indicates intent, with no confirmed outcome for that step. Missing confirmation can block duplicates indefinitely. After review, only the owner may append `--acknowledge <operationId>` to the inspection command in a terminal and type `ACK <operationId>` with the actual UUID. This removes one unfinished simulation record only. Confirmed synthetic posts stay protected for at least 24 hours. Any new attempt needs a fresh preview and consent.

## Connection check

### From a terminal in v0.18.0

After starting Desktop with publishing enabled and images in `live` mode, open a terminal in the JAR directory.

```sh
java -jar threads-mcp-spring-ai.jar --check-image-connection
```

Review the expected Threads profile and Facebook Page IDs. Type `CHECK` to allow both reads or press Enter to cancel. The command uses `~/.threads-mcp`, accepts no token arguments and never refreshes credentials. It needs no image and leaves the publication journal untouched.

The command checks Threads first, then Facebook, stopping at the first failure. It writes the result and stage to stderr. Matching IDs do not establish upload, publication or deletion permissions.

| Exit code | Meaning |
|---|---|
| 0 | Both IDs matched |
| 1 | Cancelled or end of input |
| 2 | Extra arguments, unavailable terminal or invalid settings |
| 3 | Check failed. Inspect `stage` and `reason` if present |

`IDENTITIES_VERIFIED` means both IDs matched. For `IDENTITY_CHECK_FAILED`, inspect `stage`. At `THREADS_PROFILE` the Page was never queried. At `FACEBOOK_PAGE` Threads passed. A reason such as `IDENTITY_MISMATCH` indicates a different account. Never share credentials or retry a post for diagnosis.

### Moving from v0.8.0

In v0.8.0 the extra diagnostic tool brings the live catalog to 12 tools without replies or 13 with replies. In v0.18.0 the two modes have identical tool names.

Replace saved calls to `threads_check_image_connection` with the terminal check above. From the unpacked plugin root use `java -jar server/threads-mcp-spring-ai.jar --check-image-connection`. The owner confirms in the terminal. Publishing independently checks both IDs again before upload.

If a workflow still requires the old MCP tool, disable v0.18.0, reinstall the [v0.8.0 plugin](../releases/v0.8.0.md) and restart Desktop. Keep the private settings, tokens and journals intact. Do not retry pending writes.

## Live image publishing

Experimental live mode. Live acceptance and the platform policy review are pending. Keep the four-line configuration above for simulation. For an authorized live test, set the actual Page ID and its Page token in the private file, add `images.mode=live` and restart. Remove that line or use `images.mode=simulation` and restart to return to simulation. An unknown mode disables all image tools.

1. Request a preview only. Check `mode=live`, the sender, Page ID, full path, PNG and caption. Preview alone never uploads the file. Verify the Threads profile separately before agreeing to publish.
2. Only for a real post, agree in chat to this exact draft, temporary upload and cleanup. The second form must say **РЕАЛЬНАЯ ПУБЛИКАЦИЯ**. Any negative choice stops the operation. The server checks identities before upload. Facebook may transcode the PNG. Anyone with the CDN link may be able to read it. Copies may remain.
3. `PUBLISHED` requires a post ID, verification, cleanup and another successful check. `PUBLISHED_INCOMPLETE` includes the received post ID. Check the stage and cleanup before taking any action. `PUBLISH_OUTCOME_UNKNOWN` means the outcome is uncertain. On `IMAGE_STOPPED`, check whether a Facebook copy remains. Never repeat a failed or uncertain write.

Keep `~/.threads-mcp/image-publication.json` and its sibling `image-publication.lock` private. Completed matches are blocked for 24 hours (`ALREADY_PUBLISHED`). Unresolved writes may block indefinitely (`IMAGE_UNRESOLVED`). Inspect locally from the unpacked plugin with `java -jar server/threads-mcp-spring-ai.jar --inspect-image-publications`. Compare the operation and object IDs with both services. Inspection cannot clear or resume live operations. See the [request sequence and JPEG limits](../development/threads-api.md#local-image-simulation).

### Reconcile a published image

During image publication the server can make one extra TLS connection attempt across all Graph and CDN reads. This applies only to `TLS_BEFORE_SEND` before a GET. The server waits one second within the current time limit and checks permissions and the journal again. POST and DELETE requests never retry. The standalone connection check still makes one attempt per identity.

The server allows 30 seconds through publication. After a confirmed post ID it allows 15 seconds for verification, 20 for cleanup and 15 for rechecking the post. The overall network budget is 80 seconds. These limits do not extend draft validity or override client cancellation.

Check `timing.stageMs` and `timing.elapsedMs`. The last attempted request appears in `lastRequest`, with its duration in `lastRequestMs` and time left at its start in `remainingAtRequestMs`. The label alone cannot confirm delivery. `retriedTls` indicates use of the extra TLS attempt. A timeout during deletion leaves cleanup uncertain. Do not retry DELETE.

A TLS failure concerns one request. `TLS_BEFORE_SEND` means that request did not reach HTTP dispatch. `TLS_EXCHANGE_FAILED` means dispatch began and delivery is uncertain. `TLS_RESPONSE_FAILED` means the response body could not be read. `TLS_CLOSE_FAILED` means closing the connection failed after a response was read. Older `TLS_FAILED` results cannot distinguish these cases. Never infer deletion from a broken connection or HTTP status alone.

1. Inspect the live journal. Only `PUBLISHED`, `VERIFIED`, `DELETING` and `DELETED` with a known post ID qualify. Do not retry the post or deletion.
2. Confirm deletion of the exact temporary Facebook photo, then verify the Threads post ID, author, caption and image. Missing access alone does not prove deletion. Leave unresolved records untouched if unsure. Any manual deletion requires separate approval.
3. In an interactive terminal run `java -jar server/threads-mcp-spring-ai.jar --reconcile-image-publication <operationId>`. Replace the placeholder with the UUID. Check the displayed IDs. Type `VERIFIED <postId> DELETED <photoId>` with the actual IDs, then the operation UUID. Press Enter to cancel.

This command records the owner's checks locally. It makes no network requests. `RECONCILED` preserves IDs and blocks duplicates for 24 hours from confirmation. It is distinct from automatic `COMPLETE`. Older preview builds cannot read this phase. Update all running image clients first.

### If the operation stops at SOURCE

Check `diagnostic.reason`, `publication` and `cleanup`. Facebook has already received the photo. The server has not created a Threads container. Never retry automatically.

- `PHOTO_OWNER_MISMATCH` blocks automatic deletion because Page ownership could not be verified.
- `SOURCE_METADATA_INVALID` or `SOURCE_SIZE_UNAVAILABLE` means the server could not select a matching copy.
- `CDN_URL_REJECTED`, `ADDRESS_REJECTED`, `CDN_PEER_MISMATCH` and `CDN_BODY_INVALID` identify failures validating the URL, address or CDN response.
- `UNSUPPORTED_PROFILE` indicates a rejected color profile. Only one known uRGB profile is allowed when comparing a CDN JPEG. Local files still reject ICC profiles.
- CDN verification accepts a limited subset of progressive JPEGs. Local input still requires a baseline JPEG or supported PNG.
- `IMAGE_DECODE_FAILED`, `DIMENSIONS_MISMATCH` and `PIXELS_MISMATCH` distinguish decoding failures from size and pixel differences. JPEG recompression can alter sharp color boundaries. Even with matching dimensions, the check stops if differences exceed the allowed limits.

## Page credential

Local previews do not require a real Page token. See [Meta’s long-lived token guide](https://developers.facebook.com/docs/facebook-login/guides/access-tokens/get-long-lived/).

1. Obtain a Facebook User token for the selected Page in your Meta app. The experiment used `pages_show_list`, `pages_read_engagement` and `pages_manage_posts`. Live permission requirements still need verification.
2. Exchange it for a long-lived User token in a trusted environment following Meta’s instructions. Keep the app secret outside the plugin.
3. Use that token for [GET /{page_id}?fields=name,access_token](https://www.postman.com/meta/facebook/http-request/23987686-3140b0f8-248a-4107-87ae-f321759ac3c7). Check the Page and inspect the resulting Page token in [Meta’s debugger](https://developers.facebook.com/tools/debug/accesstoken/).
4. Long-lived Page tokens can have no fixed expiry and can still be revoked. Rotate the credential manually in the private plaintext file and restart. Keep tokens out of chat, Git, ZIP files and command arguments. Threads token renewal is independent.

## Disable and roll back

Set `images.enabled=false` or move the file out of the directory. Once detected, including after a form, changed settings or revoked posting permission disable image operations until restart. To roll back, reinstall the v0.5.0 ZIP and restart. Both original file formats remain unchanged.

## Preview errors

For `IMAGE_UNAVAILABLE` check `reason` before preparing a new preview. The server returns `retryable=false`.

- `PATH_POLICY` — use an absolute path to a simple filename such as `photo.png` directly inside the configured directory. The server checks the path before asking to read.
- `UNSUPPORTED_FORMAT` — export a non-interlaced 8-bit RGB PNG without alpha, even if all pixels are opaque, or a baseline JPEG.
- `SIZE_LIMIT` — reduce each side to 4096 pixels or less and the total to 16 million pixels. Both the source and converted preview must fit in 8,000,000 bytes each.
- `UNAVAILABLE` — check access and export a fresh local copy. The server withholds filesystem details.
