import { createApp } from 'vue'
import App from './App.vue'
import './style.css'
import { createRouter, createWebHistory } from 'vue-router'

const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/', redirect: '/practice' },
    { path: '/practice', component: () => import('./Practice.vue') },
    { path: '/library', component: () => import('./Library.vue') },
    { path: '/history', component: () => import('./History.vue') },
    { path: '/settings', component: () => import('./Settings.vue') },
  ],
})

createApp(App).use(router).mount('#app')
