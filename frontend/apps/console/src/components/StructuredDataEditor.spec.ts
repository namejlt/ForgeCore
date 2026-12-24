import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import StructuredDataEditor from './StructuredDataEditor.vue'

const presets = [
  { key: 'framework', label: '前端框架', placeholder: 'Vue 3 / React' },
  { key: 'testFramework', label: '测试框架' },
]

describe('StructuredDataEditor', () => {
  it('renders preset fields and emits structured object updates', async () => {
    const wrapper = mount(StructuredDataEditor, { props: { modelValue: { framework: 'Vue 3' }, presets } })
    expect(wrapper.text()).toContain('前端框架')
    expect(wrapper.text()).toContain('测试框架')
    const inputs = wrapper.findAll('.sde-presets input.fc-input')
    expect((inputs[0].element as HTMLInputElement).value).toBe('Vue 3')
    await inputs[1].setValue('Vitest')
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual({ framework: 'Vue 3', testFramework: 'Vitest' })
  })

  it('refreshes preset fields when the artifact type changes', async () => {
    const wrapper = mount(StructuredDataEditor, { props: { modelValue: {}, presets } })
    await wrapper.setProps({ presets: [{ key: 'testCommand', label: '测试命令' }] })
    expect(wrapper.text()).toContain('测试命令')
    expect(wrapper.text()).not.toContain('前端框架')
  })

  it('adds custom typed fields without a raw JSON editor', async () => {
    const wrapper = mount(StructuredDataEditor, { props: { modelValue: {} } })
    await wrapper.find('.sde-add').trigger('click')
    const row = wrapper.find('.sde-custom-row')
    await row.find('.sde-key').setValue('enabled')
    await row.find('select.sde-type').setValue('boolean')
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual({ enabled: false })
    await row.find('.sde-custom-value select').setValue('true')
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual({ enabled: true })
    expect(wrapper.find('textarea').exists()).toBe(false)
  })

  it('edits nested arrays with friendly list items', async () => {
    const wrapper = mount(StructuredDataEditor, { props: { modelValue: ['api'], addLabel: '添加列表项' } })
    expect(wrapper.findAll('.sde-array-item')).toHaveLength(1)
    await wrapper.find('.sde-array-value input').setValue('web')
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual(['web'])
    await wrapper.find('.sde-add').trigger('click')
    expect(wrapper.emitted('update:modelValue')?.at(-1)?.[0]).toEqual(['web', ''])
  })

  it('edits nested objects recursively', async () => {
    const wrapper = mount(StructuredDataEditor, { props: { modelValue: { prdJson: { summary: 'v1', tags: ['web'] } } } })
    expect(wrapper.find('.sde-nested').exists()).toBe(true)
    expect((wrapper.find('.sde-key').element as HTMLInputElement).value).toBe('prdJson')
    expect(wrapper.findAll('.sde-nested .sde-custom-row')).toHaveLength(2)
    const summary = wrapper.find('.sde-nested input.fc-input')
    expect((summary.element as HTMLInputElement).value).toBe('summary')
    expect(wrapper.text()).toContain('添加列表项')
  })
})
