<script setup lang="ts">
import { nextTick, onMounted, onUnmounted, ref } from 'vue'
import { init, use, type EChartsType } from 'echarts/core'
import { BarChart, LineChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import { Activity, Target, CalendarClock, List, ChartSpline } from 'lucide-vue-next'
import MarkdownText from './MarkdownText.vue'
import Modal from './Modal.vue'
import { notify } from './workspace'
import { api } from './api'

use([BarChart, LineChart, GridComponent, LegendComponent, TooltipComponent, CanvasRenderer])
type Topic = { topic: string; avgScore: number; attemptCount: number; masteryRate: number }
type RecordRow = { id: number; title: string; topic: string; mode: string; score: number; createdAt: string }
type Detail = { session: { userAnswer: string; comment: string; matchedPoints: string[]; missedPoints: string[] }; messages: { id: number; role: string; content: string }[] }
type Day = { date: string; avgScore: number; count: number }
const modes: Record<string,string> = { RANDOM:'随机练习', TOPIC:'专题练习', RECALL:'回忆练习' }
const days = ref(30)
const overview = ref({ totalCount:0, avgScore:0, dueReviewCount:0 })
const topics = ref<Topic[]>([])
const topic = ref('')
const mode = ref('')
const min = ref(0)
const max = ref(100)
const records = ref<RecordRow[]>([])
const page = ref(1)
const total = ref(0)
const current = ref<Detail>()
const tooltip = { trigger:'axis', confine:true, backgroundColor:'#ffffff', borderColor:'#e2e8f0', textStyle:{color:'#334155'} }
const gridLine = { lineStyle: {color:'#edf1f6'} }
const fill = { type:'linear', x:0, y:0, x2:0, y2:1, colorStops:[{offset:0,color:'#a5b4fc'},{offset:1,color:'#ffffff'}] }
const trendNode = ref<HTMLElement>()
const masteryNode = ref<HTMLElement>()
let trendChart: EChartsType | undefined
let masteryChart: EChartsType | undefined
let observer: ResizeObserver | undefined
let active = true

/** 加载概览、时间趋势及专题掌握度。 */
async function charts() {
  try {
    const [summary, trend, groups] = await Promise.all([
      api<typeof overview.value>('/stats/overview?days=' + days.value),
      api<Day[]>('/stats/trend?' + new URLSearchParams({ days:String(days.value), topic:topic.value })),
      api<Topic[]>('/stats/topics'),
    ])
    if (!active) return
    overview.value = summary
    topics.value = groups
    await nextTick()
    if (!trendNode.value || !masteryNode.value) return
    trendChart ||= init(trendNode.value)
    masteryChart ||= init(masteryNode.value)
    trendChart.setOption({
      tooltip, legend:{ top: 0 }, grid:{ left:48,right:56,top:45,bottom:32 },
      xAxis:{ type:'category', data:trend.map(row => row.date.slice(5)) },
      yAxis:[{ type:'value', splitLine:gridLine, min:0,max:100 },{ type:'value', splitLine:gridLine, minInterval:1 }],
      series:[
        { name:'平均分',type:'line',data:trend.map(row => row.count ? row.avgScore : null),smooth:true, color:'#4f46e5', areaStyle:{color:fill,opacity:.42} },
        { name:'作答量',type:'bar',yAxisIndex:1,data:trend.map(row => row.count),color:'#a5b4fc',barMaxWidth:24,itemStyle:{borderRadius:[4,4,0,0]} },
      ],
    })
    masteryChart.setOption({
      tooltip, grid:{ left:8,right:18,top:14,bottom:8,containLabel:true },
      xAxis:{ type:'value', splitLine:gridLine, min:0,max:100,axisLabel:{ formatter:'{value}%' } },
      yAxis:{ type:'category', inverse:true, data:groups.map(row => row.topic),
        axisLabel:{ interval:0, width:96, overflow:'truncate' } },
      series:[{ name:'掌握率',type:'bar',data:groups.map(row => row.masteryRate),color:'#4f46e5',barMaxWidth:20,itemStyle:{borderRadius:[0,5,5,0]} }],
    })
    if (!observer) {
      observer = new ResizeObserver(() => { trendChart?.resize(); masteryChart?.resize() })
      observer.observe(trendNode.value)
      observer.observe(masteryNode.value)
    }
  } catch (problem) { notify(problem, true) }
}

/** 读取一页作答明细。 */
async function load(reset = false) {
  if (reset) page.value = 1
  try {
    const query = new URLSearchParams({ topic:topic.value, mode:mode.value, page:String(page.value), size:'15',
      minScore:String(min.value), maxScore:String(max.value) })
    const result = await api<{items: RecordRow[]; total: number}>('/stats/history?' + query)
    records.value = result.items
    total.value = result.total
    current.value = undefined
  } catch (problem) { notify(problem, true) }
}

/** 打开某一次作答和完整追问。 */
async function open(id: number) {
  try { current.value = await api('/practice/sessions/' + id) }
  catch (problem) { notify(problem, true) }
}

/** 将数据库的 UTC 时间显示为本地时间。 */
function formatTime(value: string) {
  const normalized = value.replace(' ', 'T')
  const date = new Date(/[Z+-]\d{0,2}:?\d{0,2}$/.test(normalized) ? normalized : normalized + 'Z')
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN')
}

onMounted(() => { void charts(); void load() })
onUnmounted(() => { active = false; observer?.disconnect(); trendChart?.dispose(); masteryChart?.dispose() })
</script>

<template>
  <main class="workspace">
    <header class="page-head"><h1>成绩历史</h1>
      <label>统计时段<select v-model.number="days" @change="charts"><option :value="7">近 7 天</option><option :value="30">近 30 天</option><option :value="90">近 90 天</option></select></label>
    </header>
    <div class="metrics">
      <div><Activity />作答次数<strong>{{ overview.totalCount }}</strong></div>
      <div><Target />平均分<strong>{{ overview.avgScore }}</strong></div>
      <div><CalendarClock />待复习<strong>{{ overview.dueReviewCount }}</strong></div>
    </div>
    <div class="chart-grid">
      <section class="panel"><h2><ChartSpline />练习趋势</h2><div ref="trendNode" class="chart" aria-label="每日平均分和作答量"></div></section>
      <section class="panel"><h2>专题掌握率</h2><div ref="masteryNode" class="chart" :style="{ height: Math.max(245, topics.length * 33 + 60) + 'px' }" aria-label="各专题掌握率"></div><p>按专题全部题目计算，最近一次作答达到 80 分视为掌握。</p></section>
    </div>
    <section class="panel">
      <h2><List />作答记录</h2>
      <form class="filters" @submit.prevent="load(true); charts()">
        <label>专题<select v-model="topic"><option value="">全部专题</option><option v-for="row in topics" :key="row.topic">{{ row.topic }}</option></select></label>
        <label>模式<select v-model="mode"><option value="">全部模式</option><option v-for="(label,value) in modes" :key="value" :value="value">{{ label }}</option></select></label>
        <label>最低分<input v-model.number="min" required type="number" min="0" max="100"></label>
        <label>最高分<input v-model.number="max" required type="number" min="0" max="100"></label>
        <button>筛选</button>
      </form>
      <p v-if="!records.length">没有符合条件的作答记录。</p>
      <ul class="item-list">
        <li v-for="row in records" :key="row.id"><div><small>{{ row.topic }} · {{ modes[row.mode] }} · {{ formatTime(row.createdAt) }}</small><br>{{ row.title }}</div><div>{{ row.score }} 分 <button @click="open(row.id)">查看</button></div></li>
      </ul>
      <div v-if="total > 15" class="filters"><button :disabled="page <= 1" @click="page--; load()">上一页</button><span>第 {{ page }} 页</span><button :disabled="page * 15 >= total" @click="page++; load()">下一页</button></div>
      <Modal v-if="current" title="作答详情" @close="current = undefined">
        <h3>我的回答</h3><MarkdownText :text="current.session.userAnswer" />
        <h3>评分点评</h3><MarkdownText :text="current.session.comment" />
        <p v-if="current.session.matchedPoints.length">已覆盖：{{ current.session.matchedPoints.join('、') }}</p>
        <p v-if="current.session.missedPoints.length">待补充：{{ current.session.missedPoints.join('、') }}</p>
        <div v-for="item in current.messages" :key="item.id" class="message" :class="item.role.toLowerCase()"><strong>{{ item.role === 'USER' ? '我' : 'AI' }}</strong><MarkdownText :text="item.content" diagrams /></div>
      </Modal>
    </section>
  </main>
</template>
