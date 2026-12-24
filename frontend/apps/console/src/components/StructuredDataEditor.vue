<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import AppIcon from './AppIcon.vue'
import { STRUCTURED_FIELD_TYPE_OPTIONS, isPlainRecord, type StructuredFieldOption, type StructuredFieldPreset, type StructuredFieldType } from '../utils/structured'

defineOptions({ name: 'StructuredDataEditor' })

interface ObjectRow {
  id: number
  key: string
  fixed: boolean
  label: string
  type: StructuredFieldType
  value: unknown
  placeholder?: string
  hint?: string
  options?: readonly StructuredFieldOption[]
  wide?: boolean
}

interface ArrayRow {
  id: number
  type: StructuredFieldType
  value: unknown
}

const props = withDefaults(defineProps<{
  modelValue?: any
  presets?: readonly StructuredFieldPreset[]
  addLabel?: string
  emptyText?: string
  compact?: boolean
}>(), {
  modelValue: () => ({}),
  presets: () => [],
  addLabel: '添加自定义参数',
  emptyText: '暂无配置项',
  compact: false,
})

const emit = defineEmits<{ 'update:modelValue': [value: any] }>()

let nextId = 1
let skipNextSync = false
const objectRows = ref<ObjectRow[]>([])
const arrayRows = ref<ArrayRow[]>([])
const isArrayRoot = computed(() => Array.isArray(props.modelValue))
const presetSignature = computed(() => JSON.stringify(props.presets.map((preset) => [preset.key, preset.label, preset.type, preset.wide, preset.options?.map((option) => [option.label, option.value])])))
const presetRows = computed(() => objectRows.value.filter((row) => row.fixed))
const customRows = computed(() => objectRows.value.filter((row) => !row.fixed))
const duplicateKeys = computed(() => {
  const counts = new Map<string, number>()
  for (const row of objectRows.value) {
    const key = row.key.trim()
    if (key) counts.set(key, (counts.get(key) ?? 0) + 1)
  }
  return new Set(Array.from(counts.entries()).filter(([, count]) => count > 1).map(([key]) => key))
})

function cloneValue<T>(value: T): T {
  if (value === undefined || value === null) return value
  try { return JSON.parse(JSON.stringify(value)) as T } catch { return value }
}

function serialize(value: unknown) {
  if (Array.isArray(value)) return JSON.stringify(value)
  return isPlainRecord(value) ? JSON.stringify(value) : '{}'
}

function inferType(value: unknown): StructuredFieldType {
  if (value === null) return 'null'
  if (Array.isArray(value)) return 'array'
  if (typeof value === 'number') return 'number'
  if (typeof value === 'boolean') return 'boolean'
  if (isPlainRecord(value)) return 'object'
  return 'text'
}

function emptyControlValue(type: StructuredFieldType) {
  switch (type) {
    case 'number': return ''
    case 'boolean': return false
    case 'object': return {}
    case 'array': return []
    case 'null': return null
    default: return ''
  }
}

function createPresetRow(preset: StructuredFieldPreset, source: Record<string, unknown>): ObjectRow {
  const hasValue = Object.prototype.hasOwnProperty.call(source, preset.key)
  const raw = hasValue ? source[preset.key] : undefined
  const type = preset.type ?? (raw == null ? 'text' : inferType(raw))
  return {
    id: nextId++,
    key: preset.key,
    fixed: true,
    label: preset.label,
    type,
    value: hasValue ? cloneValue(raw) : type === 'object' ? {} : type === 'array' ? [] : undefined,
    placeholder: preset.placeholder,
    hint: preset.hint,
    options: preset.options,
    wide: preset.wide,
  }
}

function createCustomRow(key: string, raw: unknown): ObjectRow {
  return { id: nextId++, key, fixed: false, label: key, type: inferType(raw), value: cloneValue(raw) }
}

function syncFromModel(value: unknown) {
  if (Array.isArray(value)) {
    arrayRows.value = value.map((item) => ({ id: nextId++, type: inferType(item), value: cloneValue(item) }))
    objectRows.value = []
  } else {
    const source = isPlainRecord(value) ? value : {}
    const presetKeys = new Set(props.presets.map((preset) => preset.key))
    objectRows.value = [
      ...props.presets.map((preset) => createPresetRow(preset, source)),
      ...Object.entries(source).filter(([key]) => !presetKeys.has(key)).map(([key, item]) => createCustomRow(key, item)),
    ]
    arrayRows.value = []
  }
}

watch(() => props.modelValue, (value) => {
  if (skipNextSync) {
    skipNextSync = false
    return
  }
  syncFromModel(value)
}, { deep: true, immediate: true })

watch(presetSignature, () => {
  skipNextSync = false
  syncFromModel(props.modelValue)
})

