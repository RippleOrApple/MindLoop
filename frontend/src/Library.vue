<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { api } from './api'
import MarkdownText from './MarkdownText.vue'

import Modal from './Modal.vue'
import { loadTopics, notify } from './workspace'
import { UploadCloud, FileText, Search, Pencil, Trash2, Play, LibraryBig, ListChecks } from 'lucide-vue-next'

type Candidate = { title: string; standardAnswer: string; subQuestions?: string[]; chapter?: string; source?: string }
type Task = { taskId: number; fileName: string; status: string; progress: number; errorMessage?: string; duplicateTitles?: string[]; previewQuestions: Candidate[] }
type Row = Candidate & { id: number; topic: string }
const statusText: Record<string,string> = { PENDING:'等待解析', PARSING:'正在解析', READY:'等待校对', IMPORTED:'已入库', FAILED:'解析失败' }
const topic = ref('')
const file = ref<File>()
const task = ref<Task>()
const review = ref<(Candidate & { checked: boolean })[]>([])
const selected = ref(0)
const busy = ref(false)
const dragging = ref(false)
const deleting = ref<Row>()
const chosen = computed(() => review.value.filter(row => row.checked))
const duplicateRows = computed(() => {
  const seen = new Set(task.value?.duplicateTitles || [])
  return review.value.map(row => {
    const title = row.title.trim()
    const duplicate = seen.has(title)
    seen.add(title)
    return duplicate
  })
})
/** 勾选每个新标题的第一项，跳过题库已有标题和同批重复项。 */
function selectUnique() {
  const duplicates = duplicateRows.value
  review.value.forEach((row, index) => { row.checked = !duplicates[index] })
}
let searchTimer: ReturnType<typeof setTimeout> | undefined
let listRequest = 0
const topics = ref<{topic: string}[]>([])
const filter = ref('')
const keyword = ref('')
const items = ref<Row[]>([])
const total = ref(0)
const page = ref(1)
const editing = ref<Row>()
let timer: ReturnType<typeof setTimeout> | undefined
let active = true

/** 读取选中的本地资料。 */
function choose(event: Event) {
  file.value = (event.target as HTMLInputElement).files?.[0]
}

/** 接收拖放到上传区的 PDF 或 Markdown。 */
function dropFile(event: DragEvent) {
  dragging.value = false
  const candidate = event.dataTransfer?.files[0]
  if (!candidate || !/\.(md|pdf)$/i.test(candidate.name)) {
    notify('请选择 Markdown 或 PDF 文件', true)
    return
  }

  file.value = candidate
}

/** 查询题库当前页。 */
async function load(reset = false) {
  const request = ++listRequest
  if (reset) page.value = 1

  try {
    const query = new URLSearchParams({ topic: filter.value, keyword: keyword.value, page: String(page.value), size: '20' })
    const result = await api<{items: Row[]; total: number}>('/questions?' + query)
    if (!active || request !== listRequest) return
    items.value = result.items
    total.value = result.total
  } catch (problem) { notify(problem, true) }
}

/** 轮询任务，解析成功后复制候选题供校对。 */
async function poll(id: number) {
  clearTimeout(timer)
  try {
    const result = await api<Task>('/imports/' + id)
    if (!active) return
    task.value = result
    if (result.status === 'READY' && !review.value.length) {
      review.value = result.previewQuestions.map(row => ({ ...row, checked: false }))
      selectUnique()
    }
    if (['PENDING','PARSING'].includes(result.status)) timer = setTimeout(() => void poll(id), 3500)
  } catch (problem) { notify(problem, true) }
}

/** 上传 PDF 或 Markdown 并记住任务号，刷新后仍可回来查看。 */
async function upload() {
  if (!file.value || !topic.value.trim()) return
  busy.value = true


  try {
    const form = new FormData()
    form.append('file', file.value)
    form.append('topic', topic.value.trim())
    const result = await api<{taskId: number}>('/imports/upload', 'POST', form)
    if (!active) return
    localStorage.setItem('mindloop.importTask', String(result.taskId))
    review.value = []
    selected.value = 0
    await poll(result.taskId)
  } catch (problem) { notify(problem, true) }
  finally { busy.value = false }
}

