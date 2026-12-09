<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api } from './api'

type Settings = { llmBaseUrl: string; llmModel: string; interviewerStyle: string; hasApiKey: boolean }
const settings = ref<Settings>()
const key = ref('')
const clear = ref(false)
const busy = ref(false)
const error = ref('')
const message = ref('')

/** 加载模型设置，服务端只返回密钥配置状态。 */
async function load() {
  try { settings.value = await api('/config') }
  catch (problem) { error.value = String(problem) }
}

/** 保存当前模型、追问风格和本次输入的密钥。 */
async function save() {
  if (!settings.value) return
  busy.value = true
  error.value = ''
  message.value = ''
  try {
    const { llmBaseUrl, llmModel, interviewerStyle } = settings.value
    settings.value = await api('/config','PUT',{ llmBaseUrl, llmModel, interviewerStyle, apiKey:key.value, clearApiKey:clear.value })
    key.value = ''
    clear.value = false
    message.value = '设置已保存'
  } catch (problem) { error.value = String(problem) }
  finally { busy.value = false }
}
onMounted(load)
</script>

<template>
  <main class="workspace">
    <h1>系统设置</h1>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="message" role="status">{{ message }}</p>
    <form v-if="settings" class="panel settings" @submit.prevent="save">
      <label>接口地址<input v-model="settings.llmBaseUrl" type="url" required></label>
      <label>模型名称<input v-model="settings.llmModel" required></label>
      <label>面试官风格<select v-model="settings.interviewerStyle">
        <option value="strict">严格</option><option value="friendly">友善</option><option value="deep">深入原理</option>
      </select></label>
      <label>模型密钥<input v-model="key" type="password" autocomplete="new-password" :disabled="clear"
        :placeholder="settings.hasApiKey ? '已配置，留空保留' : '输入新的密钥'"></label>
      <p>更换接口地址时，请填写新地址对应的密钥。</p>
      <label class="check"><input v-model="clear" type="checkbox">清除模型密钥</label>
      <button class="primary" :disabled="busy">保存设置</button>
    </form>
  </main>
</template>
