export type StatusContext =
  | 'default'
  | 'run'
  | 'node'
  | 'approval'
  | 'quality'
  | 'delivery'
  | 'deployment'
  | 'review'
  | 'requirement'
  | 'project'
  | 'repository'
  | 'agent'
  | 'knowledge'
  | 'environment'

const BASE_STATUS_LABELS: Record<string, string> = {
  created: '已创建', queued: '排队中', running: '运行中', waiting_approval: '待确认', paused: '已暂停',
  blocked: '已阻塞', failed: '失败', completed: '已完成', cancelled: '已取消', terminated: '已终止',
  succeeded: '已完成', skipped: '已跳过', pending: '待处理', ready: '就绪', timeout: '已超时',
  passed: '已通过', warning: '警告', error: '异常', approved: '已批准', rejected: '已拒绝',
  changes_requested: '需修改', information_required: '待补充信息', escalated: '已升级', expired: '已过期',
  analyzing: '分析中', in_progress: '进行中', active: '可用', disabled: '已禁用', archived: '已归档',
  invalid: '异常', draft: '草稿', published: '已发布', deprecated: '已弃用', pr_open: '合并请求已创建',
  pipeline_running: '流水线运行中', pipeline_failed: '流水线失败', ready_for_acceptance: '待验收',
  release_pending: '待发布审批', accepted: '已验收', deployed: '已部署', rolled_back: '已回滚',
  requested: '已请求', processing: '处理中', indexed: '已索引', indexing: '索引中', online: '在线', offline: '离线',
}

const CONTEXT_STATUS_LABELS: Partial<Record<StatusContext, Record<string, string>>> = {
  run: {
    created: '已创建', queued: '排队中', running: '运行中', waiting_approval: '待确认', paused: '已暂停',
    blocked: '已阻塞', failed: '失败', completed: '已完成', cancelled: '已取消', terminated: '已终止',
  },
  node: {
    pending: '待执行', ready: '就绪', running: '运行中', waiting_approval: '待确认', succeeded: '已完成',
    failed: '失败', skipped: '已跳过', cancelled: '已取消', blocked: '已阻塞', timeout: '已超时',
  },
  approval: {
    pending: '待审批', approved: '已通过', rejected: '已拒绝', changes_requested: '需修改', cancelled: '已取消',
    information_required: '待补充信息', escalated: '已升级', expired: '已过期',
  },
  quality: {
    passed: '通过', failed: '未通过', warning: '警告', skipped: '已跳过', error: '异常',
    running: '检查中', completed: '已完成', pending: '待检查', blocked: '已阻断', pass: '通过', block: '阻断', warn: '警告',
  },
  delivery: {
    created: '已创建', pr_open: '合并请求已创建', pipeline_running: '流水线运行中', pipeline_failed: '流水线失败',
    ready_for_acceptance: '待验收', release_pending: '待发布审批', accepted: '已验收', deployed: '已部署',
    rolled_back: '已回滚', failed: '失败', cancelled: '已取消',
  },
  deployment: {
    requested: '已请求部署', running: '部署中', succeeded: '部署成功', failed: '部署失败', cancelled: '已取消',
    rolled_back: '已回滚',
  },
  review: {
    pending: '待评审', approved: '已通过', changes_requested: '需修改', rejected: '已拒绝', cancelled: '已取消',
  },
  requirement: {
    pending: '待处理', draft: '草稿', analyzing: '分析中', in_progress: '进行中', waiting_approval: '待确认',
    approved: '已批准', completed: '已完成', rejected: '已拒绝', cancelled: '已取消', terminated: '已终止',
  },
  project: { active: '进行中', paused: '已暂停', archived: '已归档', invalid: '异常', disabled: '已禁用' },
  repository: { active: '可用', paused: '已暂停', archived: '已归档', invalid: '异常', disabled: '已停用' },
  agent: { active: '可用', disabled: '已禁用', archived: '已归档', draft: '草稿', published: '已发布', deprecated: '已弃用' },
  knowledge: { pending: '待索引', processing: '索引中', indexed: '已索引', failed: '索引失败', expired: '已过期' },
  environment: { active: '可用', disabled: '已停用', invalid: '异常' },
}

const DECISION_LABELS: Record<string, string> = {
  pass: '通过', warn: '警告', block: '阻断', approve: '通过', approve_with_changes: '修改后通过',
  approved: '已通过', request_changes: '退回修改', changes_requested: '需修改', provide_information: '要求补充信息',
  escalate: '升级审批', reject: '拒绝', rejected: '已拒绝', cancel: '取消', cancelled: '已取消',
  accept: '验收通过', accepted: '已验收', deploy: '部署', rollback: '回滚',
}

