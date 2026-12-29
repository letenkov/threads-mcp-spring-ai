import {test} from 'node:test'
import assert from 'node:assert/strict'
import {readdirSync,readFileSync} from 'node:fs'
import {base,site} from './site.mjs'
import {pages,languages,releaseInfo,promptCount,allExamples} from './content.mjs'

const root=(process.env.DIST || '.vitepress/dist')+'/'
const html=new Map(readdirSync(root,{recursive:true}).filter(f=>f.endsWith('.html')).map(f=>[f,readFileSync(root+f,'utf8')]))
test('public guides only',()=>{
  for(const lang of languages) for(const page of pages) assert.ok(html.has(lang+'/'+page+'.html'))
  for(const file of html.keys()) assert.doesNotMatch(file,/(development|research|tasks|archive)\//)
})
test('why-mcp links to all three Russian publications',()=>{
  for(const lang of languages) {
    const article=html.get(lang+'/blog/why-mcp.html')
    for(const id of ['c368c535bf9c','1126126/','3356741-']) {
      assert.equal([...article.matchAll(/<a [^>]*href="([^"]+)"/g)].filter(([,url])=>url.includes(id)).length,1)
    }
  }
})
test('links and anchors in the rendered site',()=>{
  const broken=new Set()
  for(const [file,text] of html) for(const [,url] of text.matchAll(/<a [^>]*href="([^"]+)"/g)) {
    if(!url.startsWith('#')&&!url.startsWith(base)) continue
    const [path,id]=decodeURIComponent(url).split('#')
    let target=path ? path.slice(base.length) : file
    if(!target||target.endsWith('/')) target+='index.html'
    if(!html.has(target)||id&&!html.get(target).includes('id="'+id+'"')) broken.add(target+'#'+id)
  }
  assert.deepEqual([...broken],[])
})

test('release title and example counts follow the sources',()=>{
  const changes='## Unreleased\n## 1.2.3 — 2027-01-01\n## 1.2.2 — 2026-12-01'
  const roadmap='### [v1.2.3](releases/v1.2.3.md) · New name'
  assert.deepEqual(releaseInfo(changes,roadmap),{version:'1.2.3',releaseName:'New name'})
  assert.throws(()=>releaseInfo(changes,roadmap.replaceAll('1.2.3','1.2.2')),/mismatch/)
  assert.equal(promptCount('## 1. A\n## 2. B'),2)
  assert.throws(()=>promptCount('## 1. A\n## 3. B'),/consecutive/)
  assert.equal(allExamples('ru',22),'Все 22 примера')
  assert.equal(allExamples('en',22),'All 22 examples')
})

test('localized metadata, sitemap, social image and redirects',()=>{
  const urls=new Set()
  for(const [file,text] of html){
    if(file==='404.html'){
      assert.ok(text.includes('name="robots" content="noindex"'))
      continue
    }
    const route=file.replace(/index\.html$/,'')
    if(!/^(ru|en)\//.test(route)){
      assert.ok(text.includes('location.replace(')&&html.has('ru/'+file),file)
      continue
    }
    const url=site+route
    urls.add(url)
    assert.ok(text.includes('<html lang="'+route.slice(0,2)+'"'),file)
    assert.ok(text.includes('rel="canonical" href="'+url+'"'),file)
    assert.ok(text.includes('property="og:url" content="'+url+'"'),file)
    assert.ok(text.includes('property="og:image" content="'+site+'social.png"'),file)
    for(const lang of languages){
      assert.ok(html.has(lang+file.slice(2)),file)
      assert.ok(text.includes('hreflang="'+lang+'" href="'+site+lang+route.slice(2)+'"'),file)
    }
  }
  const sitemap=readFileSync(root+'sitemap.xml','utf8')
  assert.deepEqual(new Set([...sitemap.matchAll(/<loc>([^<]+)/g)].map(m=>m[1])),urls)
  assert.ok(readFileSync(root+'robots.txt','utf8').includes('Sitemap: '+site+'sitemap.xml'))
  const card=readFileSync(root+'social.png')
  assert.deepEqual([card.readUInt32BE(16),card.readUInt32BE(20)],[1200,630])
})
