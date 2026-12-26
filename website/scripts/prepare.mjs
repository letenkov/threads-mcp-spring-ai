import { readFileSync, writeFileSync, mkdirSync, rmSync, readdirSync, lstatSync } from 'node:fs'
import { dirname, posix } from 'node:path'
import { languages, pages, shared, repo, prompts } from './content.mjs'

const sources = new Map(Object.entries(shared))
for (const lang of languages) for (const page of pages)
  sources.set('docs/'+lang+'/'+page+'.md',lang+'/'+page)
for (const name of readdirSync('../docs/releases'))
  if (/^v\d+\.\d+\.\d+\.md$/.test(name)) sources.set('docs/releases/'+name,'releases/'+name.slice(0,-3))

const version = readFileSync('../CHANGELOG.md','utf8').match(/^## (\d+\.\d+\.\d+) —/m)[1]
rmSync('.generated', { recursive:true, force:true })
function write(path, data) {
  mkdirSync(dirname('.generated/'+path), {recursive:true})
  writeFileSync('.generated/'+path, data)
}
function links(line, source) {
  return line.replace(/\]\(([^)\s]+)\)/g, (original, href) => {
    if (/^(?:#|https?:|mailto:)/.test(href)) return original
    const [file, hash] = href.split('#')
    const path = posix.normalize(posix.join(dirname(source),file))
    const lang = source.startsWith('docs/ru/') ? 'ru' : 'en'
    let route = sources.get(path)
    if (path === 'docs/README.md' && !hash) route = lang + '/'
    const dest = route ? '/'+route : repo+'/blob/main/'+path
    return ']('+dest+(hash ? '#'+hash : '')+')'
  })
}
for (const [source, route] of sources) {
  if (!lstatSync('../'+source).isFile()) throw new Error(source)
  let text = readFileSync('../'+source, 'utf8')
  if (/^(ru|en)\//.test(route)) {
    text = text.replace(/^(?:\[Documentation\]|\[Документация\]|\[English\]|\[Русский\]).*$/m,'')
  }
  let fenced = false
  text = text.split('\n').map(line => {
    if (line.trimStart().startsWith('```')) fenced = !fenced
    return fenced ? line : links(line,source)
  }).join('\n')
  write(route+'.md',text)
}
for (const lang of languages) {
  const examples = prompts(readFileSync('../docs/'+lang+'/examples.md','utf8'))
  const meta = {layout:'page',sidebar:false,title:'Threads MCP',titleTemplate:false,lang,version,examples}
  const index = '---\n'+JSON.stringify(meta)+'\n---\n\n<Home />\n'
  write(lang+'/index.md',index)
  if (lang==='ru') write('index.md',index)
}