const ACTION_LABELS: Record<string, string> = {
  'run.created': '运行已创建', 'run.started': '运行已开始', 'run.pause': '运行已暂停', 'run.resume': '运行已恢复',
  'run.cancel': '运行已取消', 'run.blocked': '运行已阻塞', 'run.completed': '运行已完成', 'run.failed': '运行失败',
  'run.reconciled': '运行状态已对账', 'run.waiting_approval': '运行等待确认',
  'artifact.created': '产物已创建',
  'requirements.analysis_queued': '需求分析已排队', 'requirement.analysis_queued': '需求分析已排队',
  'requirements.analysis_completed': '需求分析已完成', 'requirement.analysis_completed': '需求分析已完成',
  'requirement.created': '需求已创建', 'requirement.revised': '需求已修订', 'requirement.terminated': '需求已终止',
  'requirement.attachment.uploaded': '需求附件已上传', 'requirement.attachment.deleted': '需求附件已删除',
  'agent.created': 'Agent 已创建', 'agent.version.created': 'Agent 版本已创建',
  'agent.version.evaluated': 'Agent 版本已评估', 'agent.version.published': 'Agent 版本已发布',
  'agent.execution.started': 'Agent 开始执行', 'agent.execution.succeeded': 'Agent 执行完成', 'agent.execution.failed': 'Agent 执行失败',
  'agent.execution.timeout': 'Agent 执行超时', 'agent.execution.cancelled': 'Agent 执行已取消',
  'node.command.succeeded': '命令执行完成', 'node.command.failed': '命令执行失败', 'node.command.timeout': '命令执行超时',
  'approval.decided': '审批已处理', 'approval.information_provided': '审批补充信息已提交', 'approval.timeout_escalated': '审批超时已升级',
  'test.case.created': '测试用例已创建', 'test.execution.recorded': '测试执行已记录',
  'quality.check.recorded': '质量检查已记录', 'quality.check.waived': '质量检查已豁免', 'quality.rule.upserted': '质量规则已更新',
  'code_review.requested': '代码评审已发起', 'code_review.approved': '代码评审已通过',
  'code_review.changes_requested': '代码评审需修改', 'code_review.rejected': '代码评审已拒绝',
  'delivery.created': '交付已创建', 'delivery.pipeline_triggered': '交付流水线已触发', 'delivery.deploy_requested': '部署已提交',
  'delivery.release_approval': '发布审批已记录', 'delivery.accepted': '交付已验收', 'delivery.rolled_back': '交付已回滚',
  'deployment.completed': '部署已完成', 'environment.created': '部署环境已创建',
  'project.created': '项目已创建', 'project.updated': '项目已更新', 'project.member.upserted': '项目成员已更新',
  'repository.linked': '仓库已绑定', 'repository.unlinked': '仓库已解绑', 'repository.checked': '仓库已检查',
  'workflow.created': '流程已创建', 'workflow.version.created': '流程版本已创建', 'workflow.version.published': '流程版本已发布',
  'model.provider.created': '模型提供方已创建', 'model.config.created': '模型配置已创建',
  'tool.created': '工具已创建', 'tool.authorization_checked': '工具授权已检查',
  'credential.binding.created': '凭据绑定已创建', 'credential.binding.disabled': '凭据绑定已停用',
  'knowledge.document.expired': '知识文档已过期', 'development_task.retried': '开发任务已重试',
  'annotation.created': '批注已创建', 'audit.read': '审计日志已查看',
  'organization.updated': '组织信息已更新', 'department.created': '部门已创建', 'department.status_changed': '部门状态已更新',
  'role.created': '角色已创建', 'user.created': '用户已创建', 'user.updated': '用户已更新', 'user.status_changed': '用户状态已更新',
  'user.password_reset': '用户密码已重置', 'user.role_assigned': '用户角色已分配',
}

const RESOURCE_TYPE_LABELS: Record<string, string> = {
  agent_definition: 'Agent 定义', quality_waiver: '质量豁免', requirement_attachment: '需求附件',
  system: '系统', run: '运行', artifact: '产物', requirement: '需求', requirement_version: '需求版本',
  execution_attempt: 'Agent 执行', node_execution: '节点执行', approval: '审批', project: '项目', repository: '仓库',
  workflow: '工作流', workflow_version: '工作流版本', test_case: '测试用例', test_execution: '测试执行',
  quality_check: '质量检查', quality_rule: '质量规则', delivery: '交付', deployment: '部署',
  deployment_environment: '部署环境', environment: '环境', code_review: '代码评审', knowledge_document: '知识文档',
  knowledge_chunk: '知识分块', development_task: '开发任务', annotation: '批注', agent: 'Agent', agent_version: 'Agent 版本',
  model_provider: '模型提供方', model_config: '模型配置', tool_definition: '工具定义', credential_binding: '凭据绑定',
  organization: '组织', department: '部门', role: '角色', user: '用户',
}

const ACTOR_TYPE_LABELS: Record<string, string> = {
  user: '用户', system: '系统', agent: 'Agent', scheduler: '调度器', webhook: 'Webhook', integration: '集成',
}

