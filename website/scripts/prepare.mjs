import { readFileSync, writeFileSync, mkdirSync, rmSync, readdirSync, lstatSync } from 'node:fs'
import { dirname, posix } from 'node:path'
import { languages, pages, shared, repo, prompts, promptCount, releaseInfo } from './content.mjs'
import { base, site } from './site.mjs'

// Only explicitly selected manuscripts are included in the site.
const articleSources = new Map([
  ['en/blog/why-mcp','editorial/habr/why-mcp/summary.en.md'],
  ['ru/blog/why-mcp','editorial/habr/why-mcp/ARTICLE.md']
])
const sources = new Map(Object.entries(shared))
for (const lang of languages) for (const page of pages)
  sources.set(articleSources.get(lang+'/'+page) ?? 'docs/'+lang+'/'+page+'.md',lang+'/'+page)
for (const name of readdirSync('../docs/releases'))
  if (/^v\d+\.\d+\.\d+\.md$/.test(name)) sources.set('docs/releases/'+name,'releases/'+name.slice(0,-3))

function read(source) {
  if (!lstatSync('../'+source).isFile()) throw new Error(source)
  return readFileSync('../'+source, 'utf8').replaceAll('\r\n','\n')
}
const release = releaseInfo(read('CHANGELOG.md'),read('docs/ROADMAP.md'))
if (!sources.has('docs/releases/v'+release.version+'.md')) throw new Error('Missing release notes')
rmSync('.generated', { recursive:true, force:true })
function write(path, data) {
  mkdirSync(dirname('.generated/'+path), {recursive:true})
  writeFileSync('.generated/'+path, data)
}
const localized = route => /^(ru|en)\//.test(route)
function links(line, source, lang) {
  return line.replace(/\]\(([^)\s]+)\)/g, (original, href) => {
    if (/^(?:#|https?:|mailto:)/.test(href)) return original
    const [file, hash] = href.split('#')
    const path = posix.normalize(posix.join(dirname(source),file))
    let route = sources.get(path)
    if (path === 'docs/README.md' && !hash) route = lang + '/'
    if (route && !localized(route)) route = lang+'/'+route
    const dest = route ? '/'+route : repo+'/blob/main/'+path
    return ']('+dest+(hash ? '#'+hash : '')+')'
  })
}

function documentPage(source, route, lang) {
  let text = read(source)
  if (source.startsWith('docs/'+lang+'/')) {
    // Drop the repository navigation only at the start of the guide.
    text = text.replace(/^(# [^\n]+\n\s*)\[(?:Documentation|Документация|English|Русский)\].*?\n/, '$1')
  }
  let fenced = false
  text = text.split('\n').map(line => {
    if (line.trimStart().startsWith('```')) fenced = !fenced
    return fenced ? line : links(line,source,lang)
  }).join('\n')
  if (!localized(route)) {
    const english = route==='changelog'||route.startsWith('releases/')
    const header = lang==='ru'
      ? {changelog:'История изменений',security:'Безопасность',roadmap:'План развития'}[route]
      : {roadmap:'Roadmap'}[route]
    if (header) text=text.replace(/^# .+/, '# '+header)
    if (english && lang==='ru') {
      text=text.replace(/^# (.+)\n/, (_,name)=>'# '+(route==='changelog'?name:'Релиз '+name)+
        '\n\n_На английском языке · [Оригинал на GitHub]('+repo+'/blob/main/'+source+')_\n')
    }
  }
  return text
}

// Keep the author's manuscript intact. Only the listed images enter the build.
const illustrations = {
  '01-documentation': 'Главная страница документации Threads MCP v0.8.1',
  '02-mcp-architecture': 'Путь запроса от пользователя через клиент и Threads MCP к Meta API',
  '03-integration-comparison': 'Прямые интеграции и подключение клиентов через общий MCP-сервер',
  '04-component-architecture': 'От MCP-инструментов до API Threads и управления токенами',
  '05-github-releases': 'Страница GitHub Releases с выпуском v0.8.1',
  'IMG-06': 'Форма подтверждения публикации в Desktop',
  'IMG-07': 'Отчёт за 19–25 декабря 2026 года по опубликованным постам',
  'IMG-08': 'Разрешения приложения в консоли Meta',
  '09-ai-engineering-workflow': 'Этапы работы с ИИ от требований до обратной связи',
  '10-code-review-feedback': 'Замечания разработчика к классу ThreadsApiClient и ответ автора проекта'
}
for (const name of Object.keys(illustrations)) {
  write('public/blog/why-mcp/'+name+'.png',readFileSync('../editorial/habr/why-mcp/images/'+name+'.png'))
}
function illustrate(text) {
  return text.replace(/^\[Вставить (?:скриншот|диаграмму) (?:IMG-)?(\d{2}).*\]$/gm, (_, id) => {
    const name=Object.keys(illustrations).find(key=>key.startsWith(id+'-')||key==='IMG-'+id)
    if (!name) throw new Error('Missing blog image '+id)
    return '!['+illustrations[name]+'](/blog/why-mcp/'+name+'.png)'
  })
}

function whyMcpPage(body,lang) {
  const article=lang==='ru' ? illustrate(body) : body
  const heading=lang==='ru' ? 'Читать на других площадках' : 'Read in Russian on'
  const medium='https://medium.com/@letenkov/зачем-нужен-mcp-если-уже-есть-rest-api-как-я-писал-сервер-для-threads-на-java-и-spring-ai-c368c535bf9c'
  const habr='https://habr.com/ru/articles/1126126/'
  const vc='https://vc.ru/ai/3356741-zachem-nuzhen-mcp-dlya-integratsii-s-threads-i-chatgpt-na-java-i-spring'
  const links=`[Medium](${medium}) · [${lang==='ru'?'Хабр':'Habr'}](${habr}) · [VC.ru](${vc})`
  return article.replace(/^# .+$/m,title=>`${title}\n\n${heading} · ${links}`)
}

let expectedCount
for (const lang of languages) {
  for (const [source, route] of sources) {
    if (localized(route) && !route.startsWith(lang+'/')) continue
    const target = localized(route) ? route : lang+'/'+route
    const body = documentPage(source,route,lang)
    write(target+'.md',route===lang+'/blog/why-mcp' ? whyMcpPage(body,lang) : body)
  }
  const text = read('docs/'+lang+'/examples.md')
  const count = promptCount(text)
  if (expectedCount && count!==expectedCount) throw new Error('Example counts differ across languages')
  expectedCount=count
  const meta = {layout:'page',sidebar:false,title:'Threads MCP',titleTemplate:false,
    lang,...release,count,examples:prompts(text)}
  write(lang+'/index.md','---\n'+JSON.stringify(meta)+'\n---\n\n<Home />\n')
}

// Preserve previously shared links, including their fragments, under the project base.
for (const route of ['', ...sources.values()].filter(route=>!localized(route))) {
  const target=base+'ru/'+route+(route?'.html':'')
  write('public/'+(route||'index')+'.html',`<!doctype html><html lang="ru"><head>
<meta charset="utf-8"><title>Threads MCP</title><link rel="canonical" href="${site}ru/${route}${route?'.html':''}">
<script>location.replace('${target}'+location.search+location.hash)</script>
<meta http-equiv="refresh" content="0;url=${target}"></head><body><a href="${target}">Threads MCP</a></body></html>`)
}
write('public/social.png',readFileSync('social.png'))
write('public/robots.txt','User-agent: *\nAllow: '+base+'\nSitemap: '+site+'sitemap.xml\n')