function shouldEmitPreset(row: ObjectRow) {
  if (row.value === undefined || row.value === null) return false
  if (row.type === 'text' || row.type === 'textarea') return String(row.value).trim().length > 0
  if (row.type === 'number') return row.value !== '' && Number.isFinite(Number(row.value))
  if (row.type === 'object') return isPlainRecord(row.value) && Object.keys(row.value).length > 0
  if (row.type === 'array') return Array.isArray(row.value) && row.value.length > 0
  return true
}

function emitCurrent() {
  if (Array.isArray(props.modelValue)) {
    const value = arrayRows.value.map((row) => cloneValue(row.value))
    skipNextSync = true
    emit('update:modelValue', value)
    return
  }
  const value: Record<string, unknown> = {}
  for (const row of objectRows.value) {
    const key = row.key.trim()
    if (!key) continue
    if (row.fixed && !shouldEmitPreset(row)) continue
    value[key] = cloneValue(row.value)
  }
  skipNextSync = true
  emit('update:modelValue', value)
}

function asText(value: unknown) { return value === null || value === undefined ? '' : String(value) }
function asBooleanValue(value: unknown) { return value === true ? 'true' : value === false ? 'false' : '' }
function asSelectValue(value: unknown) { return value === null || value === undefined ? '' : String(value) }

function onKeyInput(row: ObjectRow, event: Event) {
  row.key = (event.target as HTMLInputElement).value
  emitCurrent()
}

function onTextInput(row: ObjectRow | ArrayRow, event: Event) {
  row.value = (event.target as HTMLInputElement | HTMLTextAreaElement).value
  emitCurrent()
}

function onNumberInput(row: ObjectRow | ArrayRow, event: Event) {
  const raw = (event.target as HTMLInputElement).value
  row.value = raw === '' ? ('fixed' in row ? undefined : null) : Number(raw)
  emitCurrent()
}

function onBooleanChange(row: ObjectRow | ArrayRow, event: Event) {
  const raw = (event.target as HTMLSelectElement).value
  row.value = raw === '' ? ('fixed' in row ? undefined : false) : raw === 'true'
  emitCurrent()
}

function onOptionChange(row: ObjectRow, event: Event) {
  const raw = (event.target as HTMLSelectElement).value
  row.value = raw === '' ? undefined : raw
  emitCurrent()
}

function onTypeChange(row: ObjectRow | ArrayRow, event: Event) {
  row.type = (event.target as HTMLSelectElement).value as StructuredFieldType
  row.value = emptyControlValue(row.type)
  emitCurrent()
}

function onNestedUpdate(row: ObjectRow | ArrayRow, value: unknown) {
  row.value = cloneValue(value)
  emitCurrent()
}

function addCustomRow() {
  objectRows.value.push({ id: nextId++, key: '', fixed: false, label: '', type: 'text', value: '' })
}

function removeRow(row: ObjectRow) {
  objectRows.value = objectRows.value.filter((item) => item.id !== row.id)
  emitCurrent()
}

function addArrayItem() {
  arrayRows.value.push({ id: nextId++, type: 'text', value: '' })
  emitCurrent()
}

function removeArrayItem(row: ArrayRow) {
  arrayRows.value = arrayRows.value.filter((item) => item.id !== row.id)
  emitCurrent()
}
</script>

