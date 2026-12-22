<script setup lang="ts">
import { computed } from 'vue'
import { Handle, Position } from '@xyflow/vue'
import AppIcon from './AppIcon.vue'

interface FlowTag { text: string; warn?: boolean; mono?: boolean }
interface FlowNodeData { label?: string; subtitle?: string; nodeType?: string; tags?: FlowTag[]; status?: string }
const props = defineProps<{ id: string; data: FlowNodeData; selected?: boolean }>()

const kind = computed(() => String(props.data.nodeType || 'AGENT').toLowerCase())
const statusLabels: Record<string, string> = {
  pending: '待执行', running: '运行中', succeeded: '已完成', failed: '失败', skipped: '已跳过',
  waiting_approval: '待确认', cancelled: '已取消', blocked: '已阻塞', ready: '就绪',
}
const iconMap: Record<string, string> = {
  agent: 'bot', human_gate: 'hand', quality_gate: 'shield', test: 'test', build: 'layers',
  script: 'terminal', git: 'git', start: 'play', end: 'check', condition: 'branch',
}
const status = computed(() => props.data.status ? (statusLabels[props.data.status] ?? props.data.status) : '')
const icon = computed(() => iconMap[kind.value] ?? 'bot')
const initials = computed(() => String(props.data.label || '?').trim().slice(0, 1).toUpperCase())
const showTarget = computed(() => kind.value !== 'start')
const showSource = computed(() => kind.value !== 'end')
</script>

<template>
  <div class="fc-flow-node" :class="[`t-${kind}`, { selected, [`s-${data.status}`]: data.status }]">
    <Handle v-if="showTarget" class="fc-handle in" type="target" :position="Position.Left" />
    <div class="fc-node-head">
      <div class="fc-node-tile">
        <span v-if="kind === 'agent'">{{ initials }}</span>
        <AppIcon v-else :name="icon" :size="16" />
      </div>
      <div class="fc-node-title">
        <b>{{ data.label || id }}</b>
        <small>{{ data.subtitle || kind.toUpperCase() }}</small>
      </div>
      <span v-if="status" class="fc-node-status" :class="data.status">{{ status }}</span>
    </div>
    <div v-if="data.tags && data.tags.length" class="fc-node-body">
      <span v-for="(tag, index) in data.tags.slice(0, 2)" :key="index" class="fc-node-tag" :class="{ warn: tag.warn, mono: tag.mono }">
        {{ tag.text }}
      </span>
    </div>
    <div class="fc-node-foot">
      <span>输入</span>
      <span class="fc-node-ports"><i class="ok" />成功<i />输出</span>
    </div>
    <Handle v-if="showSource" class="fc-handle out" type="source" :position="Position.Right" />
  </div>
</template>

<style scoped>
.fc-flow-node {
  --tint: var(--fc-accent);
  position: relative;
  width: 244px;
  min-height: 92px;
  padding: 0;
  overflow: visible;
  border: 1px solid var(--fc-border-strong);
  border-radius: 13px;
  background: var(--fc-surface);
  color: var(--fc-text);
  box-shadow: var(--fc-shadow-sm);
  transition: border-color .15s, box-shadow .15s;
}
.fc-flow-node::before {
  content: "";
  position: absolute;
  left: -1px;
  top: 13px;
  bottom: 13px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: var(--tint);
}
.fc-flow-node:hover { border-color: color-mix(in srgb, var(--tint) 58%, var(--fc-border-strong)); box-shadow: var(--fc-shadow); }
.fc-flow-node.selected { border-color: var(--tint); box-shadow: 0 0 0 3px color-mix(in srgb, var(--tint) 17%, transparent), var(--fc-shadow); }
.fc-flow-node.t-agent { --tint: #4f6bff; }
.fc-flow-node.t-human_gate { --tint: #10a37f; }
.fc-flow-node.t-quality_gate { --tint: #0ea5a4; }
.fc-flow-node.t-test { --tint: #7b61ff; }
.fc-flow-node.t-build { --tint: #0e9f6e; }
.fc-flow-node.t-script { --tint: #d97706; }
.fc-flow-node.t-git { --tint: #0ea5e9; }
.fc-flow-node.t-start, .fc-flow-node.t-end { --tint: #64748b; }
.fc-flow-node.t-condition { --tint: #ec4899; }
.fc-node-head { display: flex; align-items: center; gap: 9px; padding: 13px 12px 8px 15px; }
.fc-node-tile { width: 32px; height: 32px; display: grid; place-items: center; flex: none; border-radius: 9px; background: color-mix(in srgb, var(--tint) 13%, transparent); color: var(--tint); font-weight: 750; font-size: 13px; }
.fc-node-title { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; }
.fc-node-title b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 12.5px; font-weight: 620; }
.fc-node-title small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--fc-muted); font-size: 10.5px; }
.fc-node-status { flex: none; padding: 3px 6px; border-radius: 999px; background: var(--fc-surface-3); color: var(--fc-muted); font-size: 9.5px; }
.fc-node-status.running { background: var(--fc-accent-soft); color: var(--fc-accent); }
.fc-node-status.succeeded { background: color-mix(in srgb, var(--fc-success) 13%, transparent); color: var(--fc-success); }
.fc-node-status.failed, .fc-node-status.blocked { background: color-mix(in srgb, var(--fc-error) 11%, transparent); color: var(--fc-error); }
.fc-node-status.waiting_approval { background: color-mix(in srgb, var(--fc-warning) 13%, transparent); color: var(--fc-warning); }
.fc-node-body { display: flex; gap: 5px; padding: 0 12px 9px 15px; overflow: hidden; }
.fc-node-tag { max-width: 140px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; padding: 3px 6px; border-radius: 6px; background: var(--fc-surface-3); color: var(--fc-muted); font-size: 9.5px; }
.fc-node-tag.warn { background: color-mix(in srgb, var(--fc-warning) 12%, transparent); color: var(--fc-warning); }
.fc-node-tag.mono { font-family: var(--fc-mono); }
.fc-node-foot { display: flex; align-items: center; justify-content: space-between; padding: 7px 11px 8px 15px; border-top: 1px solid var(--fc-border); color: var(--fc-muted-2); font-size: 9.5px; }
.fc-node-ports { display: inline-flex; align-items: center; gap: 4px; }
.fc-node-ports i { width: 6px; height: 6px; border-radius: 50%; background: var(--fc-success); }
.fc-handle { width: 9px !important; height: 9px !important; border: 2px solid var(--fc-surface) !important; background: var(--fc-accent) !important; box-shadow: 0 0 0 1px var(--fc-accent); }
.fc-handle.in { left: -5px !important; }
.fc-handle.out { right: -5px !important; }
</style>
