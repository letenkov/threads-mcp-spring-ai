import {base,site,metadata,descriptions} from '../scripts/site.mjs'
import { defineConfig } from 'vitepress'
import { groups, repo } from '../scripts/content.mjs'

function locale(lang) {
  const ru = lang === 'ru'
  const t = (a,b) => ru ? a : b
  const root = '/'+lang+'/'
  const sidebar = groups.map(group => ({
    text: group[ru ? 0 : 1],
    items: group[2].map(item => ({ text:item[ru ? 1 : 2],link:root+item[0] }))
  }))
  return {
    label: t('Русский','English'),lang, link:root, description:descriptions[lang],
    themeConfig:{
      siteTitle:'Threads MCP',
      langMenuLabel:t('Сменить язык','Change language'),
      skipToContentLabel:t('Перейти к содержанию','Skip to content'),
      darkModeSwitchLabel:t('Оформление','Appearance'),
      lightModeSwitchTitle:t('Включить светлую тему','Switch to light theme'),
      darkModeSwitchTitle:t('Включить тёмную тему','Switch to dark theme'),
      notFound:{title:'Страница не найдена · Page not found',quote:'',linkLabel:'Threads MCP',linkText:'На главную · Home'},
      nav:[
        {text:t('Руководство','Guide'),link:root+'installation'},
        {text:t('Примеры','Examples'),link:root+'examples'},
        {text:t('Инструменты','Tools'),link:root+'tools'},
        {text:t('Блог','Blog'),link:root+'blog'},
        {text:t('Проект','Project'),items:[
          {text:t('История изменений','Changelog'),link:root+'changelog'},
          {text:t('План развития','Roadmap'),link:root+'roadmap'},
          {text:t('Обсуждения','Discussions'),link:repo+'/discussions'},
          {text:t('Конфиденциальность','Privacy'),link:root+'privacy'},
          {text:t('Безопасность','Security'),link:root+'security'},
          {text:t('Скачать релиз','Download release'),link:repo+'/releases/latest'}
        ]}
      ],
      outline:{label:t('На этой странице','On this page')},
      docFooter:{prev:t('Назад','Previous'),next:t('Далее','Next')},
      sidebarMenuLabel:t('Навигация','Menu'),returnToTopLabel:t('Наверх','Return to top'),
      sidebar:{[root]:sidebar}
    }
  }
}

export default defineConfig({
  title:'Threads MCP', lang:'ru',base,srcDir:'.generated',
  sitemap:{hostname:site},
  transformHead:metadata,
  transformPageData(page) {
    const lang=page.relativePath.split('/')[0]
    if (page.frontmatter.description) return
    if (descriptions[lang] && page.title && page.title!=='Threads MCP') {
      page.description = page.title + (lang==='ru'?' — документация Threads MCP.':' — Threads MCP documentation.')
    }
  },
  markdown:{anchor:{slugify: text => text.trim().toLowerCase().replace(/[^\p{L}\p{N}_ -]/gu,'').replaceAll(' ','-')}},
  description:'Локальный MCP-сервер для Threads на Java и Spring AI',
  locales:{ru:locale('ru'),en:locale('en')},
  themeConfig:{
    ...locale('ru').themeConfig,
    socialLinks:[{icon:'github',link:repo}],
    search:{provider:'local',options:{locales:Object.fromEntries(['ru','root'].map(l=>[l,{
      translations:{button:{buttonText:'Поиск',buttonAriaLabel:'Поиск по документации'},
        modal:{displayDetails:'Показать фрагменты',backButtonTitle:'Назад',noResultsText:'Ничего не найдено',resetButtonTitle:'Очистить',
          footer:{selectText:'выбрать',navigateText:'перейти',closeText:'закрыть'}}}
    }]))}}
  }
})
