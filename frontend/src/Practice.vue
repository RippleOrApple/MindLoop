<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import MarkdownText from './MarkdownText.vue'
import { api, chat } from './api'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { Shuffle, Layers, CalendarClock, ArrowRight, PanelRightClose, PanelRightOpen, NotebookPen, BookOpen, LockKeyhole, Send, Plus, Check, Pencil, MessageCircle, Keyboard, LibraryBig } from 'lucide-vue-next'
import { loadTopics, notify } from './workspace'
const route = useRoute()
const router = useRouter()
const collapsed = ref(false)
const notePreview = ref(false)
const editingProbes = ref('')
const modes = [
  { mode: 'RANDOM', label: '随机练习', icon: Shuffle },
  { mode: 'TOPIC', label: '专题练习', icon: Layers },
  { mode: 'RECALL', label: '回忆练习', icon: CalendarClock },
] as const

type Mode = 'RANDOM' | 'TOPIC' | 'RECALL'
type ChatMode = 'INTERVIEWER' | 'TUTOR'
type Card = { id: number; title: string; topic: string; source: string; companyTags: string[] }
type Detail = Card & { standardAnswer: string; subQuestions: string[] }
type Grade = { sessionId: number; score: number; matchedPoints: string[]; missedPoints: string[]; comment: string; nextProbeQuestion: string; remainingSubQuestions?: number }
type Message = { role: 'USER' | 'ASSISTANT'; content: string; mode?: ChatMode }
const mode = ref<Mode>(routeMode())
const chatMode = ref<ChatMode>('INTERVIEWER')
const topics = ref<{ topic: string; totalCount: number; dueReviewCount: number }[]>([])
const topic = ref('')
const question = ref<Card | null>(null)
const seen = ref<number[]>([])
const answer = ref('')
const grade = ref<Grade | null>(null)
const messages = ref<Message[]>([])
const remaining = ref<number>()
const draft = ref('')
const detail = ref<Detail | null>(null)
const showAnswer = ref(false)
const tab = ref<'answer' | 'note'>('answer')
type Note = { knowledgePoints: string; nextReviewAt: string; intervalDays: number }
const note = ref<Note | null>(null)
const noteText = ref('')
const noteStatus = ref('')
let timer: ReturnType<typeof setTimeout> | undefined
let pending: Promise<void> | undefined

/** 立即保存尚未提交的笔记改动。 */
async function flushNote() {
  clearTimeout(timer)
  if (pending) await pending
  const id = question.value?.id
  const text = noteText.value
  if (!id || text === (note.value?.knowledgePoints || '')) return
  pending = (async () => {
    const firstSave = !note.value
    noteStatus.value = '正在保存…'
    try {
      note.value = await api<Note>('/notes/by-question/' + id, 'PUT', { knowledgePoints: text })
      noteStatus.value = '已保存'
      if (firstSave) topics.value = await loadTopics().catch(() => topics.value)
    } catch (problem) {
      noteStatus.value = '保存失败'
      throw problem
    }
  })()
  try { await pending } finally { pending = undefined }
}

/** 将连续按键合并为一次保存。 */
function queueNote() {
  clearTimeout(timer)
  noteStatus.value = '等待保存'
  timer = setTimeout(() => void flushNote().catch(problem => { notify(problem, true) }), 1500)
}

/** 查询当前题已有的笔记与调度状态。 */
async function readNote(id: number) {
  note.value = await api<Note | null>('/notes/by-question/' + id)
  noteText.value = note.value?.knowledgePoints || ''
  noteStatus.value = ''
}

/** 将漏答要点或对话内容追加到当前笔记。 */
async function appendNote(snippet: string | string[]) {
  if (!question.value) return
  busy.value = 'note'

  try {
    await flushNote()
    const path = '/notes/by-question/' + question.value.id
    if (Array.isArray(snippet)) {
      const points = snippet.map(point => '- ' + point.replaceAll('\n', '\n  ')).join('\n')
      const knowledgePoints = [noteText.value.trimEnd(), points].filter(Boolean).join('\n\n')
      note.value = await api<Note>(path, 'PUT', { knowledgePoints })
    } else {
      note.value = await api<Note>(path + '/append', 'POST', { snippet })
    }
    noteText.value = note.value.knowledgePoints
    noteStatus.value = '已加入笔记'
    tab.value = 'note'
    collapsed.value = false
    topics.value = await loadTopics()
  } catch (problem) { notify(problem, true) }
  finally { busy.value = '' }
}

