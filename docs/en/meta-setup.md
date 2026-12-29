# Connect a Threads account

[Documentation](../README.md) · [Русский](../ru/meta-setup.md) · v0.12.0

If you only want to check installation, use the [credential-free test](getting-started.md).
For live data you need a Threads profile and a **Threads user access token** for that profile.
An app ID, app secret or Facebook token will not work.

## 1. Set up a test profile

1. Sign in at [Meta for Developers](https://developers.facebook.com/apps/). If prompted, register as a developer and complete the account checks.
2. Select **Create App**, provide a name and contact address, then choose **Access the Threads API**. For personal testing keep the app in development mode. Existing app owners can start in **Use cases → Customize**.
3. Under **App roles**, invite your Threads username as a **Threads Tester**. In [Threads](https://www.threads.com/) sign in as that user and look under **Settings → Account → Website permissions → Invites**. Accept the correct app. Confirm that the invitation is no longer pending in Meta.

Menu names vary by account and dashboard version. If a control is missing, check the selected app, profile and role before changing the app's visibility.

## 2. Choose permissions

Start with the first row. Add the permissions for the actions you actually use in the Threads use case. This is the permission set used by this project.

| Task | Permissions (add to the first row) |
|---|---|
| Profile and posts | Start with `threads_basic` |
| Account and post insights | `threads_manage_insights` |
| Replies and conversations | `threads_read_replies` |
| Publish text | `threads_content_publish` |
| Respond to a post or comment | `threads_content_publish` and `threads_manage_replies` |

The v0.12.0 Desktop ZIP also needs `threads_read_replies` for replies so it can check the target.

For the original six tools use the first three rows. Keep [publishing](publishing.md) disabled during setup. Granting app permissions and enabling tools in the server are separate steps.

### Optional permissions for search and mentions

Search and mentions use two [read tools](tools.md#threads_search_posts). Alongside
`threads_basic`, search needs `threads_keyword_search` and mentions need
`threads_manage_mentions`. Select only the permissions you use in your app’s
Threads settings. Verify each call independently. If the token lacks a grant,
authorize again through Meta. Keep tokens out of chat. A denied request returns
`PERMISSION_DENIED`. An empty page is a successful read.

For public search, also check [Meta’s approval of the search permission](https://developers.facebook.com/documentation/threads/keyword-search#permissions) for the app that issued the token. A token with `threads_keyword_search` can search your own posts while approval is pending.

## 3. Issue a user token

Under **Threads → Customize → Settings**, look for **User Token Generator** next to the accepted profile. If available, select **Generate Access Token**. Alternatively, in [Graph API Explorer](https://developers.facebook.com/tools/explorer/) select your app and the Threads domain if available. Proceed only when the token is for Threads. Verify the profile, permissions and expiry before saving it privately.

> [!IMPORTANT]
> If Meta requests an OAuth redirect URI, this server cannot handle it. Use an available tester flow or a real callback you control for your own OAuth app. Never use an unrelated URL, the Inspector address or a placeholder. This JAR also provides no uninstall or data deletion callback.

See [Meta's authorization guide](https://developers.facebook.com/documentation/threads/get-started/get-access-tokens-and-permissions) and the [official Threads API collection](https://www.postman.com/meta/threads/collection/dht3nzz/threads-api).

## 4. Check the identity

[Configure the server](configuration.md), restart it and call `threads_get_profile` with `{}`. Compare `username` with Threads, then set `THREADS_USER_ID` to the returned `id` and restart. Stop on mismatch. Adding permissions in the dashboard may require fresh authorization. Check the grants on the **issued token** before trying again.

## Choose a renewal mode

Manual mode works with the released JAR. For [managed tokens](configuration.md#managed-tokens)
in v0.12.0, verify the token type with the issuer. Keep the issue
and expiry times for a long-lived token. If you cannot confirm the type, stay
in manual mode. The server does not handle browser sign-in or restore revoked grants.
