export type StructuredFieldType = 'text' | 'textarea' | 'number' | 'boolean' | 'object' | 'array' | 'null'

export interface StructuredFieldOption {
  label: string
  value: string
}

export interface StructuredFieldPreset {
  key: string
  label: string
  type?: Exclude<StructuredFieldType, 'null'>
  placeholder?: string
  hint?: string
  options?: readonly StructuredFieldOption[]
  wide?: boolean
}

export const STRUCTURED_FIELD_TYPE_OPTIONS: ReadonlyArray<{ value: StructuredFieldType; label: string }> = [
  { value: 'text', label: '文本' },
  { value: 'number', label: '数字' },
  { value: 'boolean', label: '开关' },
  { value: 'array', label: '列表' },
  { value: 'object', label: '对象' },
  { value: 'null', label: '空值' },
]

export function isPlainRecord(value: unknown): value is Record<string, unknown> {
  return value !== null && typeof value === 'object' && !Array.isArray(value)
}
