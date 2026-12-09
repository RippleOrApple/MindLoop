<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import MarkdownText from './MarkdownText.vue'
import { api, chat } from './api'
import { onBeforeRouteLeave } from 'vue-router'

type Mode = 'RANDOM' | 'TOPIC' | 'RECALL'
type ChatMode = 'INTERVIEWER' | 'TUTOR'
type Card = { id: number; title: string; topic: string; source: string; companyTags: string[] }
type Detail = Card & { standardAnswer: string; subQuestions: string[] }
type Grade = { sessionId: number; score: number; matchedPoints: string[]; missedPoints: string[]; comment: string; nextProbeQuestion: string }
type Message = { role: 'USER' | 'ASSISTANT'; content: string }
const mode = ref<Mode>('RANDOM')
const chatMode = ref<ChatMode>('INTERVIEWER')
const topics = ref<{ topic: string; totalCount: number; dueReviewCount: number }[]>([])
const topic = ref('')
const question = ref<Card | null>(null)
const seen = ref<number[]>([])
const answer = ref('')
const grade = ref<Grade | null>(null)
const messages = ref<Message[]>([])
const draft = ref('')
const detail = ref<Detail | null>(null)
const showAnswer = ref(false)
const tab = ref<'answer' | 'note'>('answer')
type Note = { knowledgePoints: string; nextReviewAt: string; intervalDays: number }
const note = ref<Note | null>(null)
const noteText = ref('')
const noteStatus = ref('')
const dueCount = computed(() => topics.value.reduce((sum, row) => sum + row.dueReviewCount, 0))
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
      if (firstSave) topics.value = await api<typeof topics.value>('/questions/topics').catch(() => topics.value)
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
  timer = setTimeout(() => void flushNote().catch(problem => { error.value = describe(problem) }), 1500)
}

/** 查询当前题已有的笔记与调度状态。 */
async function readNote(id: number) {
  note.value = await api<Note | null>('/notes/by-question/' + id)
  noteText.value = note.value?.knowledgePoints || ''
  noteStatus.value = ''
}

/** 将漏答要点或对话内容追加到当前笔记。 */
async function appendNote(snippet: string) {
  if (!question.value) return
  busy.value = 'note'
  error.value = ''
  try {
    await flushNote()
    note.value = await api<Note>('/notes/by-question/' + question.value.id + '/append', 'POST', { snippet })
    noteText.value = note.value.knowledgePoints
    noteStatus.value = '已加入笔记'
    tab.value = 'note'
    topics.value = await api('/questions/topics')
  } catch (problem) { error.value = describe(problem) }
  finally { busy.value = '' }
}

onBeforeRouteLeave(async () => {
  if (busy.value) return false
  try { await flushNote(); return true }
  catch (problem) { error.value = describe(problem); return false }
})
const editing = ref(false)
const editingText = ref('')
const busy = ref('')
const error = ref('')
const asked = ref(0)
const lastMessage = ref<HTMLElement | null>(null)
/** 用中文显示接口错误。 */
function describe(problem: unknown) {
  return problem instanceof Error ? problem.message : '操作失败，请重试'
}

/** 载入专题后获取本轮第一题。 */
async function initialize() {
  try {
    topics.value = await api('/questions/topics')
    topic.value = topics.value[0]?.topic || ''
    await loadNext()
  } catch (problem) { error.value = describe(problem) }
}

/** 保留当前题直到下一道题查询成功。 */
async function loadNext(early = false) {
  busy.value = 'next'
  error.value = ''
  try {
    await flushNote()
    const query = new URLSearchParams({ mode: mode.value })
    if (early) query.set('early', 'true')
    if (mode.value === 'TOPIC') query.set('topic', topic.value)
    if (seen.value.length) query.set('excludeIds', seen.value.join(','))
    const next = await api<Card | null>('/questions/next?' + query)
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
    note.value = null
    noteText.value = ''
    if (next) await readNote(next.id)
  } catch (problem) { error.value = describe(problem) }
  finally { busy.value = '' }
}

/** 切换范围时开启新一轮抽题。 */
function restart() {
  seen.value = []
  void loadNext()
}