<template>
  <div class="sde-root" :class="{ compact }">
    <template v-if="isArrayRoot">
      <div v-if="arrayRows.length" class="sde-array">
        <div v-for="(item, index) in arrayRows" :key="item.id" class="sde-array-item">
          <div class="sde-array-head">
            <span class="sde-array-index">#{{ index + 1 }}</span>
            <select class="fc-select sde-type" :value="item.type" aria-label="列表项类型" @change="onTypeChange(item, $event)">
              <option v-for="option in STRUCTURED_FIELD_TYPE_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
            </select>
            <button class="sde-remove" type="button" title="删除列表项" @click="removeArrayItem(item)"><AppIcon name="trash" :size="14" /></button>
          </div>
          <div class="sde-array-value">
            <div v-if="item.type === 'object' || item.type === 'array'" class="sde-nested"><StructuredDataEditor :model-value="item.value" add-label="添加列表项" compact @update:model-value="onNestedUpdate(item, $event)" /></div>
            <select v-else-if="item.type === 'boolean'" class="fc-select" :value="asBooleanValue(item.value)" @change="onBooleanChange(item, $event)">
              <option value="true">是</option><option value="false">否</option>
            </select>
            <textarea v-else-if="item.type === 'textarea'" class="fc-textarea" rows="2" :value="asText(item.value)" @input="onTextInput(item, $event)" />
            <input v-else-if="item.type === 'number'" class="fc-input" type="number" :value="asText(item.value)" @input="onNumberInput(item, $event)" />
            <div v-else-if="item.type === 'null'" class="sde-null">空值（null）</div>
            <input v-else class="fc-input" :value="asText(item.value)" placeholder="请输入列表项" @input="onTextInput(item, $event)" />
          </div>
        </div>
      </div>
      <div v-else class="sde-empty">{{ emptyText }}</div>
      <button class="sde-add" type="button" @click="addArrayItem"><AppIcon name="plus" :size="14" />{{ addLabel }}</button>
    </template>

    <template v-else>
      <div v-if="presetRows.length" class="sde-presets">
        <div v-for="row in presetRows" :key="row.id" class="sde-field" :class="{ wide: row.wide || row.type === 'object' || row.type === 'array' }">
          <label class="sde-label">{{ row.label }}</label>
          <div class="sde-value">
            <div v-if="row.type === 'object' || row.type === 'array'" class="sde-nested"><StructuredDataEditor :model-value="row.value" :add-label="row.type === 'array' ? '添加列表项' : '添加字段'" compact @update:model-value="onNestedUpdate(row, $event)" /></div>
            <select v-else-if="row.type === 'boolean'" class="fc-select" :value="asBooleanValue(row.value)" @change="onBooleanChange(row, $event)">
              <option value="">未设置</option><option value="true">是</option><option value="false">否</option>
            </select>
            <select v-else-if="row.options?.length" class="fc-select" :value="asSelectValue(row.value)" @change="onOptionChange(row, $event)">
              <option value="">未设置</option>
              <option v-for="option in row.options" :key="option.value" :value="option.value">{{ option.label }}</option>
              <option v-if="row.value !== undefined && row.value !== null && !row.options?.some((option) => option.value === String(row.value))" :value="String(row.value)">{{ row.value }}</option>
            </select>
            <textarea v-else-if="row.type === 'textarea'" class="fc-textarea" rows="3" :value="asText(row.value)" :placeholder="row.placeholder" @input="onTextInput(row, $event)" />
            <input v-else-if="row.type === 'number'" class="fc-input" type="number" :value="asText(row.value)" :placeholder="row.placeholder" @input="onNumberInput(row, $event)" />
            <div v-else-if="row.type === 'null'" class="sde-null">空值（null）</div>
            <input v-else class="fc-input" :value="asText(row.value)" :placeholder="row.placeholder" @input="onTextInput(row, $event)" />
          </div>
          <small v-if="row.hint" class="sde-hint">{{ row.hint }}</small>
        </div>
      </div>

      <div v-if="presetRows.length" class="sde-custom-title"><span>其他自定义参数</span><small>常用字段之外的可选配置</small></div>
      <div v-if="customRows.length" class="sde-custom-list">
        <div v-for="row in customRows" :key="row.id" class="sde-custom-row" :class="{ 'is-complex': row.type === 'object' || row.type === 'array', 'is-duplicate': duplicateKeys.has(row.key.trim()) }">
          <input class="fc-input sde-key" :value="row.key" placeholder="参数名" aria-label="参数名" @input="onKeyInput(row, $event)" />
          <select class="fc-select sde-type" :value="row.type" aria-label="参数类型" @change="onTypeChange(row, $event)">
            <option v-for="option in STRUCTURED_FIELD_TYPE_OPTIONS" :key="option.value" :value="option.value">{{ option.label }}</option>
          </select>
          <div class="sde-custom-value">
            <div v-if="row.type === 'object' || row.type === 'array'" class="sde-nested"><StructuredDataEditor :model-value="row.value" :add-label="row.type === 'array' ? '添加列表项' : '添加字段'" compact @update:model-value="onNestedUpdate(row, $event)" /></div>
            <select v-else-if="row.type === 'boolean'" class="fc-select" :value="asBooleanValue(row.value)" @change="onBooleanChange(row, $event)">
              <option value="true">是</option><option value="false">否</option>
            </select>
            <textarea v-else-if="row.type === 'textarea'" class="fc-textarea" rows="2" :value="asText(row.value)" placeholder="参数值" @input="onTextInput(row, $event)" />
            <input v-else-if="row.type === 'number'" class="fc-input" type="number" :value="asText(row.value)" placeholder="数字" @input="onNumberInput(row, $event)" />
            <div v-else-if="row.type === 'null'" class="sde-null">空值（null）</div>
            <input v-else class="fc-input" :value="asText(row.value)" placeholder="参数值" @input="onTextInput(row, $event)" />
          </div>
          <button class="sde-remove" type="button" title="删除配置项" @click="removeRow(row)"><AppIcon name="trash" :size="14" /></button>
        </div>
        <div v-if="duplicateKeys.size" class="sde-warning">存在重复参数名：{{ Array.from(duplicateKeys).join('、') }}，保存时后者会覆盖前者。</div>
      </div>
      <div v-if="!presetRows.length && !customRows.length" class="sde-empty">{{ emptyText }}</div>
      <button class="sde-add" type="button" @click="addCustomRow"><AppIcon name="plus" :size="14" />{{ addLabel }}</button>
    </template>
  </div>
