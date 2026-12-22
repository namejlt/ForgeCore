<script setup lang="ts">
import { computed } from 'vue'
import { BaseEdge, EdgeLabelRenderer, getBezierPath, Position } from '@xyflow/vue'

interface FlowEdgeData { condition?: string; label?: string }
const props = defineProps<{
  id: string
  sourceX: number
  sourceY: number
  targetX: number
  targetY: number
  sourcePosition: Position
  targetPosition: Position
  data?: FlowEdgeData
  selected?: boolean
  markerEnd?: string
}>()

const pathData = computed(() => getBezierPath({
  sourceX: props.sourceX,
  sourceY: props.sourceY,
  sourcePosition: props.sourcePosition,
  targetX: props.targetX,
  targetY: props.targetY,
  targetPosition: props.targetPosition,
  curvature: 0.38,
}))
const path = computed(() => pathData.value[0])
const labelX = computed(() => pathData.value[1])
const labelY = computed(() => pathData.value[2])
const label = computed(() => props.data?.label || props.data?.condition || '')
const edgeStyle = computed(() => ({
  stroke: props.selected ? 'var(--fc-accent)' : 'var(--fc-muted-2)',
  strokeWidth: props.selected ? '2.6' : '1.8',
  strokeDasharray: props.data?.condition ? '6 5' : undefined,
}))
</script>

<template>
  <BaseEdge :id="id" :path="path" :marker-end="markerEnd || 'url(#fc-arrow)'" :style="edgeStyle" />
  <EdgeLabelRenderer v-if="label">
    <div
      class="fc-edge-label"
      :style="{ transform: `translate(-50%, -50%) translate(${labelX}px, ${labelY}px)` }"
    >
      {{ label }}
    </div>
  </EdgeLabelRenderer>
</template>

<style scoped>
.fc-edge-label {
  position: absolute;
  z-index: 10;
  max-width: 190px;
  padding: 3px 8px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  border: 1px solid var(--fc-border);
  border-radius: 999px;
  background: var(--fc-surface);
  color: var(--fc-muted);
  font-size: 9.5px;
  box-shadow: var(--fc-shadow-sm);
  pointer-events: all;
}
</style>
