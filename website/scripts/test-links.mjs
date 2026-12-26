import {test} from 'node:test'
import assert from 'node:assert/strict'
import {readdirSync,readFileSync} from 'node:fs'
import {pages,languages} from './content.mjs'

const root='.vitepress/dist/'
const html=new Map(readdirSync(root,{recursive:true}).filter(f=>f.endsWith('.html')).map(f=>[f,readFileSync(root+f,'utf8')]))
test('public guides only',()=>{
  for(const lang of languages) for(const page of pages) assert.ok(html.has(lang+'/'+page+'.html'))
  for(const file of html.keys()) assert.doesNotMatch(file,/(development|research|tasks|archive)\//)
})
test('links and anchors in the rendered site',()=>{
  const broken=new Set()
  for(const [file,text] of html) for(const [,url] of text.matchAll(/<a [^>]*href="([^"]+)"/g)) {
    if(!url.startsWith('#')&&!url.startsWith('/threads-mcp-spring-ai/')) continue
    const [path,id]=decodeURIComponent(url).split('#')
    let target=path ? path.slice('/threads-mcp-spring-ai/'.length) : file
    if(!target||target.endsWith('/')) target+='index.html'
    if(!html.has(target)||id&&!html.get(target).includes('id="'+id+'"')) broken.add(target+'#'+id)
  }
  assert.deepEqual([...broken],[])
})
