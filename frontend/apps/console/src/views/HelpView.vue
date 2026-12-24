<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import AppIcon from '../components/AppIcon.vue'
import { actionLabel, artifactTypeLabel, decisionLabel, statusLabel } from '../utils/labels'

interface HelpSection { id: string; label: string; icon: string }
interface HelpLink { to: string; label: string; description: string; icon: string }
interface HelpStep { no: string; title: string; description: string; to: string; action: string }
interface ConceptItem { icon: string; title: string; tag: string; description: string }
interface EventExample { key: string; label: string; action: string; resource: string; detail: string }
interface StatusExample { context: string; code: string; label: string }
interface FaqItem { id: string; category: string; question: string; answer: string; tips?: string[]; to?: string; linkLabel?: string }

const activeSection = ref('quick-start')
const faqQuery = ref('')
const openFaq = ref('faq-run-blocked')

const sections: HelpSection[] = [
  { id: 'quick-start', label: '快速开始', icon: 'play' },
  { id: 'concepts', label: '核心概念', icon: 'layers' },
  { id: 'flow', label: '典型流程', icon: 'workflow' },
  { id: 'status', label: '状态与事件', icon: 'terminal' },
  { id: 'faq', label: '常见问题', icon: 'help' },
  { id: 'shortcuts', label: '操作约定', icon: 'clock' },
]

const quickLinks: HelpLink[] = [
  { to: '/projects', label: '项目与本地 Git', description: '新建项目、绑定本地仓库或 GitLab', icon: 'folder' },
  { to: '/dashboard', label: '对话工作台', description: '选择 Agent CLI、模型并创建任务', icon: 'chat' },
  { to: '/workflows', label: '流程编排', description: '用画布编排节点并发布流程版本', icon: 'workflow' },
  { to: '/approvals', label: '待我确认', description: '查看流程详情、产物并处理人工审批', icon: 'approval' },
  { to: '/runs', label: '运行记录', description: '查看节点输出、事件、产物和 Git 结果', icon: 'run' },
  { to: '/delivery', label: '交付发布', description: '创建交付、部署环境、验收与回滚', icon: 'delivery' },
]

const steps: HelpStep[] = [
  {
    no: '01',
    title: '建立项目和本地 Git 工作区',
    description: '进入“项目与本地 Git”，新建项目并绑定本地目录。支持新建目录初始化 Git，也支持绑定已有仓库。绑定后在仓库列表确认“本地 Git”标识。',
    to: '/projects',
    action: '打开项目与本地 Git',
  },
  {
    no: '02',
    title: '确认 Agent CLI 与模型',
    description: '进入“Agent 与 CLI”，确认 Codex CLI 或 DeepSeek Harness 的状态为可用，并配置对应模型。模型下拉会自动读取各 CLI 的能力目录。',
    to: '/agents',
    action: '检查 Agent 与 CLI',
  },
  {
    no: '03',
    title: '在对话工作台描述真实需求',
    description: '选择项目、Agent CLI、模型和已发布流程，描述目标和验收标准。需要真实修改代码时，选择“项目与仓库”中的本地 Git 仓库。',
    to: '/dashboard',
    action: '打开对话工作台',
  },
  {
    no: '04',
    title: '从对话创建任务',
    description: '对话产生上下文后，点击“从对话创建任务”生成需求与版本。需求和任务会关联到当前项目，后续运行可自动带入完整上下文。',
    to: '/requirements',
    action: '查看需求与任务',
  },
  {
    no: '05',
    title: '发起运行并观察真实执行',
    description: '在工作台或“运行记录”中发起运行。运行会调用真实 Agent CLI，执行节点、记录命令与测试输出，并在满足条件时提交本地 Git。',
    to: '/runs',
    action: '查看运行记录',
  },
  {
    no: '06',
    title: '处理审批并完成交付',
    description: '运行到人工门禁时进入“待我确认”。查看流程进度、上游输出和待审产物后再做决定；通过后在“交付发布”完成验收、部署或回滚。',
    to: '/approvals',
    action: '处理待确认事项',
  },
]

const concepts: ConceptItem[] = [
  { icon: 'folder', title: '项目与本地 Git', tag: '工作边界', description: '项目保存技术栈、开发规范、构建配置和仓库绑定。本地 Git 仓库是 Agent 真实修改文件、执行命令和生成并提交的工作区。' },
  { icon: 'chat', title: '对话工作台', tag: '入口', description: '用于与真实 Agent CLI 交互。选择 CLI 后，模型列表按该 CLI 动态提供；切换 CLI 会清空不兼容模型，未选择模型时使用 CLI 默认模型。' },
  { icon: 'requirement', title: '需求与任务', tag: '输入', description: '需求包含标题、类型、优先级、描述、验收标准和附件。对话创建的任务会保留上下文，便于运行和审批引用。' },
  { icon: 'workflow', title: '流程编排', tag: '编排', description: '使用 LoopForge 风格画布编排 Agent、人工确认、质量门禁、测试、构建和 Git 节点。只有“已发布”的流程版本才能用于运行。' },
  { icon: 'run', title: '运行记录', tag: '证据链', description: '一次运行包含节点执行、状态投影、事件、产物、Token/成本及本地 Git 提交信息。节点和事件的中文标签会保留原始接口值用于排查。' },
  { icon: 'approval', title: '待我确认', tag: '人工门禁', description: '审批页会同时展示流程详情、上游节点输出、需求内容和待审产物。只有看到完整上下文后再通过、退回修改、升级或补充信息。' },
  { icon: 'delivery', title: '交付发布', tag: '收口', description: '交付记录关联运行和仓库，支持环境管理、部署提交、验收、发布审批与回滚，最终与本地 Git 提交结果形成闭环。' },
  { icon: 'artifact', title: '产物中心', tag: '可追溯', description: 'PRD、页面规格、原型、架构文档、测试报告和交付报告按版本保存。上传元数据使用结构化表单填写，不再要求手写 JSON。' },
]