/** 在离开练习或打开另一个题号前保存笔记。 */
async function canNavigate() {
  if (blocking.value) return false
  try { await flushNote(); return true }
  catch (problem) { notify(problem, true); return false }
}
onBeforeRouteLeave(canNavigate)
onBeforeRouteUpdate(canNavigate)
const editing = ref(false)
const editingText = ref('')
const busy = ref('')
const blocking = computed(() => Boolean(busy.value && busy.value !== 'next'))
let requestNumber = 0
let initialized = false
let active = true
const asked = ref(0)
const lastMessage = ref<HTMLElement | null>(null)

/** 载入专题后获取本轮第一题。 */
async function initialize() {
  try {
    busy.value = 'next'
    const rows = await loadTopics()
    if (!active) return
    topics.value = rows
    topic.value = rows[0]?.topic || ''
    initialized = true
    await loadRoute()
  } catch (problem) { if (active) notify(problem, true); busy.value = '' }
}

/** 保留当前题直到下一道题查询成功。 */
async function loadNext(early = false, id?: string) {
  const request = ++requestNumber
  busy.value = 'next'

  try {
    await flushNote()
    if (request !== requestNumber) return
    const query = new URLSearchParams({ mode: mode.value })
    if (early) query.set('early', 'true')
    if (mode.value === 'TOPIC') query.set('topic', topic.value)
    if (seen.value.length) query.set('excludeIds', seen.value.join(','))
    const canDraw = id || mode.value !== 'TOPIC' || topic.value
    const next = canDraw ? await api<Card | null>(id ? '/questions/' + encodeURIComponent(id) : '/questions/next?' + query) : null
    if (request !== requestNumber) return
    const nextNote = next ? await api<Note | null>('/notes/by-question/' + next.id) : null
    if (request !== requestNumber) return
    question.value = next
    if (next) seen.value.push(next.id)
    answer.value = ''
    grade.value = null
    messages.value = []
    draft.value = ''
    detail.value = null
    showAnswer.value = false
    editing.value = false
    tab.value = 'answer'
    notePreview.value = false
    noteStatus.value = ''
    note.value = nextNote
    noteText.value = nextNote?.knowledgePoints || ''
  } catch (problem) { if (request === requestNumber) notify(problem, true) }
  finally { if (request === requestNumber) busy.value = '' }
}

/** 读取网址中的模式，不依赖异步返回的专题列表。 */
function routeMode(): Mode {
  return route.query.mode === 'RECALL' ? 'RECALL' : route.query.mode === 'TOPIC' ? 'TOPIC' : 'RANDOM'
}

/** 按网址载入指定题目或练习范围，支持浏览器前进、后退。 */
async function loadRoute() {
  const previous = mode.value
  mode.value = routeMode()
  if (previous !== mode.value) seen.value = []
  const id = typeof route.query.questionId === 'string' ? route.query.questionId : undefined
  await loadNext(false, id)
}

/** 切换模式后保留可分享的网址。 */
function selectMode(next: Mode) {
  seen.value = []
  if (mode.value === next && !route.query.questionId) void loadNext()
  else void router.push({ path: '/practice', query: { mode: next } })
}

/** 离开指定题号后继续当前范围的练习。 */
function advance() {
  if (route.query.questionId) void router.replace({ path: '/practice', query: { mode: mode.value } })
  else void loadNext()
}
watch(() => route.fullPath, () => { if (initialized && route.path === '/practice') void loadRoute() })

/** 切换范围时开启新一轮抽题。 */
function restart() {
  seen.value = []
  void loadNext()
}

