<script setup>
import {useData,withBase} from 'vitepress'
import {repo} from '../../scripts/content.mjs'
import ContactLinks from './ContactLinks.vue'
import LinkArrow from './LinkArrow.vue'

const {lang}=useData()
const t=(ru,en)=>lang.value==='ru'?ru:en
const link=page=>withBase('/'+lang.value+'/'+page+'.html')
</script>

<template>
  <footer class="site-footer">
    <nav :aria-label="t('Подвал сайта','Footer')">
      <div>
        <strong>{{t('Проект','Project')}}</strong>
        <a :href="repo">GitHub <LinkArrow/></a>
        <a :href="repo+'/discussions/148'">{{t('Обсуждение на GitHub','GitHub Discussion')}} <LinkArrow/></a>
        <a :href="repo+'/releases'">{{t('Релизы','Releases')}}</a>
        <a :href="link('roadmap')">{{t('Планы развития','Roadmap')}}</a>
        <a :href="link('changelog')">{{t('История изменений','Changelog')}}</a>
      </div>
      <div>
        <strong>{{t('Документация','Documentation')}}</strong>
        <a :href="link('installation')">{{t('Установка','Installation')}}</a>
        <a :href="link('examples')">{{t('Примеры','Examples')}}</a>
        <a :href="link('tools')">{{t('Инструменты','Tools')}}</a>
        <a :href="link('blog')">{{t('Блог','Blog')}}</a>
      </div>
      <div>
        <strong>{{t('Контакты','Contact')}}</strong>
        <ContactLinks/>
      </div>
    </nav>
    <div class="legal">
      <span>© 2026 {{t('Евгений Летенков','Eugene Letenkov')}}</span>
      <a :href="repo+'/blob/main/LICENSE'">MIT License</a>
      <a :href="link('privacy')">{{t('Конфиденциальность','Privacy')}}</a>
      <a :href="link('security')">{{t('Безопасность','Security')}}</a>
    </div>
  </footer>
</template>