/** 将人工核对后的题目提交入库。 */
async function confirm() {
  if (!task.value || !chosen.value.length) return
  busy.value = true

  try {
    const excluded = review.value.filter((row, i) => !row.checked && duplicateRows.value[i]).length
    const result = await api<{importedCount: number; duplicateTitles?: string[]}>('/imports/' + task.value.taskId + '/confirm', 'POST', { questions: chosen.value.map(({ checked, ...row }) => row) })
    const skipped = excluded + (result.duplicateTitles?.length || 0)
    notify('导入 ' + result.importedCount + ' 道，跳过 ' + skipped + ' 道重复题')
    await poll(task.value.taskId)
    if (result.importedCount === 0) {
      const conflicts = new Set(result.duplicateTitles)
      review.value.forEach(row => { if (conflicts.has(row.title)) row.checked = false })
    }
    topics.value = await loadTopics()
    await load(true)
  } catch (problem) { notify(problem, true) }
  finally { busy.value = false }
}

/** 从预览删除本次不准备入库的候选题。 */
function remove(index: number) {
  review.value.splice(index, 1)
  if (index < selected.value) selected.value--
  selected.value = Math.max(0, Math.min(selected.value, review.value.length - 1))
}

/** 保存题库中已存在的题目。 */
async function save() {
  if (!editing.value) return
  busy.value = true

  try {
    await api('/questions/' + editing.value.id, 'PUT', editing.value)
    notify('题目已保存')
    editing.value = undefined
    await load()
  } catch (problem) { notify(problem, true) }
  finally { busy.value = false }
}

/** 恢复最近一次导入并显示题库。 */
async function initialize() {
  const id = Number(localStorage.getItem('mindloop.importTask'))
  if (id > 0) void poll(id)
  try { topics.value = await loadTopics(); await load() }
  catch (problem) { notify(problem, true) }
}

/** 确认后删除题目，再更新列表、页码和待复习数量。 */
async function deleteQuestion() {
  if (!deleting.value) return
  busy.value = true
  try {
    await api('/questions/' + deleting.value.id, 'DELETE')
    deleting.value = undefined
    if (items.value.length === 1 && page.value > 1) page.value--
    notify('题目已删除')
    await load()
    topics.value = await loadTopics()
  } catch (problem) { notify(problem, true) }
  finally { busy.value = false }
}

watch(keyword, () => {
  clearTimeout(searchTimer)
  searchTimer = setTimeout(() => void load(true), 300)
})
onMounted(initialize)
onUnmounted(() => { active = false; clearTimeout(timer); clearTimeout(searchTimer) })
</script>


