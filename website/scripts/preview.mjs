import {preview} from 'vite'
import {base} from './site.mjs'

const server=await preview({root:'.vitepress',base,preview:{host:'127.0.0.1',port:4173,strictPort:true}})
server.printUrls()
