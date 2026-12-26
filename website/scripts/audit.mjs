import {chromium} from 'playwright'
import {readFileSync, readdirSync} from 'node:fs'
import {base} from './site.mjs'
import assert from 'node:assert/strict'

const dist=process.env.DIST || '.vitepress/dist'
const browser=await chromium.launch()
try {
  const page=await browser.newPage({reducedMotion:'reduce'})
  const origin='http://127.0.0.1:4173'+base
  const files=new Set(readdirSync(dist,{recursive:true}))
  await page.route('**/*',route=>{
    const url=route.request().url().split('?')[0]
    const path=url.slice(origin.length)+(url.endsWith('/')?'index.html':'')
    return url.startsWith(origin)&&files.has(path)
      ?route.fulfill({path:dist+'/'+path}):route.abort()
  })
  const errors=[]
  page.on('pageerror',e=>errors.push(e.message))
  if(process.env.CARD) {
    await page.setViewportSize({width:1200,height:630})
    await page.goto(origin+'en/')
    const knot=await page.locator('.knot').evaluate(el=>el.outerHTML)
    const font=readFileSync('node_modules/@fontsource-variable/manrope/files/manrope-latin-wght-normal.woff2').toString('base64')
    await page.setContent(`<style>@font-face{font-family:Manrope;src:url(data:font/woff2;base64,${font});font-weight:200 800}
      body{margin:0;padding:0 74px;display:flex;align-items:center;height:630px;color:#1b1921;background:#fcfbff;justify-content:space-between;font:600 36px Manrope}
      h1{font-size:92px;letter-spacing:-5px;margin:0 0 15px}
      svg{width:460px;color:#692ddb;--strand:#eee7ff}</style>
      <div><h1>Threads MCP</h1>Java + Spring AI</div>${knot}`)
    await page.evaluate(()=>document.fonts.ready)
    await page.screenshot({path:'social.png'})
  }
  let checks=0
  for(const [width,scheme,paths] of [
    [1366,'light',['ru/','ru/examples.html','en/tools.html','en/installation.html']],
    [1280,'dark',['en/','en/examples.html','ru/tools.html','ru/plugin-installation.html']],
    [390,'light',['ru/','en/','en/tools.html','ru/images.html']],
    [320,'dark',['en/','ru/','ru/installation.html','en/examples.html']]
  ]) {
    await page.setViewportSize({width,height:844})
    await page.emulateMedia({colorScheme:scheme})
    for(const path of paths){
      await page.goto(origin+path)
      await page.locator('h1').first().waitFor({timeout:4000})
      await page.evaluate(()=>document.fonts.ready)
      assert.equal(await page.locator('html').evaluate(el=>el.classList.contains('dark')),scheme==='dark')
      const overflow=await page.evaluate(()=>document.documentElement.scrollWidth-innerWidth)
      if(overflow)errors.push([width,path,'overflow',overflow])
      await page.addScriptTag({path:'node_modules/axe-core/axe.min.js'})
      const issues=await page.evaluate(async()=>{
        const result=await window.axe.run({runOnly:{type:'tag',values:['wcag2a','wcag2aa','wcag21a','wcag21aa']}})
        return result.violations.map(v=>[v.id,v.nodes.length,v.nodes[0].target,v.nodes[0].failureSummary.slice(0,170)])
      })
      if(issues.length)errors.push([width,path,...issues])
      checks++
    }
  }
  console.log(checks+' browser accessibility and layout checks')
  if(errors.length){console.log(JSON.stringify(errors,null,1));process.exitCode=1}
} finally { await browser.close() }