/** 首次提交答案后显示评分和首个追问。 */
async function evaluate() {
  if (busy.value || grade.value || !question.value || !answer.value.trim()) return
  busy.value = 'grade'

  try {
    await flushNote()
    const result = await api<Grade>('/practice/evaluate', 'POST', {
      questionId: question.value.id, mode: mode.value, userAnswer: answer.value.trim(),
    })
    grade.value = result
    remaining.value = result.remainingSubQuestions
    asked.value += 1
    if (result.nextProbeQuestion) messages.value = [{ role: 'ASSISTANT', mode: 'INTERVIEWER', content: result.nextProbeQuestion }]
    await readNote(question.value.id)
    topics.value = await loadTopics()
  } catch (problem) { notify(problem, true) }
  finally { busy.value = '' }
}

/** 将流式回复写入最后一条消息，失败后恢复草稿。 */
async function send(content = draft.value.trim()) {
  if (busy.value || !grade.value || !content) return
  const before = messages.value.length
  draft.value = ''
  busy.value = 'chat'

  messages.value.push({ role: 'USER', content }, { role: 'ASSISTANT', mode: chatMode.value, content: '' })
  await nextTick()
  lastMessage.value?.scrollIntoView({ block: 'nearest' })
  try {
    remaining.value = await chat(grade.value.sessionId, chatMode.value, content, text => {
      messages.value[before + 1].content += text
    })
  } catch (problem) {
    messages.value.splice(before)
    draft.value = content
    notify(problem, true)
  } finally { busy.value = '' }
}

/** 答案首次展开时才请求详情。 */
async function toggleAnswer() {
  if (!question.value) return
  if (showAnswer.value) {
    showAnswer.value = false
    editing.value = false
    return
  }
  busy.value = 'answer'

  try {
    detail.value ||= await api<Detail>('/questions/' + question.value.id)
    showAnswer.value = true
  } catch (problem) { notify(problem, true) }
  finally { busy.value = '' }
}

/** 将当前参考答案放入编辑框。 */
function editAnswer() {
  editingText.value = detail.value?.standardAnswer || ''
  editingProbes.value = detail.value?.subQuestions.join('\n') || ''
  editing.value = true
}

/** 保存新版答案并立即更新预览。 */
async function saveAnswer() {
  if (!detail.value || !editingText.value.trim()) return
  busy.value = 'save'

  try {
    detail.value = await api('/questions/' + detail.value.id, 'PUT', {
      title: detail.value.title, standardAnswer: editingText.value, subQuestions: editingProbes.value.split('\n').map(line => line.trim()).filter(Boolean),
    })
    editing.value = false
    notify('参考答案和追问已保存')
  } catch (problem) { notify(problem, true) }
  finally { busy.value = '' }
}

onMounted(initialize)
onBeforeUnmount(() => { active = false; requestNumber++; clearTimeout(timer) })
</script>


