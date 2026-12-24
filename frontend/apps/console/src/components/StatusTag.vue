<script setup lang="ts">
import { computed } from 'vue'
import { statusLabel, type StatusContext } from '../utils/labels'

const props = withDefaults(defineProps<{ status: string; context?: StatusContext }>(), { context: 'default' })
const label = computed(() => statusLabel(props.status, props.context))
const color = computed(() => {
  const value = String(props.status || '').toLowerCase()
  if (['running', 'in_progress', 'analyzing', 'processing', 'indexing', 'queued', 'ready'].includes(value)) return 'processing'
  if (['pending', 'draft', 'created'].includes(value)) return 'blue'
  if (['completed', 'succeeded', 'passed', 'approved', 'accepted', 'deployed', 'active', 'indexed', 'online', 'published'].includes(value)) return 'success'
  if (['failed', 'rejected', 'error', 'blocked', 'invalid'].includes(value)) return 'error'
  if (['waiting_approval', 'paused', 'warning', 'information_required', 'changes_requested', 'escalated', 'timeout'].includes(value)) return 'warning'
  return 'default'
})
</script>

<template><a-tag :color="color">{{ label }}</a-tag></template>