<template>
  <main class="workspace">
    <header class="page-head"><h1>资料与题库</h1></header>
    <section class="panel">
      <h2><UploadCloud />导入资料</h2>
      <form class="import-form" @submit.prevent="upload">
        <label class="droparea" :class="{ dragging }" @dragenter.prevent="dragging = true" @dragover.prevent="dragging = true" @dragleave.self="dragging = false" @drop.prevent="dropFile">
          <input type="file" accept=".pdf,.md" aria-label="选择资料文件" @change="choose">
          <span class="upload-icon"><component :is="file ? FileText : UploadCloud" /></span><strong>{{ file?.name || '选择文件，或拖放到这里' }}</strong><small>Markdown 或 PDF</small>
        </label>
        <div class="stack"><label>导入专题<input v-model="topic" required placeholder="例如 JVM"></label>
          <button class="primary" :disabled="busy || !file || !topic.trim() || ['PENDING','PARSING'].includes(task?.status || '')"><UploadCloud />上传并解析</button></div>
      </form>
      <template v-if="task">
        <div class="job"><div class="section-title"><span><FileText />{{ task.fileName }}</span><small role="status">{{ statusText[task.status] }} · {{ task.progress }}%</small></div>
          <div class="progress" role="progressbar" aria-label="解析进度" :aria-valuenow="task.progress" aria-valuemin="0" aria-valuemax="100"><i :style="{ width: task.progress + '%' }"></i></div>
          <p v-if="task.errorMessage" class="warning">{{ task.errorMessage }}</p></div>
        <div v-if="task.status === 'READY'" class="proof">
          <div class="section-title"><h3><ListChecks />校对候选题</h3><div class="actions"><button :disabled="busy || !review.length" @click="selectUnique">全选非重复项</button><button class="primary" :disabled="busy || !chosen.length" @click="confirm">确认入库（{{ chosen.length }}）</button></div></div>
          <div v-if="review.length" class="proof-grid">
            <ul class="candidate-list"><li v-for="(row,i) in review" :key="i" :class="{ active: i === selected }">
              <input v-model="row.checked" type="checkbox" :aria-label="'勾选 ' + row.title">
              <button class="candidate-title" :aria-pressed="selected === i" @click="selected = i">{{ row.title || '未命名题目' }}<small v-if="duplicateRows[i]" class="warn-text">重复标题</small></button>
              <button class="icon-only" :aria-label="'移除候选题 ' + row.title" @click="remove(i)"><Trash2 /></button></li></ul>
            <div class="stack" v-if="review[selected]"><label>题目<input v-model="review[selected].title"></label>
              <label>参考答案<textarea v-model="review[selected].standardAnswer" rows="6"></textarea></label>
              <label>追问（每行一条）<textarea :value="review[selected].subQuestions?.join('\n')" rows="3" @input="review[selected].subQuestions = ($event.target as HTMLTextAreaElement).value.split('\n')"></textarea></label>
              <div class="live-preview"><h3>答案预览</h3><MarkdownText :text="review[selected].standardAnswer" diagrams /></div></div>
          </div><p v-else>候选题已全部移除，可重新上传资料。</p>
        </div>
      </template>
    </section>
    <section class="panel"><div class="section-title"><h2><LibraryBig />题库</h2><span class="muted">共 {{ total }} 题</span></div>
      <div class="filters"><label>专题<select v-model="filter" @change="load(true)"><option value="">全部专题</option><option v-for="row in topics" :key="row.topic">{{ row.topic }}</option></select></label>
        <label class="grow">搜索题目<span class="input-icon"><Search /><input v-model="keyword" type="search" placeholder="输入题目或答案关键词"></span></label></div>
      <p v-if="!items.length" class="list-empty">{{ keyword || filter ? '没有符合条件的题目。' : '题库为空，导入并校对资料后，题目会出现在这里。' }}</p>
      <ul class="item-list"><li v-for="row in items" :key="row.id"><div class="row-title"><span class="badge">{{ row.source || row.topic }}</span>
        <RouterLink :to="{ path:'/practice', query:{questionId:row.id} }">{{ row.title }}</RouterLink></div><div class="actions">
          <RouterLink class="btn" :to="{path:'/practice',query:{questionId:row.id}}"><Play />练习</RouterLink><button @click="editing = {...row}"><Pencil />编辑</button>
          <button class="icon-only danger" :aria-label="'删除 ' + row.title" @click="deleting = row"><Trash2 /></button></div></li></ul>
      <div v-if="total > 20" class="filters"><button :disabled="page <= 1" @click="page--; load()">上一页</button><span>第 {{ page }} 页</span><button :disabled="page * 20 >= total" @click="page++; load()">下一页</button></div>
    </section>
    <Modal v-if="editing" title="编辑题目" :busy="busy" @close="editing = undefined"><form class="stack" @submit.prevent="save">
      <label>题目<input v-model="editing.title" required></label><label>参考答案<textarea v-model="editing.standardAnswer" required rows="8"></textarea></label>
      <label>追问（每行一条）<textarea :value="editing.subQuestions?.join('\n')" rows="3" @input="editing.subQuestions = ($event.target as HTMLTextAreaElement).value.split('\n')"></textarea></label>
      <div class="actions"><button class="primary" :disabled="busy">保存题目</button><button type="button" :disabled="busy" @click="editing = undefined">取消</button></div></form></Modal>
    <Modal v-if="deleting" title="删除题目" :busy="busy" @close="deleting = undefined"><p>删除「{{ deleting.title }}」及其笔记、作答记录和追问对话？</p><div class="actions">
      <button :disabled="busy" @click="deleting = undefined">取消</button><button class="delete-btn" :disabled="busy" @click="deleteQuestion">确认删除</button></div></Modal>
  </main>
</template>
