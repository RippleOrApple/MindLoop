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
import 'highlight.js/styles/github.css'

hljs.registerLanguage('java', java)
hljs.registerLanguage('javascript', javascript)
hljs.registerLanguage('sql', sql)
hljs.registerLanguage('bash', bash)
hljs.registerLanguage('json', json)

const props = defineProps<{ text: string; diagrams?: boolean }>()
const content = ref<HTMLElement>()
const html = computed(() => DOMPurify.sanitize(marked.parse(props.text, { async:false })))

/** 高亮带语言标记的代码块，按需渲染 Mermaid。 */
watchPostEffect(onCleanup => {
  const view = content.value
  if (!view) return
  const source = html.value
  let current = true
  onCleanup(() => { current = false })
  const blocks = Array.from(view.querySelectorAll<HTMLElement>('pre code'))
  for (const block of blocks) {
    if (block.dataset.highlighted || block.classList.contains('language-mermaid')) continue
    const language = [...block.classList].find(name => name.startsWith('language-'))?.slice(9)
    if (language && hljs.getLanguage(language)) hljs.highlightElement(block)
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
