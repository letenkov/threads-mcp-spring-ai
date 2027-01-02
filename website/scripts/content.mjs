export const repo = 'https://github.com/letenkov/threads-mcp-spring-ai'
export const groups = [
  ['Начало работы','Get started', [
    ['installation','Установка Java и JAR','Install Java and JAR'],
    ['plugin-installation','Плагин Desktop','Desktop plugin'],
    ['getting-started','Первый вызов','First call'],
    ['meta-setup','Аккаунт Threads','Threads account'],
    ['configuration','Настройка','Configuration']]],
  ['Практика','Guides',[
    ['examples','Примеры запросов','Example prompts'],
    ['publishing','Посты и ответы','Posts and replies'],
    ['images','Изображения','Images']]],
  ['Подключение','Connect',[
    ['clients','MCP-клиенты','MCP clients'],
    ['mcp-inspector','MCP Inspector','MCP Inspector'],
    ['shared-stdio','Общий STDIO','Shared STDIO'],
    ['streamable-http','Streamable HTTP','Streamable HTTP'],
    ['http-deployment','Развёртывание HTTP','HTTP deployment'],
    ['kubernetes','Kubernetes в Minikube','Kubernetes on Minikube'],
    ['openai-tunnel','OpenAI Tunnel','OpenAI Tunnel']]],
  ['Блог','Blog',[
    ['blog','Все статьи','All articles'],
    ['blog/why-mcp','Зачем нужен MCP?','Why use MCP?']]],
  ['Справочник','Reference',[
    ['tools','Инструменты MCP','MCP tools'],
    ['limitations','Ограничения','Limitations'],
    ['troubleshooting','Диагностика','Troubleshooting'],
    ['faq','Частые вопросы','FAQ']]]
]
export const pages = groups.flatMap(group => group[2].map(item => item[0]))
export const languages = ['ru','en']
export const shared = {'SECURITY.md':'security','CHANGELOG.md':'changelog','docs/ROADMAP.md':'roadmap',
  'PRIVACY.md':'en/privacy','PRIVACY.ru.md':'ru/privacy'}
export function prompts(text) {
  return [3,4,11,13].map(number => {
    const section = text.split('## '+number+'. ')[1]?.split('\n## ')[0]
    const prompt = section?.split('```text\n')[1]?.split('```')[0].trim()
    if (!prompt) throw new Error('Missing prompt '+number)
    return prompt.replace(/([^\n])\n(?=[^\n])/g, '$1 ')
  })
}

export function releaseInfo(changelog, roadmap) {
  const version = changelog.match(/^## (\d+\.\d+\.\d+) —/m)?.[1]
  const line = roadmap.split('\n').find(row =>
    row.startsWith(`### [v${version}](releases/v${version}.md) · `))
  const releaseName = line?.split(' · ').slice(1).join(' · ').trim()
  if (!version || !releaseName) throw new Error('Release mismatch in CHANGELOG and ROADMAP')
  return {version, releaseName}
}

export function promptCount(text) {
  const numbers = [...text.matchAll(/^## (\d+)\. /gm)].map(match=>Number(match[1]))
  if (!numbers.length || numbers.some((n,i)=>n!==i+1))
    throw new Error('Expected consecutive numbered prompt headings')
  return numbers.length
}

export function allExamples(lang, count) {
  if(lang==='en') return `All ${count} ${count===1?'example':'examples'}`
  const forms={one:'пример',few:'примера',many:'примеров'}
  return `Все ${count} ${forms[new Intl.PluralRules('ru').select(count)]}`
}
