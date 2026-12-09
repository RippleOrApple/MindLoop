<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref } from 'vue'
import { X } from 'lucide-vue-next'
defineProps<{ title: string; busy?: boolean }>()
const emit = defineEmits<{ close: [] }>()
const dialog = ref<HTMLDialogElement>()

/** 允许关闭空闲的弹窗，保存期间留在当前表单。 */
function close(busy?: boolean) {
  if (!busy) emit('close')
}
onMounted(() => dialog.value?.showModal())
onBeforeUnmount(() => dialog.value?.close())
</script>
<template>
  <dialog ref="dialog" class="modal" :aria-label="title" @cancel.prevent="close(busy)" @click.self="close(busy)">
    <div class="modal-sheet">
      <header class="section-title"><h2>{{ title }}</h2><button class="icon-only" :disabled="busy" aria-label="关闭" @click="close(busy)"><X /></button></header>
      <slot />
    </div>
  </dialog>
</template>