/** 首次提交答案后显示评分和首个追问。 */
async function evaluate() {
  if (!question.value || !answer.value.trim()) return
  busy.value = 'grade'
  error.value = ''
  try {
    await flushNote()
    const result = await api<Grade>('/practice/evaluate', 'POST', {
      questionId: question.value.id, mode: mode.value, userAnswer: answer.value.trim(),
    })
    grade.value = result
    asked.value += 1
    if (result.nextProbeQuestion) messages.value = [{ role: 'ASSISTANT', content: result.nextProbeQuestion }]
    await readNote(question.value.id)
    topics.value = await api('/questions/topics')
  } catch (problem) { error.value = describe(problem) }
  finally { busy.value = '' }
}

/** 将流式回复写入最后一条消息，失败后恢复草稿。 */
async function send() {
  if (!grade.value || !draft.value.trim()) return
  const content = draft.value.trim()
  const before = messages.value.length
  draft.value = ''
  busy.value = 'chat'
  error.value = ''
  messages.value.push({ role: 'USER', content }, { role: 'ASSISTANT', content: '' })
  await nextTick()
  lastMessage.value?.scrollIntoView({ block: 'nearest' })
  try {
    await chat(grade.value.sessionId, chatMode.value, content, text => {
      messages.value[before + 1].content += text
    })
  } catch (problem) {
    messages.value.splice(before)
    draft.value = content
    error.value = describe(problem)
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
  error.value = ''
  try {
    detail.value ||= await api<Detail>('/questions/' + question.value.id)
    showAnswer.value = true
  } catch (problem) { error.value = describe(problem) }
  finally { busy.value = '' }
}

/** 将当前参考答案放入编辑框。 */
function editAnswer() {
  editingText.value = detail.value?.standardAnswer || ''
  editing.value = true
}

/** 保存新版答案并立即更新预览。 */
async function saveAnswer() {
  if (!detail.value || !editingText.value.trim()) return
  busy.value = 'save'
  error.value = ''
  try {
    detail.value = await api('/questions/' + detail.value.id, 'PUT', {
      title: detail.value.title, standardAnswer: editingText.value, subQuestions: detail.value.subQuestions,
    })
    editing.value = false
  } catch (problem) { error.value = describe(problem) }
  finally { busy.value = '' }
}

onMounted(initialize)
</script>

<template>
  <main class="workspace">
    <div class="toolbar">
      <div class="modes" aria-label="练习模式">
        <button :class="{ selected: mode === 'RANDOM' }" :aria-pressed="mode === 'RANDOM'" :disabled="!!busy"
          @click="mode = 'RANDOM'; restart()">随机练习</button>
        <button :class="{ selected: mode === 'TOPIC' }" :aria-pressed="mode === 'TOPIC'" :disabled="!!busy || !topics.length"
          @click="mode = 'TOPIC'; restart()">专题练习</button>
        <button :class="{ selected: mode === 'RECALL' }" :aria-pressed="mode === 'RECALL'" :disabled="!!busy"
          @click="mode = 'RECALL'; restart()">回忆练习（{{ dueCount }}）</button>
      </div>
      <select v-if="mode === 'TOPIC'" v-model="topic" aria-label="选择专题" :disabled="!!busy" @change="restart">
        <option v-for="item in topics" :key="item.topic" :value="item.topic">{{ item.topic }}（{{ item.totalCount }}）</option>
      </select>
      <span class="practice-count">本次已答 {{ asked }} 题</span>
      <button class="subtle next" :disabled="!!busy || !topics.length" @click="loadNext()">
        {{ busy === 'next' ? '正在取题…' : '下一题' }}
      </button>
    </div>

    <p v-if="error" class="error" role="alert">{{ error }}</p>
    <section v-if="!question" class="empty">
      <h1>{{ busy === 'next' ? '正在准备题目' : mode === 'RECALL' && topics.length ? '本轮到期复习已完成' : topics.length ? '本轮练习已结束' : '题库还没有题目' }}</h1>
      <p v-if="!busy">{{ topics.length ? '可以重开一轮，或切换到其他专题。' : '请先导入资料并确认入库。' }}</p>
      <button v-if="!busy && mode === 'RECALL' && topics.length" class="primary" @click="loadNext(true)">提前复习</button>
      <button v-else-if="!busy && topics.length" class="primary" @click="restart">重新练习</button>
      <RouterLink v-else-if="!busy" class="nav-action" to="/library">导入资料</RouterLink>

    </section>
    <div v-else class="columns">
      <section class="practice">
        <div class="question">
          <p class="source">{{ question.source || question.topic }}</p>
          <h1>{{ question.title }}</h1>
          <span v-for="tag in question.companyTags" :key="tag" class="tag">{{ tag }}</span>
        </div>
        <form class="response" @submit.prevent="evaluate">
          <label for="answer">我的回答</label>
          <textarea id="answer" v-model="answer" rows="8" placeholder="先说结论，再展开关键点。"
            :disabled="!!grade || !!busy"></textarea>
          <button v-if="!grade" class="primary" :disabled="!!busy || !answer.trim()">{{ busy === 'grade' ? '正在评分…' : '提交评分' }}</button>
        </form>

        <section v-if="grade" class="conversation" aria-labelledby="chat-title">
          <div class="section-title"><h2 id="chat-title">继续讨论</h2>
            <select v-model="chatMode" aria-label="选择对话模式" :disabled="!!busy">
              <option value="INTERVIEWER">面试官追问</option><option value="TUTOR">自由解惑</option>
            </select>
          </div>
          <div v-for="(message, index) in messages" :key="index" class="message" :class="message.role.toLowerCase()">
            <strong>{{ message.role === 'USER' ? '我' : 'AI' }}</strong>
            <MarkdownText :text="message.content || '正在生成…'" />
            <button v-if="message.role === 'ASSISTANT' && message.content" :disabled="!!busy"
              class="subtle" type="button" @click="appendNote(message.content)">加入笔记</button>
          </div>
          <div ref="lastMessage"></div>
          <form class="chat-form" @submit.prevent="send">
            <label for="chat">{{ chatMode === 'TUTOR' ? '你的问题' : '你的追问回答' }}</label>
            <textarea id="chat" v-model="draft" rows="3" :disabled="!!busy"></textarea>
            <button class="primary" :disabled="!!busy || !draft.trim()">{{ busy === 'chat' ? '正在回复…' : '发送' }}</button>
          </form>
        </section>
      </section>

      <aside class="review">
        <div class="modes side-tabs" aria-label="右栏内容">
          <button :class="{ selected: tab === 'answer' }" @click="tab = 'answer'">参考答案</button>
          <button :class="{ selected: tab === 'note' }" @click="tab = 'note'">我的笔记</button>
        </div>
        <div v-if="tab === 'note'">
          <label for="note">知识点笔记</label>
          <textarea id="note" v-model="noteText" rows="8" placeholder="记下自己的总结或漏答点。" :disabled="!!busy" @input="queueNote"></textarea>
          <p role="status">{{ noteStatus }}</p>
          <button v-if="noteStatus === '保存失败'" :disabled="!!busy" @click="queueNote">重试保存</button>
          <p v-if="note">下次复习 {{ new Date(note.nextReviewAt).toLocaleString('zh-CN') }}，间隔 {{ note.intervalDays }} 天</p>
          <MarkdownText :text="noteText" :diagrams="true" />
        </div>
        <template v-else>
        <div class="section-title">
          <h2>参考答案</h2>
          <button class="subtle" :disabled="!!busy" :aria-expanded="showAnswer" @click="toggleAnswer">{{ showAnswer ? '收起' : '展开' }}</button>
        </div>
        <template v-if="showAnswer">
          <div v-if="editing" class="edit">
            <label for="edit-answer">编辑参考答案</label>
            <textarea id="edit-answer" v-model="editingText" rows="10" :disabled="!!busy"></textarea>
            <div class="actions">
              <button class="primary" :disabled="!!busy || !editingText.trim()" @click="saveAnswer">保存答案</button>
              <button class="subtle" :disabled="!!busy" @click="editing = false">取消</button>
            </div>
          </div>
          <template v-else>
            <MarkdownText :text="detail?.standardAnswer || ''" :diagrams="true" />
            <button class="subtle" :disabled="!!busy" @click="editAnswer">编辑答案</button>
          </template>
        </template>
        </template>
        <div v-if="grade" class="feedback" aria-live="polite">
          <h2>作答反馈</h2>
          <div class="score"><strong>{{ grade.score }}</strong><span> / 100 分</span></div>
          <p>{{ grade.comment }}</p>
          <h3 v-if="grade.matchedPoints.length">已覆盖要点</h3>
          <ul v-if="grade.matchedPoints.length"><li v-for="point in grade.matchedPoints" :key="point">{{ point }}</li></ul>
          <h3 v-if="grade.missedPoints.length">待补充要点</h3>
          <ul v-if="grade.missedPoints.length"><li v-for="point in grade.missedPoints" :key="point">{{ point }} <button class="subtle" :disabled="!!busy" @click="appendNote(point)">记入笔记</button></li></ul>
        </div>
      </aside>
    </div>
  </main>
</template>
