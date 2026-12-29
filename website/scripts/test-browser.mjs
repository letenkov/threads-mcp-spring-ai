import {chromium} from 'playwright'
import {test} from 'node:test'
import assert from 'node:assert/strict'
import {base as siteBase} from './site.mjs'

const base='http://127.0.0.1:'+(process.env.PREVIEW_PORT||4173)+siteBase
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
    if(process.env.SHOTS)await page.screenshot({path:process.env.SHOTS+'/'+name+'.png',animations:'disabled'})
    assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth),page.viewportSize().width)
  }
  const checkArrows=async()=>{
    const arrows=page.locator('.guides a svg.link-arrow,footer a svg.link-arrow')
    assert.equal(await arrows.count(),5)
    assert.ok(await arrows.evaluateAll(icons=>icons.every(icon=>
      icon.getAttribute('aria-hidden')==='true' && icon.getBoundingClientRect().width>0 &&
      getComputedStyle(icon).stroke===getComputedStyle(icon).color)))
    assert.equal(await page.locator('.guides,footer').getByText('↗').count(),0)
  }
  const checkFooter=async lang=>{
    await page.locator("html[lang="+lang+"]").waitFor()
    const footer=page.locator('.site-footer')
    const name=lang==='ru'?'Евгений Летенков':'Eugene Letenkov'
    assert.equal(await footer.locator('.legal span').textContent(),'© 2026 '+name)
    assert.equal(await footer.locator('a').count(),16)
    const discussion=footer.locator('a[href="https://github.com/letenkov/threads-mcp-spring-ai/discussions/148"]')
    assert.equal((await discussion.textContent()).trim(),lang==='ru'?'Обсуждение на GitHub':'GitHub Discussion')
    for(const slug of ['installation','examples','tools','blog','roadmap','changelog','privacy','security']){
      assert.equal(await footer.locator('a[href="'+new URL(base+lang+'/'+slug+'.html').pathname+'"]').count(),1)
    }
  }
  const checkAuthor=async lang=>{
    await checkFooter(lang)
    const nav=page.locator('.VPNavBarMenu')
    await nav.getByText(lang==='ru'?'Проект':'Project',{exact:true}).hover()
    const discussions=nav.locator('a[href="https://github.com/letenkov/threads-mcp-spring-ai/discussions"]')
    await discussions.waitFor({state:'visible'})
    assert.equal((await discussions.textContent()).trim(),lang==='ru'?'Обсуждения':'Discussions')
    await shot('discussions-'+lang)
    await page.mouse.move(0,0)
    const photo=page.locator('#author img')
    await photo.scrollIntoViewIfNeeded()
    await photo.evaluate(img=>img.decode())
    for(const url of ['https://letenkov.ru/','https://github.com/letenkov','https://t.me/letenkov','https://www.threads.com/@letenkov']){
      assert.equal(await page.locator('#author a[href="'+url+'"],.site-footer a[href="'+url+'"]').count(),2)
    }
    const support=page.locator('#author a[href="https://github.com/letenkov"] + a[href="https://boosty.to/letenkov"]')
    assert.equal(await support.isVisible(),true)
    assert.equal((await support.textContent()).trim(),lang==='ru'?'Поддержать на Boosty':'Support on Boosty')
    assert.equal(await page.locator('.site-footer a[href="https://boosty.to/letenkov"]').count(),0)
    await page.evaluate(()=>window.scrollTo(0,0))
  }
  await shot('home')
  await checkArrows()
  await checkAuthor('ru')
  await page.getByText('Аналитика',{exact:true}).click()
  await page.locator('.prompt button').click()
  assert.equal(await page.evaluate(()=>window.copied),await page.locator('.prompt p').textContent())
  await page.locator('.start').focus()
  await page.keyboard.press('Tab')
  assert.equal(await page.locator('.actions a:nth-child(2):focus').count(),1)
  await page.keyboard.press('Shift+Tab')
  await page.keyboard.press('Enter')
  await page.waitForURL('**/ru/plugin-installation.html')
  await page.locator('.vp-doc h1').first().waitFor()
  await checkFooter('ru')
  const pager=page.locator('.VPDocFooter .prev-next')
  assert.ok(await pager.evaluate(nav=>{
    const {paddingTop,paddingBottom}=getComputedStyle(nav)
    return parseFloat(paddingTop)>0 && paddingBottom===paddingTop
  }), 'Keep equal spacing above and below the navigation buttons')
  await shot('guide')
  await page.locator('.VPNavBarTranslations').hover()
  await page.getByText('English',{exact:true}).first().click()
  await page.waitForURL('**/en/plugin-installation.html')
  await checkFooter('en')
  await page.goto(base+'security.html?check=1#scope')
  await page.waitForURL(base+'ru/security.html?check=1#scope')
  await page.locator('.VPNavBarTranslations').hover()
  await page.getByText('English',{exact:true}).first().click()
  await page.waitForURL('**/en/security.html*')
  await page.goto(base+'en/',{waitUntil:'networkidle'})
  await page.locator('.VPNavBarAppearance button').click()
  await page.waitForSelector('html.dark')
  await shot('dark')
  await checkArrows()
  await checkAuthor('en')
  await page.keyboard.press('Control+k')
  await page.locator('#localsearch-input').fill('installation')
  await page.locator('.VPLocalSearchBox a').first().waitFor()
  await page.keyboard.press('Escape')
  await page.locator('#localsearch-input').waitFor({state:'hidden'})
  await page.goto(base+'ru/',{waitUntil:'networkidle'})
  await page.locator('.VPNavBarAppearance button').click()
  await page.setViewportSize({width:390,height:844})
  await page.waitForSelector('html:not(.dark)')
  await page.waitForLoadState('networkidle')
  await shot('mobile')
  await checkArrows()
  await page.locator('.VPNavBarHamburger').click()
  await page.locator('.VPNavScreen').waitFor()
  await page.locator('.VPNavScreen').getByText('Проект',{exact:true}).click()
  await page.locator('.VPNavScreen a[href="https://github.com/letenkov/threads-mcp-spring-ai/discussions"]').waitFor({state:'visible'})
  await shot('discussions-mobile')
  await page.locator('.VPNavBarHamburger').click()
  await page.locator('.VPNavScreen').waitFor({state:'hidden'})
  await page.locator('.DocSearch-Button').first().click()
  await page.locator('#localsearch-input').fill('публикации')
  await page.locator('.VPLocalSearchBox a').first().waitFor()
  assert.deepEqual(errors,[])
})
