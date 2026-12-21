import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import Antd from 'ant-design-vue'
import StatusTag from './StatusTag.vue'
describe('StatusTag', () => { it('renders status text', () => { const wrapper = mount(StatusTag, { props: { status: 'running' }, global: { plugins: [Antd] } }); expect(wrapper.text()).toContain('running') }) })
