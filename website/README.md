# Threads MCP documentation site

[English](https://letenkov.github.io/threads-mcp-spring-ai/en/) · [Русский](https://letenkov.github.io/threads-mcp-spring-ai/ru/) · VitePress. [Design](DESIGN.md) · [Plan and review](development/implementation-plan.md)

Run from this directory with Node.js and npm. The site was tested on Node.js 26.

```sh
npm ci
npm run build
npm run preview
```

Open the [Russian](http://127.0.0.1:4173/threads-mcp-spring-ai/ru/) or
[English](http://127.0.0.1:4173/threads-mcp-spring-ai/en/) home page.
Run `npm test` in a second terminal here with the preview running. Install
the matching Chromium with `npx playwright install chromium` if needed.
The browser test stubs clipboard writes. It does not need a Threads account.

Stop the preview before rebuilding. For theme changes use `npm run dev`.
Restart after changing source documentation to regenerate `.generated/`.
Edit guides in the repository's `docs/en` and `docs/ru`. Update the navigation
in `scripts/content.mjs` when adding a guide. Each language has its own navigation, home page author credit and page metadata. Security and Roadmap
keep their bilingual source text. Release notes and the changelog stay in English
with a notice in the Russian edition. Old shared URLs redirect to Russian pages.

The home page takes the version from CHANGELOG.md, the release title from
docs/ROADMAP.md and the example count from both guides. A missing matching
release or inconsistent example numbering stops the build.

Tests include Chromium keyboard and mobile navigation, rendered links, metadata,
and an axe-core sample in both themes. Regenerate social.png with
`CARD=1 node scripts/audit.mjs` after building if the branding changes.
The sitemap, canonical URLs, language links and social cards use the selected site URL.
Crawlers can read the generated robots.txt at the domain root in the custom build.

## Switching the site address

The workflow tests both builds. The repository Actions variable `WEBSITE_TARGET`
selects the one artifact sent to Pages. An unset variable or `pages` selects
`https://letenkov.github.io/threads-mcp-spring-ai/`. Use `custom` for
`https://threadsmcp.ru/`. To preview that build locally, set
`export WEBSITE_TARGET=custom` in both terminals before building, previewing and
testing. Open `http://127.0.0.1:4173/ru/`. Unset the variable and rebuild to switch back.

Verify domain ownership in GitHub account settings. Coordinate the Pages custom
domain setting with the Actions variable, then run Documentation site on main.
Check DNS and the TLS certificate before enforcing HTTPS. Confirm old links
redirect to the corresponding pages. To roll back, remove the custom domain,
restore `pages` and rerun the workflow. Remove any unused DNS records pointing
to Pages before detaching an unverified domain.

## Blog

The Blog navigation in `scripts/content.mjs` lists the index and articles.
Maintain both indexes in `docs/{ru,en}/blog.md`. Map each selected
manuscript in `scripts/prepare.mjs` and include it in the website workflow paths.
Keep the English summary alongside the original manuscript. Editorial plans and
unlisted drafts stay outside the generated site.

## GitHub Pages

The `Documentation site` workflow runs on changes to this project
and the selected documentation sources. Pull requests build and test without deployment
permissions. A push to main or a manual run on main publishes the tested
`.vitepress/dist` directory to the `github-pages` environment. The repository must
use GitHub Actions as its Pages source. The default target needs no custom domain.

After deployment the workflow checks the project root, both home pages, direct
installation links, sitemap and social image. Check the release link from each
home page against the published assets. To roll back, revert the site changes via
a reviewed PR and let the main workflow build again.
