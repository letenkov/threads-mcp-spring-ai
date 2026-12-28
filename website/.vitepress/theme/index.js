import {h,onMounted} from 'vue'
import DefaultTheme from 'vitepress/theme'
import SiteFooter from './SiteFooter.vue'
import Home from './Home.vue'
import '@fontsource-variable/manrope'
import '@fontsource-variable/jetbrains-mono'
import './style.css'

export default {
  extends:DefaultTheme,
  setup() {
    onMounted(()=>{
      // VitePress renders the final K as text and the modifier as a CSS icon.
      const button=document.querySelector('.DocSearch-Button')
      button?.querySelector('.DocSearch-Button-Keys')?.setAttribute('aria-hidden','true')
      button?.setAttribute('aria-keyshortcuts','Control+k Meta+k')
    })
  },
  enhanceApp({app}) { app.component('Home',Home) },
  Layout:()=>h(DefaultTheme.Layout,null,{
    'doc-after':()=>h(SiteFooter),
    'nav-bar-title-before':()=>h('svg',{viewBox:'0 0 36 36',class:'emblem','aria-hidden':'true'},[
      h('path',{d:'M24 13v9a7 7 0 1 1-14 0V10a4 4 0 0 1 8 0v13a1 1 0 0 1-2 0V12 M12 30a12 12 0 0 0 18-10v-9a9 9 0 0 0-17-4 M5 13v9a12 12 0 0 0 7 10',fill:'none',stroke:'currentColor','stroke-width':3.3,'stroke-linecap':'round'})
    ])
  })
}