const eventExamples = computed<EventExample[]>(() => [
  { key: 'run', label: actionLabel('run.created'), action: 'run.created', resource: '运行', detail: '运行创建完成并进入排队，等待调度执行。' },
  { key: 'artifact', label: actionLabel('artifact.created'), action: 'artifact.created', resource: artifactTypeLabel('requirement_prd'), detail: 'Agent 生成结构化产物，并记录产物版本与归属节点。' },
  { key: 'analysis', label: actionLabel('requirement.analysis_completed'), action: 'requirement.analysis_completed', resource: '需求', detail: '需求分析节点完成，结果可以继续用于任务拆解或执行。' },
  { key: 'agent', label: actionLabel('agent.execution.succeeded'), action: 'agent.execution.succeeded', resource: 'Agent 执行', detail: '真实 Agent CLI 执行成功，输出、用量和 Git 信息写入运行证据。' },
  { key: 'test', label: actionLabel('test.execution.recorded'), action: 'test.execution.recorded', resource: '测试执行', detail: '测试命令和结果被记录，供质量门禁和人工确认判断。' },
  { key: 'approval', label: actionLabel('approval.decided'), action: 'approval.decided', resource: decisionLabel('approve'), detail: '人工审批动作已写入审批历史和运行事件链。' },
])

const statusExamples = computed<StatusExample[]>(() => [
  { context: '运行', code: 'queued', label: statusLabel('queued', 'run') },
  { context: '节点', code: 'pending', label: statusLabel('pending', 'node') },
  { context: '节点', code: 'succeeded', label: statusLabel('succeeded', 'node') },
  { context: '审批', code: 'pending', label: statusLabel('pending', 'approval') },
  { context: '质量检查', code: 'passed', label: statusLabel('passed', 'quality') },
  { context: '代码评审', code: 'changes_requested', label: statusLabel('changes_requested', 'review') },
  { context: '交付', code: 'deployed', label: statusLabel('deployed', 'delivery') },
])

const faqs: FaqItem[] = [
  {
    id: 'faq-cli',
    category: 'Agent CLI',
    question: '为什么 Agent CLI 显示不可用或没有版本？',
    answer: 'ForgeCore 会在启动时探测本机 CLI。若状态不可用，先确认对应命令行已安装且当前用户可直接执行，再打开“Agent 与 CLI”刷新能力状态。',
    tips: ['Codex CLI 需要本机可执行文件和有效凭据。', 'DeepSeek Harness 需要在模型提供方配置中填写 dsh 相关模型和凭据。', '切换 CLI 后，工作台会清空旧 CLI 的模型，避免把不兼容模型发送给当前执行器。'],
    to: '/agents',
    linkLabel: '检查 Agent 与 CLI',
  },
  {
    id: 'faq-models',
    category: '模型',
    question: '模型下拉为什么为空，或者切换 CLI 后当前模型被清空？',
    answer: '模型选项按 CLI 动态提供：Codex CLI 读取本机模型目录和配置，DeepSeek Harness 读取已配置的模型。切换 CLI 时清空旧选择是预期行为，未选择具体模型时会使用“CLI 默认模型”。',
    tips: ['如果 Codex 下拉只有默认项，检查 Codex 配置中的 model_catalog_json 和模型目录文件。', '如果 DSH 没有选项，检查模型提供方是否启用、模型配置是否关联到 dsh。', '需要固定模型时，在下拉框中选择具体模型；只需 CLI 自行选择时保留默认项。'],
    to: '/agents',
    linkLabel: '查看模型配置',
  },
  {
    id: 'faq-run-blocked',
    category: '审批与运行',
    question: '审批已经通过，为什么运行记录还显示阻塞或待确认？',
    answer: '先区分“审批状态”和“运行状态”。审批通过后，运行还需要推进到下一个节点；如果节点失败、超时或状态投影未更新，页面会继续显示阻塞。请打开对应运行，查看节点状态和事件链，再点击“对账”刷新投影。',
    tips: ['确认审批列表中该事项已消失，且审批事件显示“审批已处理”。', '在运行详情检查当前节点是否仍为“待确认”“已阻塞”或“失败”。', '若只是状态不一致，点击“对账”；若节点失败，修复后使用继续或重新运行。'],
    to: '/runs',
    linkLabel: '查看运行记录',
  },
  {
    id: 'faq-completed-nodes',
    category: '运行投影',
    question: '运行显示已完成，但还有节点没有做完，这是什么情况？',
    answer: '运行和节点是独立记录的状态投影。ForgeCore 会在检测到“已完成运行仍有未终态节点”时显示投影不一致提示，不会静默把未完成节点当作成功。',
    tips: ['打开运行详情，查看未完成节点的状态和错误信息。', '点击“对账”让后端重新汇总节点状态。', '如果节点确实失败，请查看执行输出和命令记录，再决定继续重试或重新发起运行。'],
    to: '/runs',
    linkLabel: '定位未完成节点',
  },
  {
    id: 'faq-git',
    category: '本地 Git',
    question: '为什么运行完成了，但本地 Git 没有提交或推送？',
    answer: '真实提交需要流程里包含 Git 节点，并且运行绑定了本地仓库。运行详情会显示节点输出和 commitSha；推送还取决于仓库是否配置了远端和流程是否允许推送。',
    tips: ['在“项目与本地 Git”确认仓库已绑定且本地路径存在。', '在运行详情的 Git 节点查看提交编号和“已提交/已推送”提示。', '检查流程版本是否已发布并包含 Git 操作节点。'],
    to: '/projects',
    linkLabel: '检查本地 Git 仓库',
  },
  {
    id: 'faq-json',
    category: '配置',
    question: '为什么项目、Agent、流程和产物不再让我手写 JSON？',
    answer: '这些配置现在统一使用结构化表单。技术栈、开发规范、构建命令、节点配置和产物元数据都以字段、列表、开关、下拉和嵌套对象的方式编辑，提交时仍由接口保存为 JSON。',
    tips: ['点击“添加”创建字段，按提示填写键名和值。', '复杂字段可以切换字段类型或展开对象、列表。', '表单只改变编辑体验，不会改变已有接口数据结构。'],
    to: '/projects',
    linkLabel: '查看项目配置',
  },
  {
    id: 'faq-artifact',
    category: '产物',
    question: '上传产物时为什么提示元数据校验失败？',
    answer: '不同类型的产物有不同必填字段。上传弹窗会按类型展示对应字段和提示，例如 PRD 需要 Markdown 或结构化内容，原型需要入口文件，架构文档需要模块列表。',
    tips: ['先在类型下拉中选择正确产物类型。', '按字段提示补齐必填项，再上传文件。', '上传成功后可在产物中心核对版本、摘要和产物类型。'],
    to: '/artifacts',
    linkLabel: '打开产物中心',
  },
  {
    id: 'faq-approval-dot',
    category: '待我确认',
    question: '“待我确认”红点为什么还在，或者审批通过后多久消失？',
    answer: '红点数量来自待确认审批列表，页面每 15 秒会重新获取一次。审批完成后列表为空时，数量会同步变为 0；如果页面刚好处于旧状态，可点击“待我确认”页面的刷新按钮。',
    tips: ['处理成功后确认当前事项已从待确认队列移除。', '如仍有其他待办，红点会保留对应数量。', '遇到网络短暂波动时，等待下一次刷新或手动刷新即可。'],
    to: '/approvals',
    linkLabel: '打开待我确认',
  },
  {
    id: 'faq-no-agent-run',
    category: '运行',
    question: '为什么点击运行后没有看到 Agent 真正执行？',
    answer: '运行至少需要可用 CLI、已发布流程版本和可用的项目仓库。若前置条件不满足，运行会保持排队或失败，并在运行事件与节点错误中给出原因。',
    tips: ['在“Agent 与 CLI”确认 CLI 可用且凭据已配置。', '在“流程编排”确认版本状态为“已发布”。', '在“对话工作台”或“运行记录”选择本地仓库后发起运行，并观察运行事件中的真实 CLI 记录。'],
    to: '/dashboard',
    linkLabel: '返回对话工作台',
  },
  {
    id: 'faq-real-flow',
    category: '快速开始',
    question: '如何从零跑通一个真实需求，而不是只做演示？',
    answer: '按“项目 → CLI/模型 → 对话 → 任务 → 流程 → 运行 → 审批 → 本地 Git/交付”的顺序操作。每一步都会留下可回看的真实记录，最后在运行记录和项目仓库中核验提交结果。',
    tips: ['准备真实本地目录，避免只使用示例数据。', '描述具体验收标准，并要求 Agent 执行测试和构建。', '运行完成后检查节点输出、产物版本、Git 提交和审批记录。'],
    to: '/dashboard',
    linkLabel: '开始第一步',
  },
]