</template>

<style scoped>
.sde-root { display: grid; gap: 12px; }
.sde-presets { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.sde-field { min-width: 0; display: flex; flex-direction: column; gap: 5px; }
.sde-field.wide { grid-column: 1 / -1; }
.sde-label { color: var(--fc-text-2); font-size: 11px; font-weight: 600; }
.sde-value, .sde-custom-value, .sde-array-value { min-width: 0; }
.sde-value .fc-input, .sde-value .fc-select, .sde-value .fc-textarea,
.sde-custom-value .fc-input, .sde-custom-value .fc-select, .sde-custom-value .fc-textarea,
.sde-array-value .fc-input, .sde-array-value .fc-select, .sde-array-value .fc-textarea { width: 100%; }
.sde-hint { color: var(--fc-muted); font-size: 9.5px; line-height: 1.5; }
.sde-custom-title { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; padding-top: 4px; border-top: 1px solid var(--fc-border); color: var(--fc-text-2); font-size: 11px; font-weight: 600; }
.sde-custom-title small { color: var(--fc-muted); font-size: 9.5px; font-weight: 400; }
.sde-custom-list { display: grid; gap: 8px; }
.sde-custom-row { display: grid; grid-template-columns: minmax(110px, .8fr) 108px minmax(130px, 1.2fr) 30px; gap: 7px; align-items: start; }
.sde-custom-row.is-duplicate .sde-key { border-color: var(--fc-warning); box-shadow: 0 0 0 3px color-mix(in srgb, var(--fc-warning) 12%, transparent); }
.sde-custom-row.is-complex .sde-custom-value { grid-column: 1 / -1; grid-row: 2; }
.sde-key { grid-column: 1; grid-row: 1; min-width: 0; }
.sde-type { grid-column: 2; grid-row: 1; min-width: 0; }
.sde-custom-value { grid-column: 3; grid-row: 1; min-width: 0; }
.sde-remove { grid-column: 4; grid-row: 1; width: 30px; height: 32px; display: grid; place-items: center; border: 1px solid var(--fc-border); border-radius: 8px; background: var(--fc-surface); color: var(--fc-muted); cursor: pointer; }
.sde-remove:hover { border-color: color-mix(in srgb, var(--fc-error) 36%, var(--fc-border)); color: var(--fc-error); background: color-mix(in srgb, var(--fc-error) 7%, var(--fc-surface)); }
.sde-add { width: fit-content; display: inline-flex; align-items: center; gap: 6px; padding: 6px 9px; border: 1px dashed var(--fc-border-strong); border-radius: 8px; background: var(--fc-surface-2); color: var(--fc-accent); font-size: 11px; cursor: pointer; }
.sde-add:hover { border-color: var(--fc-accent); background: var(--fc-accent-soft); }
.sde-empty { padding: 11px; border: 1px dashed var(--fc-border); border-radius: 9px; color: var(--fc-muted); font-size: 11px; text-align: center; background: var(--fc-surface-2); }
.sde-nested { padding: 10px; border: 1px solid var(--fc-border); border-radius: 10px; background: color-mix(in srgb, var(--fc-surface-2) 78%, transparent); }
.sde-null { min-height: 32px; display: flex; align-items: center; padding: 0 10px; border: 1px dashed var(--fc-border); border-radius: 8px; color: var(--fc-muted); font: 11px var(--fc-mono); background: var(--fc-surface-2); }
.sde-array { display: grid; gap: 8px; }
.sde-array-item { padding: 9px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface-2); }
.sde-array-head { display: flex; align-items: center; gap: 7px; margin-bottom: 7px; }
.sde-array-index { color: var(--fc-muted); font: 10px var(--fc-mono); }
.sde-array-head .sde-type { width: 108px; }
.sde-array-head .sde-remove { margin-left: auto; }
.sde-array-value .sde-nested { padding: 8px; background: var(--fc-surface); }
.sde-warning { padding: 8px 9px; border-radius: 8px; background: color-mix(in srgb, var(--fc-warning) 10%, transparent); color: var(--fc-warning); font-size: 10px; line-height: 1.5; }
.sde-root.compact .sde-presets { grid-template-columns: 1fr; }
@media (max-width: 720px) {
  .sde-presets { grid-template-columns: 1fr; }
  .sde-custom-row { grid-template-columns: minmax(0, 1fr) 96px 30px; }
  .sde-custom-value { grid-column: 1 / -1; grid-row: 2; }
  .sde-remove { grid-column: 3; grid-row: 1; }
  .sde-field.wide { grid-column: auto; }
}
</style>
