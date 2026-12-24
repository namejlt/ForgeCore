import { describe, expect, it } from 'vitest'
import {
  actionLabel,
  actorTypeLabel,
  artifactTypeLabel,
  decisionLabel,
  environmentTypeLabel,
  priorityLabel,
  repositoryRoleLabel,
  requirementTypeLabel,
  resourceTypeLabel,
  statusLabel,
} from './labels'

describe('display labels', () => {
  it('translates run events and resources into Chinese', () => {
    expect(actionLabel('artifact.created')).toBe('产物已创建')
    expect(actionLabel('requirement.analysis_completed')).toBe('需求分析已完成')
    expect(actionLabel('run.created')).toBe('运行已创建')
    expect(actionLabel('agent.execution.succeeded')).toBe('Agent 执行完成')
    expect(actionLabel('test.execution.recorded')).toBe('测试执行已记录')
    expect(actionLabel('quality.check.recorded')).toBe('质量检查已记录')
    expect(resourceTypeLabel('execution_attempt')).toBe('Agent 执行')
    expect(resourceTypeLabel('agent_definition')).toBe('Agent 定义')
    expect(resourceTypeLabel('quality_waiver')).toBe('质量豁免')
    expect(resourceTypeLabel('requirement_attachment')).toBe('需求附件')
    expect(actorTypeLabel('system')).toBe('系统')
  })

  it('uses context-aware status labels', () => {
    expect(statusLabel('queued', 'run')).toBe('排队中')
    expect(statusLabel('pending', 'node')).toBe('待执行')
    expect(statusLabel('pending', 'approval')).toBe('待审批')
    expect(statusLabel('pending', 'review')).toBe('待评审')
    expect(statusLabel('pending', 'requirement')).toBe('待处理')
    expect(statusLabel('changes_requested', 'review')).toBe('需修改')
    expect(statusLabel('deployed', 'delivery')).toBe('已部署')
    expect(statusLabel('active', 'repository')).toBe('可用')
  })

  it('maps decisions, artifact types, requirement metadata and fallback codes', () => {
    expect(decisionLabel('PASS')).toBe('通过')
    expect(decisionLabel('approve')).toBe('通过')
    expect(decisionLabel('changes_requested')).toBe('需修改')
    expect(artifactTypeLabel('requirement_prd')).toBe('需求 PRD')
    expect(requirementTypeLabel('tech_debt')).toBe('技术债')
    expect(priorityLabel('critical')).toBe('紧急')
    expect(environmentTypeLabel('staging')).toBe('预发布环境')
    expect(repositoryRoleLabel('shared')).toBe('共享仓库')
    expect(actionLabel('agent.execution.started')).toBe('Agent 开始执行')
  })
})