const filteredFaqs = computed(() => {
  const keyword = faqQuery.value.trim().toLowerCase()
  if (!keyword) return faqs
  return faqs.filter((item) => {
    const searchable = [item.category, item.question, item.answer, ...(item.tips ?? [])].join(' ').toLowerCase()
    return searchable.includes(keyword)
  })
})

let helpScrollContainer: HTMLElement | null = null
function updateActiveSection() {
  const threshold = (helpScrollContainer?.getBoundingClientRect().top ?? 0) + 120
  let current = sections[0]?.id ?? 'quick-start'
  for (const section of sections) {
    const element = document.getElementById(section.id)
    if (element && element.getBoundingClientRect().top <= threshold) current = section.id
  }
  activeSection.value = current
}
onMounted(() => {
  helpScrollContainer = document.querySelector<HTMLElement>('.fc-content')
  helpScrollContainer?.addEventListener('scroll', updateActiveSection, { passive: true })
  window.addEventListener('scroll', updateActiveSection, { passive: true })
  updateActiveSection()
})
onBeforeUnmount(() => {
  helpScrollContainer?.removeEventListener('scroll', updateActiveSection)
  window.removeEventListener('scroll', updateActiveSection)
})

function scrollToSection(id: string) {
  activeSection.value = id
  document.getElementById(id)?.scrollIntoView({ behavior: 'smooth', block: 'start' })
}

