import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import Antd from 'ant-design-vue'
import StatusTag from './StatusTag.vue'

describe('StatusTag', () => {
  it('renders Chinese status text for a run', () => {
    const wrapper = mount(StatusTag, {
      props: { status: 'running', context: 'run' },
      global: { plugins: [Antd] },
    })
    expect(wrapper.text()).toContain('运行中')
  })

  it('uses context-aware labels for approval pending', () => {
    const wrapper = mount(StatusTag, {
      props: { status: 'pending', context: 'approval' },
      global: { plugins: [Antd] },
    })
    expect(wrapper.text()).toContain('待审批')
  })
})
