<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from './api'

import { KeyRound, SlidersHorizontal, ShieldCheck, Smile, Microscope, Eye, EyeOff, Check } from 'lucide-vue-next'
import { notify } from './workspace'
const visible = ref(false)
const styles = [
  { value: 'strict', name: '严格', text: '指出表述不准和遗漏的要点。', icon: ShieldCheck },
  { value: 'friendly', name: '友善', text: '先肯定思路，再引导你补全答案。', icon: Smile },
  { value: 'deep', name: '深入原理', text: '沿着回答追问底层机制和原因。', icon: Microscope },
]

type Settings = { llmBaseUrl: string; llmModel: string; interviewerStyle: string; hasApiKey: boolean }
const settings = ref<Settings>()
const key = ref('')
const clear = ref(false)
const busy = ref(false)
const testing = ref(false)


/** 加载模型设置，服务端只返回密钥配置状态。 */
async function load() {
  try { settings.value = await api('/config') }
  catch (problem) { notify(problem, true) }
}

/** 验证当前输入的地址、模型和密钥，保留未保存的编辑。 */
async function testConnection() {
  if (!settings.value || testing.value || busy.value) return
  testing.value = true
  try {
    const { llmBaseUrl, llmModel, interviewerStyle } = settings.value
    await api('/config/test', 'POST', { llmBaseUrl, llmModel, interviewerStyle, apiKey: key.value, clearApiKey: clear.value })
    notify('连接成功，模型 ' + llmModel + ' 已响应')
  } catch (problem) { notify(problem, true) }
  finally { testing.value = false }
}

/** 保存当前模型、追问风格和本次输入的密钥。 */
async function save() {
  if (!settings.value) return
  busy.value = true
  try {
    const { llmBaseUrl, llmModel, interviewerStyle } = settings.value
    settings.value = await api('/config','PUT',{ llmBaseUrl, llmModel, interviewerStyle, apiKey:key.value, clearApiKey:clear.value })
    key.value = ''
    clear.value = false
    visible.value = false
    notify('设置已保存')
  } catch (problem) { notify(problem, true) }
  finally { busy.value = false }
}
onMounted(load)
</script>


<template><main class="workspace settings"><header class="page-head"><h1>系统设置</h1></header>
  <form v-if="settings" @submit.prevent="save"><section class="panel stack"><h2><KeyRound />模型连接</h2>
    <div class="field-pair"><label>接口地址<input v-model="settings.llmBaseUrl" type="url" required></label><label>模型名称<input v-model="settings.llmModel" required></label></div>
    <div><div class="section-title"><label for="api-key">模型密钥</label><span class="badge" :class="{ success: settings.hasApiKey }">{{ settings.hasApiKey ? '已配置' : '未配置' }}</span></div>
      <div class="input-action"><input id="api-key" v-model="key" :type="visible ? 'text' : 'password'" autocomplete="new-password" :disabled="clear" :placeholder="settings.hasApiKey ? '留空保留已配置的密钥' : '输入新的密钥'">
      <button type="button" :aria-pressed="visible" :aria-label="visible ? '隐藏密钥' : '显示密钥'" @click="visible = !visible"><component :is="visible ? EyeOff : Eye" /></button></div>
      <small>更换接口地址时，请填写新地址对应的密钥。</small></div>
    <label class="check"><input v-model="clear" type="checkbox">清除模型密钥</label>
  </section>
  <section class="panel"><h2><SlidersHorizontal />面试官风格</h2>
    <div class="styles" role="group" aria-label="面试官风格"><button v-for="style in styles" :key="style.value" type="button" :aria-pressed="settings.interviewerStyle === style.value" @click="settings.interviewerStyle = style.value">
      <component :is="style.icon" /><strong>{{ style.name }}</strong><small>{{ style.text }}</small><Check v-if="settings.interviewerStyle === style.value" class="chosen-icon" /></button></div></section>
  <div class="actions"><button type="button" :disabled="testing || busy || !settings.llmBaseUrl.trim() || !settings.llmModel.trim() || clear" @click="testConnection">{{ testing ? '正在测试…' : '测试连接' }}</button>
  <button class="primary" :disabled="busy || testing">{{ busy ? '正在保存…' : '保存设置' }}</button></div></form>
</main></template>