function toggleFaq(id: string) {
  openFaq.value = openFaq.value === id ? '' : id
}
</script>
<template>
  <div class="help-page">
    <header class="help-header">
      <div class="help-heading">
        <span class="fc-chip accent help-eyebrow"><AppIcon name="help" :size="13" />使用说明</span>
        <h1 class="fc-page-title">ForgeCore 使用指南</h1>
        <p class="fc-page-subtitle">从项目与本地 Git，到对话建任务、流程运行、人工审批和交付验收的完整操作说明。</p>
      </div>
      <div class="help-header-actions">
        <router-link class="fc-btn primary" to="/dashboard"><AppIcon name="chat" :size="15" />开始对话</router-link>
        <router-link class="fc-btn" to="/projects"><AppIcon name="folder" :size="15" />项目与本地 Git</router-link>
      </div>
    </header>

    <section class="help-hero fc-card">
      <div class="help-hero-copy">
        <span class="fc-chip success"><span class="help-live-dot" />本地真实运行</span>
        <h2>用对话描述需求，让 Agent 在本地 Git 里完成交付</h2>
        <p>ForgeCore 将对话、任务、流程画布、真实 Agent CLI、人工审批和交付记录串成一条可追溯的链路。每个节点都会留下执行输出、产物、事件和 Git 结果，方便你在运行记录里核验。</p>
        <div class="help-hero-tags">
          <span class="fc-chip"><AppIcon name="terminal" :size="13" />Codex CLI / DSH</span>
          <span class="fc-chip"><AppIcon name="git" :size="13" />本地 Git 提交</span>
          <span class="fc-chip"><AppIcon name="shield" :size="13" />人工审批</span>
          <span class="fc-chip"><AppIcon name="artifact" :size="13" />产物可追溯</span>
        </div>
      </div>
      <div class="help-hero-map">
        <div class="help-flow-line"><span>1</span><div><b>项目 + 本地 Git</b><small>准备真实工作区和仓库</small></div></div>
        <div class="help-flow-line"><span>2</span><div><b>对话 + 任务</b><small>描述目标与验收标准</small></div></div>
        <div class="help-flow-line"><span>3</span><div><b>流程 + 运行</b><small>Agent 执行并产出证据</small></div></div>
        <div class="help-flow-line"><span>4</span><div><b>审批 + 交付</b><small>人工确认后验收提交</small></div></div>
      </div>
    </section>

    <div class="help-layout">
      <aside class="help-toc fc-card">
        <div class="help-toc-title"><AppIcon name="map" :size="14" />本页目录</div>
        <button
          v-for="section in sections"
          :key="section.id"
          class="help-toc-item"
          :class="{ active: activeSection === section.id }"
          @click="scrollToSection(section.id)"
        >
          <AppIcon :name="section.icon" :size="15" />
          <span>{{ section.label }}</span>
        </button>
        <div class="help-toc-tip"><AppIcon name="sparkles" :size="14" /><span>首次使用建议按“快速开始”的 6 步操作。</span></div>
      </aside>

      <main class="help-main">
        <section id="quick-start" class="help-section fc-card">
          <div class="help-section-head">
            <div><span class="help-section-kicker">01 / 快速开始</span><h2>六步跑通一个真实需求</h2></div>
            <span class="fc-chip">建议 5–10 分钟</span>
          </div>
          <div class="help-link-grid">
            <router-link v-for="link in quickLinks" :key="link.to" :to="link.to" class="help-quick-link">
              <span class="help-quick-icon"><AppIcon :name="link.icon" :size="17" /></span>
              <span><b>{{ link.label }}</b><small>{{ link.description }}</small></span>
              <AppIcon name="chevronRight" :size="15" />
            </router-link>
          </div>
          <div class="help-steps">
            <article v-for="step in steps" :key="step.no" class="help-step">
              <span class="help-step-no">{{ step.no }}</span>
              <div class="help-step-copy"><b>{{ step.title }}</b><p>{{ step.description }}</p></div>
              <router-link class="help-step-link" :to="step.to">{{ step.action }}<AppIcon name="chevronRight" :size="13" /></router-link>
            </article>
          </div>
          <div class="help-callout">
            <AppIcon name="sparkles" :size="16" />
            <div><b>模型下拉由 Agent CLI 决定</b><p>Codex CLI 会读取本机模型目录，DeepSeek Harness 会读取已配置的 DSH 模型。切换 CLI 时会清空旧模型，未选择具体模型时发送“CLI 默认模型”。</p></div>
          </div>
        </section>

        <section id="concepts" class="help-section fc-card">
          <div class="help-section-head">
            <div><span class="help-section-kicker">02 / 核心概念</span><h2>页面之间的关系</h2></div>
            <span class="fc-chip">从输入到交付</span>
          </div>
          <div class="help-concept-grid">
            <article v-for="concept in concepts" :key="concept.title" class="help-concept">
              <span class="help-concept-icon"><AppIcon :name="concept.icon" :size="17" /></span>
              <div><span class="fc-chip">{{ concept.tag }}</span><h3>{{ concept.title }}</h3><p>{{ concept.description }}</p></div>
            </article>
          </div>
        </section>

        <section id="flow" class="help-section fc-card">
          <div class="help-section-head">
            <div><span class="help-section-kicker">03 / 典型流程</span><h2>按场景操作</h2></div>
            <span class="fc-chip">LoopForge 风格编排</span>
          </div>
          <div class="help-playbook-grid">
            <article class="help-playbook">
              <div class="help-playbook-head"><span class="help-playbook-icon accent"><AppIcon name="folder" :size="16" /></span><div><b>新建项目并跑通真实需求</b><small>从真实目录到真实提交</small></div></div>
              <ol>
                <li>在“项目与本地 Git”新建项目，绑定本地目录并确认仓库路径存在。</li>
                <li>在“Agent 与 CLI”确认 CLI 可用，选择或配置模型。</li>
                <li>在“对话工作台”选择项目、CLI、模型和已发布流程，发送需求。</li>
                <li>点击“从对话创建任务”，再在流程或工作台发起运行。</li>
                <li>在“运行记录”核对节点输出、事件、产物和 Git 提交。</li>
              </ol>
              <router-link class="fc-btn small" to="/dashboard">开始对话<AppIcon name="chevronRight" :size="13" /></router-link>
            </article>
            <article class="help-playbook">
              <div class="help-playbook-head"><span class="help-playbook-icon"><AppIcon name="workflow" :size="16" /></span><div><b>修改并发布流程</b><small>配置全部使用友好表单</small></div></div>
              <ol>
                <li>进入“流程编排”，选择现有流程或从 LoopForge 风格模板创建。</li>
                <li>拖拽和连接 Agent、人工确认、质量门禁、测试和 Git 节点。</li>
                <li>在节点配置中使用结构化表单填写参数，无需手写 JSON。</li>
                <li>保存新版本并点击“发布”，未发布版本不能用于正式运行。</li>
                <li>在工作台或运行记录中选择新发布的版本。</li>
              </ol>
              <router-link class="fc-btn small" to="/workflows">打开流程编排<AppIcon name="chevronRight" :size="13" /></router-link>
            </article>
            <article class="help-playbook">
              <div class="help-playbook-head"><span class="help-playbook-icon warning"><AppIcon name="approval" :size="16" /></span><div><b>处理审批与运行阻塞</b><small>先看上下文，再做决定</small></div></div>
              <ol>
                <li>进入“待我确认”，先看流程进度、任务内容和上游节点输出。</li>
                <li>点击“待审产物”核对原文，确认内容后再通过或退回修改。</li>
                <li>审批通过后回到“运行记录”，确认当前节点是否继续推进。</li>
                <li>如果运行仍阻塞，查看节点状态和错误信息，必要时点击“对账”。</li>
                <li>遇到节点失败时修复后再继续或重新运行，不要把阻塞当成完成。</li>
              </ol>
              <router-link class="fc-btn small" to="/approvals">处理待确认<AppIcon name="chevronRight" :size="13" /></router-link>
            </article>
            <article class="help-playbook">
              <div class="help-playbook-head"><span class="help-playbook-icon success"><AppIcon name="delivery" :size="16" /></span><div><b>本地 Git 与交付验收</b><small>核验结果后再发布</small></div></div>
              <ol>
                <li>在运行详情的 Git 节点确认 commitSha、变更文件和提交状态。</li>
                <li>进入“项目与本地 Git”检查本地仓库、默认分支和检查结果。</li>
                <li>进入“交付发布”创建交付记录，补充源分支、目标分支和描述。</li>
                <li>配置部署环境并提交部署，记录环境、版本和外部 ID。</li>
                <li>验收通过后再执行发布审批；需要回退时使用回滚操作。</li>
              </ol>
              <router-link class="fc-btn small" to="/delivery">打开交付发布<AppIcon name="chevronRight" :size="13" /></router-link>
            </article>
          </div>
        </section>

        <section id="status" class="help-section fc-card">
          <div class="help-section-head">
            <div><span class="help-section-kicker">04 / 状态与事件</span><h2>中文显示，代码值仍可追溯</h2></div>
            <span class="fc-chip">运行证据</span>
          </div>
          <p class="help-section-lead">页面会把接口中的英文状态和事件转换为中文展示。原始代码值仍保留在接口和排查信息中，例如 <code>artifact.created</code> 在界面显示为“产物已创建”。</p>
          <div class="help-status-grid">
            <div class="help-status-card">
              <div class="help-status-title"><span class="help-status-icon"><AppIcon name="list" :size="15" /></span><div><b>常见状态</b><small>同一状态值会根据页面语境显示不同中文</small></div></div>
              <div class="help-status-list">
                <div v-for="item in statusExamples" :key="item.context + item.code" class="help-status-row">
                  <span class="fc-chip">{{ item.context }}</span>
                  <b>{{ item.label }}</b>
                  <code>{{ item.code }}</code>
                </div>
              </div>
            </div>
            <div class="help-status-card">
              <div class="help-status-title"><span class="help-status-icon"><AppIcon name="terminal" :size="15" /></span><div><b>运行事件示例</b><small>事件链记录状态变更、Agent 执行和审批</small></div></div>
              <div class="help-event-list">
                <div v-for="event in eventExamples" :key="event.key" class="help-event-row">
                  <span class="help-event-dot" />
                  <div><b>{{ event.label }}</b><small>{{ event.resource }} · <code>{{ event.action }}</code></small><p>{{ event.detail }}</p></div>
                </div>
              </div>
            </div>
          </div>
          <div class="help-callout soft">
            <AppIcon name="alert" :size="16" />
            <div><b>关于节点未完成但运行显示完成</b><p>运行状态和节点状态来自不同投影。运行详情发现“已完成但仍有未终态节点”时会显示不一致提示，点击“对账”刷新，并查看节点错误和输出后再决定是否重试。</p></div>
          </div>
        </section>

        <section id="faq" class="help-section fc-card">
          <div class="help-section-head">
            <div><span class="help-section-kicker">05 / 常见问题</span><h2>遇到问题时先看这里</h2></div>
            <span class="fc-chip">{{ filteredFaqs.length }} / {{ faqs.length }} 条</span>
          </div>
          <label class="help-faq-search">
            <AppIcon name="search" :size="15" />
            <input v-model="faqQuery" placeholder="搜索问题或关键词，例如“模型”“审批”“Git”" @keydown.esc="faqQuery = ''" />
            <button v-if="faqQuery" type="button" aria-label="清空搜索" @click="faqQuery = ''"><AppIcon name="x" :size="14" /></button>
          </label>
          <div class="help-faq-list">
            <article v-for="faq in filteredFaqs" :key="faq.id" class="help-faq-item" :class="{ open: openFaq === faq.id }">
              <button class="help-faq-question" :aria-expanded="openFaq === faq.id" @click="toggleFaq(faq.id)">
                <span><small class="fc-chip">{{ faq.category }}</small><b>{{ faq.question }}</b></span>
                <AppIcon :name="openFaq === faq.id ? 'chevronDown' : 'chevronRight'" :size="16" />
              </button>
              <div v-if="openFaq === faq.id" class="help-faq-answer">
                <p>{{ faq.answer }}</p>
                <ul v-if="faq.tips?.length"><li v-for="tip in faq.tips" :key="tip">{{ tip }}</li></ul>
                <router-link v-if="faq.to" class="fc-btn small" :to="faq.to">{{ faq.linkLabel || '打开相关页面' }}<AppIcon name="chevronRight" :size="13" /></router-link>
              </div>
            </article>
            <div v-if="!filteredFaqs.length" class="help-empty">没有匹配的常见问题，试试“模型”“审批”“Git”或“产物”等关键词。</div>
          </div>
        </section>

        <section id="shortcuts" class="help-section fc-card">
          <div class="help-section-head">
            <div><span class="help-section-kicker">06 / 操作约定</span><h2>快捷键与界面约定</h2></div>
            <span class="fc-chip">效率提示</span>
          </div>
          <div class="help-shortcut-grid">
            <div class="help-shortcut"><kbd>Ctrl / ⌘ + K</kbd><div><b>全局搜索</b><small>快速跳转项目、需求、流程和运行</small></div></div>
            <div class="help-shortcut"><kbd>Enter</kbd><div><b>发送对话</b><small>工作台输入框内发送消息</small></div></div>
            <div class="help-shortcut"><kbd>Shift + Enter</kbd><div><b>换行</b><small>在对话输入框中输入多行描述</small></div></div>
            <div class="help-shortcut"><kbd>Esc</kbd><div><b>关闭浮层</b><small>关闭搜索结果或当前弹窗</small></div></div>
          </div>
          <div class="help-note-grid">
            <div><AppIcon name="panel" :size="15" /><span>左侧菜单折叠后仍显示全部图标，展开后同时显示图标和文字，悬停可查看名称。</span></div>
            <div><AppIcon name="shield" :size="15" /><span>审批和运行操作都会记录到事件历史；不要把“运行已创建”误认为“任务已完成”。</span></div>
            <div><AppIcon name="git" :size="15" /><span>本地 Git 结果以运行节点输出和仓库检查结果为准，推送前请确认远端权限和分支。</span></div>
            <div><AppIcon name="help" :size="15" /><span>Agent、Git、CLI、API 等通用技术词保留英文；状态、事件和操作文案优先使用中文。</span></div>
          </div>
        </section>
      </main>
    </div>
  </div>
