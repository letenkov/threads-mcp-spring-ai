import {chromium} from 'playwright'
import {test} from 'node:test'
import assert from 'node:assert/strict'


const base='http://127.0.0.1:4173/threads-mcp-spring-ai/'
test('local documentation prototype',async t=>{
  const browser=await chromium.launch()
  t.after(()=>browser.close())
  const page=await browser.newPage({viewport:{width:1366,height:850}})
  const errors=[]
  page.on('pageerror',e=>errors.push(e.message))
  page.setDefaultTimeout(4500)
  await page.addInitScript(()=>Object.defineProperty(navigator,'clipboard',{value:{writeText:async text=>{window.copied=text}}}))
  await page.goto(base+'ru/',{waitUntil:'networkidle'})
  const shot=async name=>{
    await page.evaluate(()=>document.fonts.ready)
    if(process.env.SHOTS)await page.screenshot({path:process.env.SHOTS+'/'+name+'.png'})
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth),page.viewportSize().width)
  }
  await shot('home')
  await page.getByText('Аналитика',{exact:true}).click()
  await page.locator('.prompt button').click()
  assert.equal(await page.evaluate(()=>window.copied),await page.locator('.prompt p').textContent())
  await page.locator('.start').click()
  await page.waitForURL('**/ru/plugin-installation.html')
  await page.locator('.vp-doc h1').first().waitFor()
  await shot('guide')
  await page.locator('.VPNavBarTranslations').hover()
  await page.getByText('English',{exact:true}).first().click()
  await page.waitForURL('**/en/plugin-installation.html')
  await page.goto(base+'en/',{waitUntil:'networkidle'})
  await page.locator('.VPNavBarAppearance button').click()
  await page.waitForSelector('html.dark')
  await shot('dark')
  await page.goto(base+'ru/',{waitUntil:'networkidle'})
  await page.locator('.VPNavBarAppearance button').click()
  await page.setViewportSize({width:390,height:844})
  await page.waitForSelector('html:not(.dark)')
  await page.waitForLoadState('networkidle')
  await shot('mobile')
  await page.locator('.DocSearch-Button').first().click()
  await page.locator('#localsearch-input').fill('публикации')
  await page.locator('.VPLocalSearchBox a').first().waitFor()
  assert.deepEqual(errors,[])
})