const ARTIFACT_TYPE_LABELS: Record<string, string> = {
  requirement_prd: '需求 PRD', product_page_spec: '页面规格', prototype_html: 'HTML 原型', ui_design_system: 'UI 设计系统',
  ui_page_impl: 'UI 页面实现', architecture_md: '架构文档', database_schema_sql: '数据库迁移脚本',
  openapi_yaml: 'OpenAPI 文档', erd_mermaid: 'ER 图', development_tasks: '开发任务',
  test_report: '测试报告', delivery_report: '交付报告',
}

const REQUIREMENT_TYPE_LABELS: Record<string, string> = {
  product: '产品需求', feature: '功能需求', bug: '缺陷修复', tech_debt: '技术债', change: '变更需求',
}

const PRIORITY_LABELS: Record<string, string> = {
  critical: '紧急', high: '高', medium: '中', low: '低',
}

const ENVIRONMENT_TYPE_LABELS: Record<string, string> = {
  development: '开发环境', test: '测试环境', staging: '预发布环境', production: '生产环境',
}

const TOKEN_LABELS: Record<string, string> = {
  run: '运行', artifact: '产物', requirement: '需求', requirements: '需求', analysis: '分析', completed: '已完成',
  queued: '已排队', created: '已创建', updated: '已更新', deleted: '已删除', uploaded: '已上传', attached: '已附加',
  failed: '失败', succeeded: '成功', started: '已开始', paused: '已暂停', resumed: '已恢复', cancelled: '已取消',
  blocked: '已阻塞', recorded: '已记录', published: '已发布', linked: '已绑定', unlinked: '已解绑', checked: '已检查',
  expired: '已过期', requested: '已发起', triggered: '已触发', accepted: '已验收', deployed: '已部署',
  rolled_back: '已回滚', retried: '已重试', provided: '已提供', decided: '已处理', escalated: '已升级',
  enabled: '已启用', disabled: '已停用', assigned: '已分配', reset: '已重置', revised: '已修订',
  terminated: '已终止', waived: '已豁免', execution: '执行', node: '节点', command: '命令', test: '测试', quality: '质量',
  check: '检查', rule: '规则', approval: '审批', project: '项目', repository: '仓库', workflow: '流程', version: '版本',
  agent: 'Agent', environment: '环境', delivery: '交付', deployment: '部署', knowledge: '知识库', document: '文档',
  model: '模型', provider: '提供方', config: '配置', tool: '工具', authorization: '授权', credential: '凭据', binding: '绑定',
  user: '用户', role: '角色', department: '部门', organization: '组织', annotation: '批注', audit: '审计', read: '查看',
  information: '信息', timeout: '超时', attachment: '附件', task: '任务', development_task: '开发任务',
  code_review: '代码评审', test_execution: '测试执行', test_case: '测试用例', release: '发布', pipeline: '流水线',
  stage: '阶段', event: '事件', node_execution: '节点执行', execution_attempt: 'Agent 执行', status: '状态',
}

function normalize(value?: string | null) {
  return value == null ? '' : String(value).trim().toLowerCase()
}

function humanizeCode(value: string) {
  const parts = value.split(/[._-]+/).filter(Boolean)
  if (parts.length && parts.every((part) => TOKEN_LABELS[part])) {
    return parts.map((part) => TOKEN_LABELS[part]).join('')
  }
  return value
}

export function statusLabel(status?: string | null, context: StatusContext = 'default') {
  const value = normalize(status)
  if (!value) return '未知'
  return CONTEXT_STATUS_LABELS[context]?.[value] ?? BASE_STATUS_LABELS[value] ?? humanizeCode(value)
}

export function decisionLabel(decision?: string | null) {
  const value = normalize(decision)
  return value ? DECISION_LABELS[value] ?? humanizeCode(value) : ''
}

export function actionLabel(action?: string | null) {
  const value = normalize(action)
  if (!value) return '系统事件'
  return ACTION_LABELS[value] ?? humanizeCode(value)
}

export function resourceTypeLabel(resourceType?: string | null) {
  const value = normalize(resourceType)
  return value ? RESOURCE_TYPE_LABELS[value] ?? humanizeCode(value) : '系统'
}

export function actorTypeLabel(actorType?: string | null) {
  const value = normalize(actorType)
  return value ? ACTOR_TYPE_LABELS[value] ?? value : '系统'
}

export function artifactTypeLabel(artifactType?: string | null) {
  const value = normalize(artifactType)
  return value ? ARTIFACT_TYPE_LABELS[value] ?? value : '产物'
}

export function requirementTypeLabel(type?: string | null) {
  const value = normalize(type)
  return value ? REQUIREMENT_TYPE_LABELS[value] ?? value : '-'
}

export function priorityLabel(priority?: string | null) {
  const value = normalize(priority)
  return value ? PRIORITY_LABELS[value] ?? value : '-'
}

export function environmentTypeLabel(type?: string | null) {
  const value = normalize(type)
  return value ? ENVIRONMENT_TYPE_LABELS[value] ?? value : '-'
}

export function repositoryRoleLabel(role?: string | null) {
  const value = normalize(role)
  if (value === 'primary') return '主仓库'
  if (value === 'shared') return '共享仓库'
  return value || '主仓库'
}
