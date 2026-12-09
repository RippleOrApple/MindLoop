<script setup lang="ts">
import { onMounted, onUnmounted, ref } from 'vue'
import { api } from './api'
import MarkdownText from './MarkdownText.vue'

type Candidate = { title: string; standardAnswer: string; subQuestions?: string[]; chapter?: string; source?: string }
type Task = { taskId: number; fileName: string; status: string; progress: number; errorMessage?: string; previewQuestions: Candidate[] }
type Row = Candidate & { id: number; topic: string }
const statusText: Record<string,string> = { PENDING:'等待解析', PARSING:'正在解析', READY:'等待校对', IMPORTED:'已入库', FAILED:'解析失败' }
const topic = ref('')
const file = ref<File>()
const task = ref<Task>()
const review = ref<Candidate[]>([])
const selected = ref(0)
const busy = ref(false)
const showPreview = ref(false)
const error = ref('')
const message = ref('')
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
  const candidate = event.dataTransfer?.files[0]
  if (!candidate || !/\.(md|pdf)$/i.test(candidate.name)) {
    error.value = '请选择 Markdown 或 PDF 文件'
    return
  }
  error.value = ''
  file.value = candidate
}

/** 查询题库当前页。 */
async function load(reset = false) {
  if (reset) page.value = 1
  error.value = ''
  try {
    const query = new URLSearchParams({ topic: filter.value, keyword: keyword.value, page: String(page.value), size: '20' })
    const result = await api<{items: Row[]; total: number}>('/questions?' + query)
    items.value = result.items
    total.value = result.total
  } catch (problem) { error.value = String(problem) }
}

/** 轮询任务，解析成功后复制候选题供校对。 */
async function poll(id: number) {
  clearTimeout(timer)
  try {
    const result = await api<Task>('/imports/' + id)
    if (!active) return
    task.value = result
    if (result.status === 'READY' && !review.value.length) review.value = result.previewQuestions.map(row => ({ ...row }))
    if (['PENDING','PARSING'].includes(result.status)) timer = setTimeout(() => void poll(id), 3500)
  } catch (problem) { error.value = String(problem) }
}

/** 上传 PDF 或 Markdown 并记住任务号，刷新后仍可回来查看。 */
async function upload() {
  if (!file.value || !topic.value.trim()) return
  busy.value = true
  error.value = ''
  message.value = ''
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
  } catch (problem) { error.value = String(problem) }
  finally { busy.value = false }
}

/** 将人工核对后的题目提交入库。 */
async function confirm() {
  if (!task.value || !review.value.length) return
  busy.value = true
  error.value = ''
  try {
    const result = await api<{importedCount: number}>('/imports/' + task.value.taskId + '/confirm', 'POST', { questions: review.value })
    message.value = '已入库 ' + result.importedCount + ' 道题'
    await poll(task.value.taskId)
    topics.value = await api('/questions/topics')
    await load(true)
  } catch (problem) { error.value = String(problem) }
  finally { busy.value = false }
}

/** 从预览删除本次不准备入库的候选题。 */
function remove() {
  review.value.splice(selected.value, 1)
  selected.value = Math.max(0, Math.min(selected.value, review.value.length - 1))
}

/** 保存题库中已存在的题目。 */
async function save() {
  if (!editing.value) return
  busy.value = true
  error.value = ''
  try {
    await api('/questions/' + editing.value.id, 'PUT', editing.value)
    editing.value = undefined
    await load()
  } catch (problem) { error.value = String(problem) }
  finally { busy.value = false }
}

/** 恢复最近一次导入并显示题库。 */
async function initialize() {
  const id = Number(localStorage.getItem('mindloop.importTask'))
  if (id > 0) void poll(id)
  try { topics.value = await api('/questions/topics'); await load() }
  catch (problem) { error.value = String(problem) }
}

onMounted(initialize)
onUnmounted(() => { active = false; clearTimeout(timer) })
</script>

<template>
  <main class="workspace">
    <h1>资料与题库</h1>
    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <p v-if="message" role="status">{{ message }}</p>
    <section class="panel">
      <h2>导入资料</h2>
      <form class="filters" @submit.prevent="upload">
        <label>专题<input v-model="topic" required placeholder="例如 JVM"></label>
        <label class="droparea" @dragover.prevent @drop.prevent="dropFile">
          {{ file?.name || 'Markdown 或 PDF（选择或拖放）' }}
          <input type="file" accept=".pdf,.md" @change="choose">
        </label>
        <button class="primary" :disabled="busy || !file || !topic.trim() || ['PENDING','PARSING'].includes(task?.status || '')">上传并解析</button>
      </form>
      <template v-if="task">
        <p role="status">{{ task.fileName }} · {{ statusText[task.status] }} {{ task.progress }}%</p>
        <progress v-if="['PENDING','PARSING'].includes(task.status)" :value="task.progress" max="100"></progress>
        <p v-if="task.errorMessage" class="error">{{ task.errorMessage }}</p>
        <div v-if="task.status === 'READY'" class="preview">
          <p>校对完成后确认入库（{{ review.length }} 题）</p>
          <template v-if="review[selected]">
            <label>候选题<select v-model="selected"><option v-for="(row,i) in review" :key="i" :value="i">{{ row.title }}</option></select></label>
            <label>题目<input v-model="review[selected].title"></label>
            <label>参考答案<textarea v-model="review[selected].standardAnswer" rows="8"></textarea></label>
            <button type="button" :aria-expanded="showPreview" @click="showPreview = !showPreview">{{ showPreview ? '收起答案预览' : '预览答案' }}</button>
            <MarkdownText v-if="showPreview" :text="review[selected].standardAnswer" :diagrams="true" />
            <label>追问（每行一条）<textarea :value="review[selected].subQuestions?.join('\n')" rows="3"
              @input="review[selected].subQuestions = ($event.target as HTMLTextAreaElement).value.split('\n')"></textarea></label>
            <div class="filters"><button :disabled="busy" @click="remove">移除此题</button><button class="primary" :disabled="busy" @click="confirm">确认入库</button></div>
          </template>
        </div>
      </template>
    </section>
    <section class="panel">
      <h2>题库</h2>
      <form class="filters" @submit.prevent="load(true)">
        <label>专题<select v-model="filter"><option value="">全部专题</option><option v-for="row in topics" :key="row.topic">{{ row.topic }}</option></select></label>
        <label>关键词<input v-model="keyword"></label>
        <button>搜索</button>
      </form>
      <p v-if="!items.length">没有符合条件的题目。</p>
      <ul class="item-list">
        <li v-for="row in items" :key="row.id">
          <div><small>{{ row.topic }}</small><br>{{ row.title }}</div>
          <button @click="editing = { ...row }">编辑</button>
        </li>
      </ul>
      <form v-if="editing" class="preview" @submit.prevent="save">
        <label>题目<input v-model="editing.title" required></label>
        <label>参考答案<textarea v-model="editing.standardAnswer" rows="8" required></textarea></label>
        <label>追问（每行一条）<textarea :value="editing.subQuestions?.join('\n')" rows="3"
          @input="editing.subQuestions = ($event.target as HTMLTextAreaElement).value.split('\n')"></textarea></label>
        <div class="filters"><button type="button" @click="editing = undefined">取消</button><button class="primary" :disabled="busy">保存</button></div>
      </form>
      <div v-if="total > 20" class="filters">
        <button :disabled="page <= 1" @click="page--; load()">上一页</button>
        <span>第 {{ page }} 页</span>
        <button :disabled="page * 20 >= total" @click="page++; load()">下一页</button>
      </div>
    </section>
  </main>
</template>
