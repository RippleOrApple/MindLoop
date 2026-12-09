<script setup lang="ts">
import { onMounted } from 'vue'
import { Infinity as Loop, PanelsTopLeft, LibraryBig, ChartNoAxesColumnIncreasing, Settings2, CalendarClock, X, CircleCheck, CircleAlert } from 'lucide-vue-next'
import { dismiss, dueCount, loadTopics, notices, notify } from './workspace'

const links = [
  { path: '/practice', title: '面试练习', icon: PanelsTopLeft },
  { path: '/library', title: '资料与题库', icon: LibraryBig },
  { path: '/history', title: '成绩历史', icon: ChartNoAxesColumnIncreasing },
  { path: '/settings', title: '系统设置', icon: Settings2 },
]
onMounted(() => { void loadTopics().catch(error => notify(error, true)) })
</script>
<template>
  <header class="masthead"><div class="nav-inner">
    <RouterLink class="brand" to="/practice"><span class="mark"><Loop /></span>MindLoop</RouterLink>
    <nav class="nav-tabs" aria-label="主导航"><RouterLink v-for="link in links" :key="link.path" :to="link.path"><component :is="link.icon" />{{ link.title }}</RouterLink></nav>
    <RouterLink class="due-pill" to="/practice?mode=RECALL"><CalendarClock />今日待复习 <b>{{ dueCount ?? '…' }}</b></RouterLink>
  </div></header>
  <RouterView />
  <div class="toasts" aria-live="polite" aria-relevant="additions">
    <div v-for="item in notices" :key="item.id" class="toast" :class="{ danger: item.error }" :role="item.error ? 'alert' : 'status'">
      <component :is="item.error ? CircleAlert : CircleCheck" /><span>{{ item.text }}</span><button class="icon-only" aria-label="关闭提示" @click="dismiss(item.id)"><X /></button>
    </div>
  </div>
</template>
