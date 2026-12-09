<script setup lang="ts">
import { computed, ref, watchPostEffect } from 'vue'
import { marked } from 'marked'
import DOMPurify from 'dompurify'
import hljs from 'highlight.js/lib/core'
import java from 'highlight.js/lib/languages/java'
import javascript from 'highlight.js/lib/languages/javascript'
import sql from 'highlight.js/lib/languages/sql'
import bash from 'highlight.js/lib/languages/bash'
import json from 'highlight.js/lib/languages/json'
import xml from 'highlight.js/lib/languages/xml'
import yaml from 'highlight.js/lib/languages/yaml'
import properties from 'highlight.js/lib/languages/properties'
import cpp from 'highlight.js/lib/languages/cpp'
import 'highlight.js/styles/github-dark.min.css'
import { notify } from './workspace'

hljs.registerLanguage('java', java)
hljs.registerLanguage('javascript', javascript)
hljs.registerLanguage('sql', sql)
hljs.registerLanguage('bash', bash)
hljs.registerLanguage('json', json)

hljs.registerLanguage('xml', xml)
hljs.registerLanguage('yaml', yaml)
hljs.registerLanguage('properties', properties)
hljs.registerLanguage('cpp', cpp)

const props = defineProps<{ text: string; diagrams?: boolean }>()
const content = ref<HTMLElement>()
const html = computed(() => DOMPurify.sanitize(marked.parse(props.text, { async:false })))

/** 为清洗后的代码块添加语言标记，并按原文复制代码。 */
function decorate(block: HTMLElement, language: string) {
  const pre = block.parentElement
  if (!pre || pre.parentElement?.classList.contains('code-block')) return
  const frame = document.createElement('div')
  frame.className = 'code-block'
  const toolbar = document.createElement('div')
  toolbar.className = 'code-tools'
  const label = document.createElement('span')
  label.textContent = language || '代码'
  const copy = document.createElement('button')
  copy.type = 'button'
  copy.textContent = '复制代码'
  copy.onclick = async () => {
    try {
      await navigator.clipboard.writeText(block.textContent || '')
      notify('代码已复制')
    } catch { notify('复制失败，可选中代码手动复制', true) }
  }
  toolbar.append(label, copy)
  pre.replaceWith(frame)
  frame.append(toolbar, pre)
}

/** 高亮带语言标记的代码块，按需渲染 Mermaid。 */
watchPostEffect(onCleanup => {
  const view = content.value
  if (!view) return
  const source = html.value
  let current = true
  onCleanup(() => { current = false })
  const blocks = Array.from(view.querySelectorAll<HTMLElement>('pre code'))
  for (const block of blocks) {
    if (block.classList.contains('language-mermaid')) continue
    const language = [...block.classList].find(name => name.startsWith('language-'))?.slice(9)
    if (!block.dataset.highlighted && language && hljs.getLanguage(language)) hljs.highlightElement(block)
    decorate(block, language || '')
  }
  if (!props.diagrams || !source || !blocks.some(block => block.classList.contains('language-mermaid'))) return
  void import('mermaid').then(async ({ default: mermaid }) => {
    mermaid.initialize({ startOnLoad:false, securityLevel:'strict', htmlLabels:false, suppressErrorRendering:true })
    for (const block of blocks.filter(node => node.classList.contains('language-mermaid')).slice(0,5)) {
      const code = block.textContent || ''
      if (!current || !block.isConnected || code.length > 20_000) continue
      try {
        if (!(await mermaid.parse(code,{ suppressErrors:true }))) continue
        const { svg } = await mermaid.render('mindloop-' + crypto.randomUUID(), code)
        if (!current || !block.isConnected) continue
        const figure = document.createElement('figure')
        figure.className = 'diagram'
        figure.innerHTML = DOMPurify.sanitize(svg, { USE_PROFILES:{ svg:true, svgFilters:true } })
        block.parentElement?.replaceWith(figure)
      } catch {
        // 解析失败时保留原始代码。
      }
    }
  }).catch(() => undefined)
})
</script>

<template><div ref="content" class="markdown" v-html="html"></div></template>
