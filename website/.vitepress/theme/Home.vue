<script setup>
import {computed,ref} from 'vue'
import {useData,withBase} from 'vitepress'
import {repo,allExamples} from '../../scripts/content.mjs'
import LinkArrow from './LinkArrow.vue'
import SiteFooter from './SiteFooter.vue'
import ContactLinks from './ContactLinks.vue'
import portrait from './eugene-letenkov.jpeg'
import Knot from './Knot.vue'

const {frontmatter:meta}=useData()
const ru=computed(()=>meta.value.lang==='ru')
const t=(a,b)=>ru.value?a:b
const link=page=>withBase('/'+meta.value.lang+'/'+page+'.html')
const active=ref(0)
const status=ref('')
let timer
async function copy(){
  try{
    await navigator.clipboard.writeText(meta.value.examples[active.value])
    status.value=t('Скопировано','Copied')
  }catch{
    status.value=t('Выделите текст вручную','Select the text manually')
  }
  clearTimeout(timer)
  timer=setTimeout(()=>status.value='',2400)
}
const choices=computed(()=>t(['Публикации','Аналитика','Комментарии','Черновик'],['Posts','Insights','Replies','Draft']))
const chapters=computed(()=>[
  ['plugin-installation',t('Подключить Desktop','Connect Desktop'),t('Установите плагин и проверьте доступ к профилю.','Install the plugin and check profile access.')],
  ['publishing',t('Опубликовать пост','Publish a post'),t('Настройте права и подтверждение перед отправкой.','Configure permissions and approval before sending.')],
  ['tools',t('Изучить инструменты','Explore the tools'),t('Посмотрите параметры вызовов и примеры ответов.','Look up tool parameters and example responses.')]
])
</script>

<template>
  <main class="landing">
    <section class="intro">
      <div class="lead">
        <a class="version" :href="link('releases/v'+meta.version)">
          <span>v{{meta.version}}</span> {{meta.releaseName}} <span aria-hidden="true">→</span>
        </a>
        <h1>Threads MCP</h1>
        <p>{{t('Работайте с Threads из любимого ИИ-ассистента. Читайте обсуждения, изучайте статистику и публикуйте посты с подтверждением.','Use Threads from your favorite AI assistant. Read conversations, track insights and approve posts before they go live.')}}</p>
        <div class="actions">
          <a class="start" :href="link('plugin-installation')">{{t('Начать работу','Get started')}} <span aria-hidden="true">→</span></a>
          <a :href="repo+'/releases/tag/v'+meta.version">
            <svg viewBox="0 0 24 24"><path d="M12 3v12m-5-5 5 5 5-5M4 15v5h16v-5"/></svg>
            {{t('Скачать','Download')}}
          </a>
        </div>
      </div>
      <Knot/>
    </section>
    <section class="samples">
      <header><h2>{{t('Примеры запросов','Example prompts')}}</h2>
      <a :href="link('examples')">{{allExamples(meta.lang,meta.count)}} →</a></header>
      <div class="sample">
        <div class="choices" role="group" :aria-label="t('Задачи','Tasks')">
          <button v-for="(label,i) in choices" :key="i" :aria-pressed="active===i" @click="active=i;status=''">
            <svg viewBox="0 0 24 24"><path :d="['M4 4h16v16H4zM8 9h8M8 14h5','M5 19v-7m7 7V4m7 15V9','M4 4h16v12H9l-5 4zM8 9h8','M4 20l5-1L21 7l-4-4L5 15zM14 6l4 4'][i]"/></svg>
            {{label}}
          </button>
        </div>
        <div class="prompt">
          <p aria-live="polite">{{meta.examples[active]}}</p>
          <button @click="copy" aria-live="polite"><svg viewBox="0 0 24 24"><rect x="8" y="8" width="12" height="13" rx="2"/><path d="M15 5V3H4v12h1"/></svg>
          {{status || t('Копировать','Copy')}}</button>
        </div>
      </div>
    </section>
    <section class="guides">
      <h2>{{t('Руководства','Guides')}}</h2>
      <a v-for="[page,title,description] in chapters" :key="page" :href="link(page)">
        <strong>{{title}}</strong><span>{{description}}</span><LinkArrow/>
      </a>
    </section>
    <section id="author" class="author">
      <img :src="portrait" width="168" height="168" alt="" loading="lazy">
      <div>
        <p class="author-label">{{t('Об авторе','About the author')}}</p>
        <h2>{{t('Евгений Летенков','Eugene Letenkov')}}</h2>
        <p class="author-role">AI &amp; Platform Engineering · {{t('27 лет в IT','27 years in IT')}}</p>
      </div>
      <p class="author-bio">{{t(
        'Создаю инструменты с открытым кодом для ИИ-агентов, работаю с платформами данных и Kubernetes. В Threads рассказываю, как развиваю Threads MCP.',
        'I build open-source tools for AI agents and work with data platforms and Kubernetes. I share how I develop Threads MCP on Threads.'
      )}}</p>
      <div class="author-links">
        <ContactLinks/>
        <a class="support" href="https://boosty.to/letenkov">
          <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor" stroke="currentColor" stroke-width="2" aria-hidden="true">
            <path d="M12 21 3.5 12.5a5.7 5.7 0 0 1 8-8L12 5l.5-.5a5.7 5.7 0 0 1 8 8Z"/>
          </svg>
          {{t('Поддержать на Boosty','Support on Boosty')}}
        </a>
      </div>
    </section>
  </main>
  <SiteFooter class="landing"/>
</template>
