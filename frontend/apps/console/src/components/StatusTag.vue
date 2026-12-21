<script setup lang="ts">
import { computed } from 'vue'
const props = defineProps<{ status: string }>()
const color = computed(() => ({ running: 'processing', queued: 'blue', completed: 'success', approved: 'success', failed: 'error', rejected: 'error', cancelled: 'default', waiting_approval: 'warning', paused: 'orange' } as Record<string,string>)[props.status] ?? 'default')
</script>
<template><a-tag :color="color">{{ status }}</a-tag></template>
