<script setup lang="ts">
import { computed } from 'vue'
import { renderMarkdown } from '../utils/markdown'

const props = withDefaults(defineProps<{ source?: string | null; compact?: boolean }>(), {
  source: '',
  compact: false,
})
const html = computed(() => renderMarkdown(props.source ?? ''))
</script>

<template>
  <div class="fc-markdown" :class="{ compact }" v-html="html" />
</template>