<template>
  <main class="workspace">
    <header class="page-head"><h1>面试练习</h1><span class="muted">本次已答 <b>{{ asked }}</b> 题</span></header>
    <div class="toolbar">
      <div class="segment" aria-label="练习模式">
        <button v-for="item in modes" :key="item.mode" :aria-pressed="mode === item.mode" :disabled="!initialized || blocking || (item.mode === 'TOPIC' && !topics.length)" @click="selectMode(item.mode)">
          <component :is="item.icon" />{{ item.label }}
        </button>
      </div>
      <select v-if="mode === 'TOPIC'" v-model="topic" :disabled="!initialized || blocking" aria-label="选择专题" @change="restart">
        <option v-for="row in topics" :key="row.topic" :value="row.topic">{{ row.topic }}（{{ row.totalCount }}）</option>
      </select>
      <div v-if="question" class="actions toolbar-end"><button :aria-expanded="!collapsed" @click="collapsed = !collapsed">
        <component :is="collapsed ? PanelRightOpen : PanelRightClose" />{{ collapsed ? '展开右栏' : '收起右栏' }}</button>
        <button :disabled="!!busy" @click="advance">下一题<ArrowRight /></button>
      </div>
    </div>
    <section v-if="!question" class="panel empty">
      <span class="empty-icon"><LibraryBig /></span>
      <h2>{{ busy === 'next' ? '正在准备题目' : mode === 'RECALL' && topics.length ? '本轮到期复习已完成' : topics.length ? '本轮练习已结束' : '题库还没有题目' }}</h2>
      <p>{{ topics.length ? '可以重开一轮，或切换练习范围。' : '导入一份 Markdown 或 PDF，校对后就可以开始练习。' }}</p>
      <button v-if="!busy && mode === 'RECALL' && topics.length" class="primary" @click="loadNext(true)">提前复习</button>
      <button v-else-if="!busy && topics.length" class="primary" @click="restart">重新练习</button>
      <RouterLink v-else-if="!busy" class="btn primary" to="/library">导入资料<ArrowRight /></RouterLink>
    </section>
    <div v-else class="columns" :class="{ wide: collapsed }">
      <div class="stack">
        <section class="panel question">
          <div class="section-title"><span class="badge"><BookOpen />{{ question.source || question.topic }}</span>
            <div class="actions"><span v-for="tag in question.companyTags" :key="tag" class="tag">{{ tag }}</span></div></div>
          <h2>{{ question.title }}</h2>
          <form class="response" @submit.prevent="evaluate">
            <label for="answer">我的回答</label>
            <textarea id="answer" v-model="answer" rows="7" placeholder="先说结论，再展开关键点…" :disabled="!!grade || !!busy" @keydown.ctrl.enter.prevent="evaluate" @keydown.meta.enter.prevent="evaluate"></textarea>
            <div class="section-title"><small>{{ answer.length }} 字</small><div class="actions"><small v-if="!grade" class="shortcut"><Keyboard /> Ctrl + Enter</small>
              <button v-if="!grade" class="primary" :disabled="!!busy || !answer.trim()">{{ busy === 'grade' ? '正在评分…' : '提交评分' }}<ArrowRight /></button></div></div>
          </form>
        </section>
        <section v-if="grade" class="panel feedback" aria-live="polite">
          <h2>作答反馈</h2>
          <div class="grade-summary"><div class="gauge" :class="grade.score >= 90 ? 'high' : grade.score < 70 ? 'low' : 'mid'">
            <svg viewBox="0 0 80 80" aria-hidden="true"><circle class="track" cx="40" cy="40" r="34"/><circle cx="40" cy="40" r="34" pathLength="100" :stroke-dasharray="grade.score + ' 100'"/></svg><strong>{{ grade.score }}<small>分</small></strong></div>
            <MarkdownText :text="grade.comment" /></div>
          <div class="points-grid">
            <div class="points hit"><h3><Check />已覆盖要点</h3><ul><li v-for="(point,i) in grade.matchedPoints" :key="i">{{ point }}</li></ul><small v-if="!grade.matchedPoints.length">暂无已覆盖要点</small></div>
            <div class="points miss"><h3><Pencil />待补充要点</h3><ul><li v-for="(point,i) in grade.missedPoints" :key="i">{{ point }} <button class="text-btn" :disabled="!!busy" @click="appendNote(point)"><Plus />记入笔记</button></li></ul>
            <button v-if="grade.missedPoints.length" :disabled="!!busy" @click="appendNote(grade.missedPoints)">全部记入笔记</button><small v-else>本次没有漏答要点</small></div>
          </div>
        </section>
        <section v-if="grade" class="panel conversation">
          <div class="section-title"><h2><MessageCircle />继续讨论</h2><div class="segment">
            <button :aria-pressed="chatMode === 'INTERVIEWER'" :disabled="!!busy" @click="chatMode = 'INTERVIEWER'">面试官追问</button>
            <button :aria-pressed="chatMode === 'TUTOR'" :disabled="!!busy" @click="chatMode = 'TUTOR'">自由解惑</button></div></div>
          <div v-for="(message,i) in messages" :key="i" class="message" :class="message.role.toLowerCase()">
            <div class="section-title"><strong>{{ message.role === 'USER' ? '我' : message.mode === 'TUTOR' ? 'AI 导师' : 'AI 面试官' }}</strong>
              <button v-if="message.role === 'ASSISTANT' && message.content" class="text-btn" :disabled="!!busy" @click="appendNote(message.content)"><Plus />存笔记</button></div>
            <MarkdownText :text="message.content || '正在生成…'" :diagrams="!(busy === 'chat' && i === messages.length - 1)" /></div><div ref="lastMessage"></div>
          <form class="chat-form" @submit.prevent="send()"><label for="chat">{{ chatMode === 'TUTOR' ? '你的问题' : '你的追问回答' }}</label>
            <textarea id="chat" v-model="draft" rows="3" :disabled="!!busy" @keydown.ctrl.enter.prevent="send()" @keydown.meta.enter.prevent="send()"></textarea><div class="actions"><button class="primary" :disabled="!!busy || !draft.trim()"><Send />{{ busy === 'chat' ? '正在回复…' : '发送' }}</button>
              <button v-if="chatMode === 'INTERVIEWER'" type="button" :disabled="!!busy || !!draft.trim() || remaining === 0" @click="send('请继续追问下一个尚未覆盖的问题。')">继续追问下一题</button></div></form>
        </section>
      </div>
      <aside v-if="!collapsed" class="panel review">
        <div class="segment side-tabs"><button :aria-pressed="tab === 'answer'" @click="tab = 'answer'"><BookOpen />参考答案</button>
          <button :aria-pressed="tab === 'note'" @click="tab = 'note'"><NotebookPen />我的笔记</button></div>
        <template v-if="tab === 'answer'">
          <div v-if="!showAnswer" class="spoiler"><span class="spoiler-icon"><LockKeyhole /></span><h3>参考答案已折叠</h3><p>先独立作答，再对照知识点。</p>
            <button :disabled="!!busy" @click="toggleAnswer">展开参考答案</button></div>
          <template v-else><div class="section-title"><h3>参考答案</h3><button class="text-btn" :disabled="!!busy" @click="toggleAnswer">收起</button></div>
            <div v-if="editing" class="stack"><label>编辑参考答案<textarea v-model="editingText" rows="9"></textarea></label>
              <label>追问（每行一条）<textarea v-model="editingProbes" rows="4"></textarea></label><div class="actions">
                <button class="primary" :disabled="!!busy || !editingText.trim()" @click="saveAnswer">保存答案</button><button :disabled="!!busy" @click="editing = false">取消</button></div></div>
            <template v-else><MarkdownText :text="detail?.standardAnswer || ''" diagrams />
              <template v-if="detail?.subQuestions.length"><h3>关联追问</h3><ul><li v-for="(probe,i) in detail.subQuestions" :key="i">{{ probe }}</li></ul></template>
              <button :disabled="!!busy" @click="editAnswer"><Pencil />编辑答案</button></template>
          </template>
        </template>
        <template v-else><section class="review-state"><h3><CalendarClock />复习计划 <small>SM-2</small></h3>
          <dl><dt>下次复习</dt><dd>{{ note ? new Date(note.nextReviewAt).toLocaleString('zh-CN') : '首次保存后安排' }}</dd>
            <dt>间隔</dt><dd>{{ note ? note.intervalDays + ' 天' : '—' }}</dd></dl>
          <small class="save-state" role="status" :class="{ unsaved: noteStatus.includes('失败') || noteStatus.includes('等待') }">{{ noteStatus || (note ? '已同步' : '尚无笔记') }}</small></section>
          <div class="section-title"><h3>知识点笔记</h3><div class="segment"><button :aria-pressed="!notePreview" @click="notePreview = false">编辑</button><button :aria-pressed="notePreview" @click="notePreview = true">预览</button></div></div>
          <textarea v-if="!notePreview" id="note" v-model="noteText" aria-label="知识点笔记" rows="9" :disabled="!!busy" placeholder="记下自己的总结或漏答点…" @input="queueNote"></textarea>
          <MarkdownText v-else :text="noteText || '还没有笔记内容。'" diagrams />
          <button v-if="noteStatus === '保存失败'" :disabled="!!busy" @click="queueNote">重试保存</button>
        </template>
      </aside>
    </div>
  </main>
</template>
