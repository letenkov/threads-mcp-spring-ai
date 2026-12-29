const target=process.env.WEBSITE_TARGET || 'pages'
if(!['pages','custom'].includes(target)) throw new Error('WEBSITE_TARGET must be pages or custom')
export const site=target==='custom' ? 'https://threadsmcp.ru/' : 'https://letenkov.github.io/threads-mcp-spring-ai/'
export const base=new URL(site).pathname
export const descriptions = {
  ru:'Подключите Threads к ИИ-ассистенту через локальный MCP-сервер на Java и Spring AI. Установка, примеры запросов и публикация с подтверждением в Desktop.',
  en:'Connect Threads to your AI assistant with a local Java and Spring AI MCP server. Installation, example prompts and confirmed publishing in Desktop.'
}

export function metadata({pageData}) {
  const path=pageData.relativePath.replace(/(^|\/)index\.md$/,'$1').replace(/\.md$/,'.html')
  if (path==='404.html') return [['meta',{name:'robots',content:'noindex'}]]
  const lang=path.split('/')[0]
  const url=site+path
  const title=pageData.title==='Threads MCP' ? pageData.title : pageData.title+' | Threads MCP'
  const tags={
    'og:type':'website','og:site_name':'Threads MCP','og:title':title,
    'og:url':url,'og:description':pageData.description || descriptions[lang],
    'og:locale':lang==='ru'?'ru_RU':'en_US','og:image':site+'social.png',
    'og:image:width':'1200','og:image:height':'630','og:image:alt':'Threads MCP · Java + Spring AI'
  }
  return [
    ['link',{rel:'canonical',href:url}],
    ...['ru','en','x-default'].map(code=>['link',{rel:'alternate',hreflang:code,
      href:site+path.replace(/^(ru|en)\//,code==='en'?'en/':'ru/')}]),
    ...Object.entries(tags).map(([property,content])=>['meta',{property,content}]),
    ['meta',{name:'twitter:card',content:'summary_large_image'}]
  ]
}