</template>
<style scoped>
.help-page { width: 100%; max-width: 1320px; margin: 0 auto; display: flex; flex-direction: column; gap: 18px; padding-bottom: 24px; }
.help-header { display: flex; align-items: flex-end; justify-content: space-between; gap: 18px; flex-wrap: wrap; }
.help-heading { min-width: 0; }
.help-eyebrow { height: 25px; margin-bottom: 10px; }
.help-header-actions { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.help-hero { position: relative; overflow: hidden; display: grid; grid-template-columns: minmax(0, 1.25fr) minmax(270px, .75fr); gap: 26px; padding: 24px; background: linear-gradient(135deg, color-mix(in srgb, var(--fc-accent-soft) 88%, var(--fc-surface)) 0%, var(--fc-surface) 66%); }
.help-hero::after { content: ""; position: absolute; right: -80px; top: -110px; width: 300px; height: 300px; border-radius: 50%; background: radial-gradient(circle, color-mix(in srgb, var(--fc-accent) 16%, transparent) 0%, transparent 68%); pointer-events: none; }
.help-hero-copy { position: relative; z-index: 1; min-width: 0; }
.help-hero-copy h2 { margin: 12px 0 10px; color: var(--fc-text); font-size: 22px; line-height: 1.35; letter-spacing: -.4px; }
.help-hero-copy p { max-width: 700px; margin: 0; color: var(--fc-text-2); font-size: 12.5px; line-height: 1.8; }
.help-hero-tags { display: flex; flex-wrap: wrap; gap: 7px; margin-top: 16px; }
.help-live-dot { width: 6px; height: 6px; margin-right: 5px; border-radius: 50%; background: currentColor; box-shadow: 0 0 0 3px color-mix(in srgb, currentColor 15%, transparent); }
.help-hero-map { position: relative; z-index: 1; display: flex; flex-direction: column; gap: 0; padding: 10px 14px; border: 1px solid color-mix(in srgb, var(--fc-accent) 18%, var(--fc-border)); border-radius: var(--fc-radius); background: color-mix(in srgb, var(--fc-surface) 74%, transparent); backdrop-filter: blur(8px); }
.help-flow-line { position: relative; display: flex; align-items: flex-start; gap: 10px; padding: 8px 0; }
.help-flow-line:not(:last-child)::after { content: ""; position: absolute; left: 11px; top: 30px; bottom: -6px; width: 1px; background: color-mix(in srgb, var(--fc-accent) 28%, var(--fc-border)); }
.help-flow-line > span { width: 23px; height: 23px; flex: none; display: grid; place-items: center; border-radius: 50%; background: var(--fc-accent-soft); color: var(--fc-accent); font-size: 10px; font-weight: 700; }
.help-flow-line > div { min-width: 0; display: flex; flex-direction: column; gap: 2px; padding-top: 1px; }
.help-flow-line b { font-size: 12px; }
.help-flow-line small { color: var(--fc-muted); font-size: 10.5px; }
.help-layout { display: grid; grid-template-columns: 210px minmax(0, 1fr); gap: 18px; align-items: start; }
.help-toc { position: sticky; top: 14px; display: flex; flex-direction: column; gap: 4px; padding: 12px; }
.help-toc-title { display: flex; align-items: center; gap: 7px; padding: 4px 6px 8px; color: var(--fc-muted); font-size: 10.5px; font-weight: 600; letter-spacing: .02em; }
.help-toc-item { display: flex; align-items: center; gap: 8px; width: 100%; min-height: 34px; padding: 0 9px; border: 1px solid transparent; border-radius: 8px; background: transparent; color: var(--fc-text-2); font-size: 12px; text-align: left; cursor: pointer; transition: background .15s, color .15s, border-color .15s; }
.help-toc-item:hover { background: var(--fc-hover); color: var(--fc-text); }
.help-toc-item.active { border-color: color-mix(in srgb, var(--fc-accent) 20%, var(--fc-border)); background: var(--fc-accent-soft); color: var(--fc-accent); font-weight: 600; }
.help-toc-tip { display: flex; gap: 8px; margin-top: 10px; padding: 10px; border-radius: 9px; background: var(--fc-surface-3); color: var(--fc-muted); font-size: 10.5px; line-height: 1.55; }
.help-toc-tip .app-icon { color: var(--fc-accent); }
.help-main { min-width: 0; display: flex; flex-direction: column; gap: 18px; }
.help-section { scroll-margin-top: 16px; padding: 22px; }
.help-section-head { display: flex; align-items: flex-start; justify-content: space-between; gap: 14px; margin-bottom: 16px; }
.help-section-kicker { display: block; margin-bottom: 5px; color: var(--fc-accent); font-size: 10px; font-weight: 700; letter-spacing: .08em; text-transform: uppercase; }
.help-section-head h2 { margin: 0; color: var(--fc-text); font-size: 18px; line-height: 1.35; letter-spacing: -.25px; }
.help-section-lead { margin: -6px 0 16px; color: var(--fc-text-2); font-size: 12px; line-height: 1.75; }
.help-section-lead code, .help-status-row code, .help-event-row code { font-family: var(--fc-mono); font-size: 10.5px; }
.help-link-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(235px, 1fr)); gap: 9px; margin-bottom: 20px; }
.help-quick-link { display: flex; align-items: center; gap: 10px; min-width: 0; padding: 11px 12px; border: 1px solid var(--fc-border); border-radius: 11px; background: var(--fc-surface-2); color: var(--fc-text); transition: border-color .15s, background .15s, transform .15s; }
.help-quick-link:hover { border-color: color-mix(in srgb, var(--fc-accent) 42%, var(--fc-border)); background: var(--fc-accent-soft); transform: translateY(-1px); }
.help-quick-link > .app-icon { color: var(--fc-muted-2); }
.help-quick-icon { width: 32px; height: 32px; flex: none; display: grid; place-items: center; border-radius: 9px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.help-quick-link > span:nth-child(2) { min-width: 0; flex: 1; display: flex; flex-direction: column; gap: 2px; }
.help-quick-link b { font-size: 12px; }
.help-quick-link small { overflow: hidden; color: var(--fc-muted); font-size: 10px; text-overflow: ellipsis; white-space: nowrap; }
.help-steps { display: flex; flex-direction: column; border: 1px solid var(--fc-border); border-radius: var(--fc-radius-md); overflow: hidden; }
.help-step { display: flex; align-items: center; gap: 13px; padding: 13px 14px; background: var(--fc-surface); }
.help-step:not(:last-child) { border-bottom: 1px solid var(--fc-border); }
.help-step:hover { background: var(--fc-surface-2); }
.help-step-no { width: 31px; height: 31px; flex: none; display: grid; place-items: center; border-radius: 9px; background: var(--fc-accent-soft); color: var(--fc-accent); font-family: var(--fc-mono); font-size: 10.5px; font-weight: 700; }
.help-step-copy { min-width: 0; flex: 1; }
.help-step-copy b { display: block; font-size: 12.5px; }
.help-step-copy p { margin: 4px 0 0; color: var(--fc-muted); font-size: 11px; line-height: 1.65; }
.help-step-link { flex: none; display: inline-flex; align-items: center; gap: 2px; color: var(--fc-accent); font-size: 10.5px; font-weight: 600; white-space: nowrap; }
.help-step-link:hover { color: var(--fc-accent-hover); }
.help-callout { display: flex; align-items: flex-start; gap: 10px; margin-top: 16px; padding: 12px 14px; border: 1px solid color-mix(in srgb, var(--fc-accent) 22%, var(--fc-border)); border-radius: 11px; background: color-mix(in srgb, var(--fc-accent-soft) 60%, var(--fc-surface)); color: var(--fc-accent); }
.help-callout.soft { border-color: color-mix(in srgb, var(--fc-warning) 28%, var(--fc-border)); background: color-mix(in srgb, var(--fc-warning) 7%, var(--fc-surface)); color: var(--fc-warning); }
.help-callout > div { min-width: 0; }
.help-callout b { display: block; color: var(--fc-text); font-size: 12px; }
.help-callout p { margin: 4px 0 0; color: var(--fc-text-2); font-size: 11px; line-height: 1.7; }
.help-callout.soft b { color: var(--fc-text); }
.help-concept-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(260px, 1fr)); gap: 10px; }
.help-concept { display: flex; align-items: flex-start; gap: 11px; min-width: 0; padding: 13px; border: 1px solid var(--fc-border); border-radius: 11px; background: var(--fc-surface-2); }
.help-concept-icon { width: 32px; height: 32px; flex: none; display: grid; place-items: center; border-radius: 9px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.help-concept > div { min-width: 0; }
.help-concept .fc-chip { height: 21px; padding: 0 7px; font-size: 9.5px; }
.help-concept h3 { margin: 6px 0 4px; font-size: 12.5px; }
.help-concept p { margin: 0; color: var(--fc-muted); font-size: 10.8px; line-height: 1.65; }
.help-playbook-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; }
.help-playbook { display: flex; flex-direction: column; min-width: 0; padding: 14px; border: 1px solid var(--fc-border); border-radius: var(--fc-radius-md); background: var(--fc-surface-2); }
.help-playbook-head { display: flex; align-items: center; gap: 9px; margin-bottom: 10px; }
.help-playbook-icon { width: 31px; height: 31px; flex: none; display: grid; place-items: center; border-radius: 9px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.help-playbook-icon.warning { background: color-mix(in srgb, var(--fc-warning) 12%, transparent); color: var(--fc-warning); }
.help-playbook-icon.success { background: color-mix(in srgb, var(--fc-success) 12%, transparent); color: var(--fc-success); }
.help-playbook-head > div { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.help-playbook-head b { font-size: 12.5px; }
.help-playbook-head small { color: var(--fc-muted); font-size: 10px; }
.help-playbook ol { margin: 0 0 13px; padding-left: 17px; color: var(--fc-text-2); font-size: 11px; line-height: 1.75; }
.help-playbook li + li { margin-top: 4px; }
.help-playbook .fc-btn { align-self: flex-start; margin-top: auto; }
.help-status-grid { display: grid; grid-template-columns: minmax(0, .9fr) minmax(0, 1.1fr); gap: 12px; }
.help-status-card { min-width: 0; padding: 14px; border: 1px solid var(--fc-border); border-radius: var(--fc-radius-md); background: var(--fc-surface-2); }
.help-status-title { display: flex; align-items: center; gap: 9px; margin-bottom: 11px; }
.help-status-icon { width: 30px; height: 30px; flex: none; display: grid; place-items: center; border-radius: 9px; background: var(--fc-accent-soft); color: var(--fc-accent); }
.help-status-title > div { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.help-status-title b { font-size: 12px; }
.help-status-title small { color: var(--fc-muted); font-size: 10px; }
.help-status-list { display: flex; flex-direction: column; gap: 6px; }
.help-status-row { display: flex; align-items: center; gap: 7px; min-height: 29px; padding: 4px 7px; border-radius: 8px; background: var(--fc-surface); }
.help-status-row .fc-chip { height: 20px; padding: 0 6px; font-size: 9.5px; }
.help-status-row b { flex: 1; font-size: 11px; }
.help-status-row code { color: var(--fc-muted); }
.help-event-list { display: flex; flex-direction: column; gap: 0; padding-left: 4px; }
.help-event-row { position: relative; display: flex; gap: 9px; padding: 5px 0 10px; }
.help-event-row::before { content: ""; position: absolute; left: 3px; top: 13px; bottom: -2px; width: 1px; background: var(--fc-border); }
.help-event-row:last-child::before { display: none; }
.help-event-dot { width: 7px; height: 7px; margin-top: 5px; flex: none; border-radius: 50%; background: var(--fc-accent); box-shadow: 0 0 0 3px color-mix(in srgb, var(--fc-accent) 13%, transparent); }
.help-event-row > div { min-width: 0; }
.help-event-row b { display: block; font-size: 11.5px; }
.help-event-row small { display: block; margin-top: 2px; color: var(--fc-muted); font-size: 9.8px; }
.help-event-row p { margin: 3px 0 0; color: var(--fc-muted); font-size: 10.3px; line-height: 1.55; }
.help-faq-search { display: flex; align-items: center; gap: 8px; height: 38px; padding: 0 10px; margin-bottom: 12px; border: 1px solid var(--fc-border-strong); border-radius: 9px; background: var(--fc-surface); color: var(--fc-muted); }
.help-faq-search:focus-within { border-color: var(--fc-accent); box-shadow: 0 0 0 3px color-mix(in srgb, var(--fc-accent) 12%, transparent); }
.help-faq-search input { flex: 1; min-width: 0; border: 0; outline: 0; background: transparent; color: var(--fc-text); font-size: 12px; }
.help-faq-search button { display: grid; place-items: center; padding: 3px; border: 0; background: transparent; color: var(--fc-muted); cursor: pointer; }
.help-faq-list { display: flex; flex-direction: column; gap: 7px; }
.help-faq-item { border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface-2); overflow: hidden; }
.help-faq-item.open { border-color: color-mix(in srgb, var(--fc-accent) 35%, var(--fc-border)); background: var(--fc-surface); }
.help-faq-question { display: flex; align-items: center; justify-content: space-between; gap: 12px; width: 100%; padding: 11px 12px; border: 0; background: transparent; color: var(--fc-text); text-align: left; cursor: pointer; }
.help-faq-question > span { min-width: 0; display: flex; align-items: center; gap: 8px; }
.help-faq-question .fc-chip { flex: none; height: 21px; padding: 0 7px; font-size: 9.5px; }
.help-faq-question b { font-size: 11.8px; line-height: 1.5; }
.help-faq-question > .app-icon { color: var(--fc-muted); }
.help-faq-answer { padding: 0 12px 13px 12px; color: var(--fc-text-2); }
.help-faq-answer p { margin: 0; font-size: 11px; line-height: 1.75; }
.help-faq-answer ul { margin: 8px 0 11px; padding-left: 17px; color: var(--fc-muted); font-size: 10.5px; line-height: 1.7; }
.help-faq-answer .fc-btn { margin-top: 2px; }
.help-empty { padding: 22px; border: 1px dashed var(--fc-border-strong); border-radius: 10px; color: var(--fc-muted); font-size: 11.5px; text-align: center; }
.help-shortcut-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(220px, 1fr)); gap: 9px; }
.help-shortcut { display: flex; align-items: center; gap: 9px; padding: 10px 11px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface-2); }
.help-shortcut kbd { min-width: 82px; padding: 6px 8px; border: 1px solid var(--fc-border-strong); border-radius: 6px; background: var(--fc-surface); color: var(--fc-text-2); font: 10px/1.2 var(--fc-mono); text-align: center; box-shadow: 0 1px 0 var(--fc-border-strong); }
.help-shortcut > div { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.help-shortcut b { font-size: 11px; }
.help-shortcut small { color: var(--fc-muted); font-size: 9.8px; }
.help-note-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin-top: 12px; }
.help-note-grid > div { display: flex; align-items: flex-start; gap: 8px; padding: 10px; border-radius: 9px; background: var(--fc-surface-3); color: var(--fc-text-2); font-size: 10.5px; line-height: 1.6; }
.help-note-grid .app-icon { margin-top: 1px; color: var(--fc-accent); }
@media (max-width: 1180px) {
  .help-layout { grid-template-columns: 1fr; }
  .help-toc { position: static; flex-direction: row; align-items: center; flex-wrap: wrap; gap: 5px; }
  .help-toc-title { width: 100%; padding-bottom: 2px; }
  .help-toc-item { width: auto; }
  .help-toc-tip { width: 100%; margin-top: 4px; }
}
@media (max-width: 900px) {
  .help-hero { grid-template-columns: 1fr; gap: 16px; padding: 18px; }
  .help-section { padding: 17px; }
  .help-playbook-grid, .help-status-grid, .help-note-grid { grid-template-columns: 1fr; }
  .help-step { align-items: flex-start; flex-wrap: wrap; }
  .help-step-copy { flex-basis: calc(100% - 48px); }
  .help-step-link { margin-left: 44px; }
}
@media (max-width: 600px) {
  .help-header-actions { width: 100%; }
  .help-header-actions .fc-btn { flex: 1; justify-content: center; }
  .help-hero-copy h2 { font-size: 19px; }
  .help-section-head { flex-direction: column; }
  .help-faq-question { align-items: flex-start; }
}
</style>
