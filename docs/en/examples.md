# 30 example prompts for Threads MCP

[Русский](../ru/examples.md) · [Installation](plugin-installation.md) · [Tool reference](tools.md)

For the [Desktop image preview](images.md), try “Show me how [absolute path] would look with the caption ‘My first photo 🌿’. Preview only.”

Open a **This computer** chat and copy a prompt below. Select the local
`threads-mcp` plugin for account access. Replace anything in square brackets
with your own details.

- **What do readers do next?** Compare [link clicks](#25-which-links-do-readers-open) and [posts people share](#30-which-posts-do-people-share).
- **What’s happening on Threads?** Find [recent posts](#19-what-are-people-saying-about-spring-ai) or [top posts by topic tag](#20-top-posts-by-topic-tag).
- **Who mentioned me?** Review [mentions from the past week](#23-who-mentioned-me-this-week) or [questions for me](#24-what-did-people-ask-me).
- **What interests my readers?** Check [weekly insights](#4-how-did-my-week-go) or [compare posts](#5-which-posts-got-the-most-reactions-per-view).
- **Who should I reply to?** Find [unanswered comments](#11-who-havent-i-replied-to-yet), then [prepare a reply](#15-reply-to-a-comment).
- **What should I post?** Start with a [draft](#13-draft-a-post) or [prepare a new post](#14-new-post).

Only examples 14 and 15 ask to publish after your approval.

## 1. Check access after a restart

```text
I just restarted the app. Check once whether threads-mcp can open my
profile. Keep my profile details private. If it fails, just give me the
error code if there is one. Don’t use the terminal.
```

## 2. My profile

```text
What does my Threads profile look like right now? Show my name, handle
and bio. Include a profile link and say if you built it from my handle.
```

## 3. Recent posts

```text
Remind me what I’ve been writing about on Threads. Put my 10 latest posts
in a table, newest first. Include the date, the first couple of lines
and a link for each post.
If the tool reports an error, stop after that call. For RATE_LIMITED,
show retryAfterSeconds if provided. Don’t wait or call another tool.
```

## 4. How did my week go?

```text
How did my last seven full days on Threads go in UTC?
Show daily views and weekly likes, replies, reposts and quotes.
Check my current follower count separately without a date range.
Flag any gaps in the data.
```

## 5. Which posts got the most reactions per view?

```text
Which of my last 10 Threads posts got the most interactions per 100 views?
Count likes, replies, reposts and quotes. Compare only posts with views
and complete data for the same period. Link to the top three.
Which posts did you leave out and why?
```

## 6. What are people saying about my latest post?

```text
Look through my last 10 Threads posts and pick the newest one with replies.
Show up to 20 comments on the post itself. Leave out replies to other
comments. Include dates and links. Tell me if there are more comments.
```

## 7. Reader questions

```text
What have people asked me under my five latest Threads posts?
Find questions I seem to have missed. Link to each one and suggest
a short answer. Flag any you’re unsure about.
Keep the drafts in this chat. Don’t send anything.
```

## 8. The busiest discussion

```text
Which of my last 10 Threads posts has the most replies according to
its stats? Read the whole discussion you can access. What do people
disagree about? Which questions keep coming up? Link to an example
of each. Tell me if you can see only part of the discussion or stats.
```

## 9. What can my plugin access?

```text
Can threads-mcp read my profile, recent posts, an individual post,
its stats, direct replies and the full discussion? Use one recent post
with comments for the checks. Show only what you checked, whether it
worked, how many records came back and any error codes. Flag skipped
checks. Keep account details and links private.
Don’t publish anything or use the terminal.
```

If some data is missing, check [permissions](meta-setup.md) and
[error codes](troubleshooting.md).

## 10. What should I write about next week?

```text
Look at my last 20 Threads posts. Which topics and formats attracted
views and which sparked conversation? Tell me how many posts you could
compare. Make it clear where you’re guessing.

Suggest one idea for each of the next seven days. Give me an opening
line, a question for readers and a way to measure how each post did.
Just give me the plan for now.
```

## 11. Who haven't I replied to yet?

```text
Look at my three latest Threads posts. Which reader comments haven’t
I answered directly? Check the replies under each comment so you don’t
count something I wrote elsewhere in the discussion.

Group the comments by post. Include the author, text and a link to each
comment. List anything you couldn’t verify separately. Don’t send anything.
```

## 12. Two ways to answer a reader

```text
Someone asked me, “How does this help you at work?” I want to explain
how I find unanswered comments on Threads. Give me two options.
Keep one short and show what I’d type into the chat in the other.
Use everyday language. Don’t access my account or send anything.
```

## 13. Draft a post

```text
Help me write a short Threads post. I used to open every discussion
by hand. Now I ask who I haven’t replied to yet. Start with that story
and end by asking how other people handle it.
Just show me a draft here. Don’t access my account or publish anything.
```

## 14. New post

**Examples 14 and 15 can publish to your account.** Check your
[plugin settings](publishing.md) first. After you agree in chat, you’ll see
a separate confirmation form. Check the sender, recipient and text.
Select **Deny** if anything looks wrong.

```text
I’d like to post this on Threads exactly as written. Check my profile
and show me which account I’ll be posting from and how the post will look.
Ask whether to publish it now and wait for my answer.

How do you decide which comments to answer first? 💬
```

## 15. Reply to a comment

If you just used example 11, you can name the reader and quote the comment
in the same chat. In a new chat, quote the opening words of a recent post.

```text
I’d like to reply to [author and quote] on Threads
under my recent post that starts with “[opening words]”.
Check my profile and find the comment. If you’re unsure who I mean
or I’ve already sent this reply, stop and tell me.

Show my handle, who I’m replying to, their comment and my full reply.
Ask whether to send it now and wait for my approval.

[My reply]
```

## 16. Did my post come through as written?

For examples 16 and 17, use the IDs returned after publishing. In the same
chat, you can also say “the post we just published” or “my latest reply to
that comment”.

```text
Check my Threads post [post ID]. Does the author match my profile?
If the author is missing, check whether the post appears among my 10
latest posts. Compare the text with the original, including line breaks
and emoji. Show any differences and link to the post.
Don’t change anything.

[Original text]
```

## 17. Where did my reply go?

```text
On Threads, did my reply [reply ID] appear directly under the comment
[comment ID]? Check that I’m the author of the reply and send me its link.
Tell me if there’s anything you couldn’t verify.
Don’t show other people’s messages or send anything.
```

## 18. What if posting failed?

```text
I got an error while posting on Threads. Don’t try to post again.
Check my profile and look for this exact text in my last 10 posts.
Show the date and link for each match. If you find nothing, tell me
how many posts you could check.

[Post text]
```

A post can still have gone through even if it’s missing from recent results.
See [how to check after an error](publishing.md).

## 19. What are people saying about Spring AI

Examples 19–24 require version 0.7.0 or later. Check [app permissions](meta-setup.md).
If search returns only your own posts, the results won’t tell you what others are saying.

```text
Use threads-mcp to find five recent posts that mention “Spring AI”.
Give me a one-sentence summary and a link for each post.
Tell me if all the posts are mine. Skip web search.
```

## 20. Top posts by topic tag

```text
Show me five top posts with the Java topic tag using threads-mcp.
I’m looking for people to follow. Give me each author’s handle,
what they write about and which post to read first. Link to the originals.
```

## 21. Five more posts

Send this in the same chat after example 19 or 20.

```text
Show me the next five results from that threads-mcp search.
Keep the same topic and sort order. Skip posts I’ve already seen
in this chat. Tell me if there’s no next page.
```

## 22. Ideas for my next post

```text
Use threads-mcp to find ten recent posts about [topic].
Which questions come up most often? Suggest three ideas for my next
post and link each idea to the post that inspired it.
If you find only a few questions, stick to those.
```

## 23. Who mentioned me this week

```text
Use threads-mcp to check who mentioned my profile in the past seven days.
Group posts by author. For each mention, give me the date,
a little context and a link to the post. If the list is empty,
say the API returned no mentions for that period.
```

## 24. What did people ask me

```text
Use threads-mcp to check the last ten mentions of my profile.
Pick out questions directed at me. Show each question, link to the post
and draft a short reply. Ask me for any facts you need.
Don’t send anything.
```

## 25. Which links do readers open

Examples 25–30 require version 0.8.0 or later and [`threads_manage_insights`](meta-setup.md). Demographics require at least 100 followers.

```text
Which five links in my posts got the most clicks in the past week?
Show the URLs without query parameters and the click counts. Don’t open the links.
```

## 26. Where my followers live

```text
Where do my Threads followers live? Show me the top five countries
and the top five cities in separate tables with the values Threads returned.
```

## 27. My audience by age

```text
Which age group is the largest among my followers?
Show every group from youngest to oldest with the original values.
```

## 28. My audience by gender

```text
Show my follower breakdown by gender as Threads returned it.
Keep any unknown category in its own row.
```

## 29. Do the numbers add up

```text
How many followers do I have now? Compare that number with the sum
of the age groups. Show any difference without guessing why.
```

## 30. Which posts do people share

```text
Which of my last ten posts got the most shares? Rank them by shares,
put reposts in a separate column and link to each post.
Flag any missing metrics.
```
