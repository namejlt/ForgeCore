<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import StructuredDataEditor from '../components/StructuredDataEditor.vue'
import { apiBlob, apiFetch, apiUpload } from '../services/api'
import { artifactTypeLabel } from '../utils/labels'
import type { StructuredFieldPreset } from '../utils/structured'
interface ProjectRow { id: string; name: string }
interface ArtifactRow { id: string; projectId: string; artifactKey: string; artifactType: string; name: string; versionNo: number; contentType: string; checksum: string; createdAt?: string }
interface ArtifactDiff { fromId: string; toId: string; binary: boolean; added: string[]; removed: string[] }
const rows = ref<ArtifactRow[]>([]); const projects = ref<ProjectRow[]>([]); const loading = ref(false); const uploading = ref(false); const error = ref(''); const notice = ref(''); const file = ref<File | null>(null); const selectedProjectId = ref('')
const form = reactive({ projectId: '', artifactType: 'requirement_prd', artifactKey: '', name: '', metadata: {} as Record<string, unknown> })

const metadataPresets = computed<readonly StructuredFieldPreset[]>(() => {
  switch (form.artifactType) {
    case 'requirement_prd':
      return [
        { key: 'prdMarkdown', label: 'PRD Markdown', type: 'textarea', wide: true, placeholder: '# 产品需求文档\n\n## 背景与目标', hint: '需求 PRD 至少需要 PRD Markdown 或 prdJson 之一；这里填写 Markdown 内容即可。' },
        { key: 'summary', label: '摘要', type: 'textarea', wide: true, placeholder: '简要说明本次需求的范围、结论和风险' },
      ]
    case 'product_page_spec':
      return [
        { key: 'pageId', label: '页面标识', placeholder: 'home / checkout' },
        { key: 'pageName', label: '页面名称', placeholder: '首页 / 结算页' },
        { key: 'route', label: '页面路由', placeholder: '/checkout' },
        { key: 'userRoles', label: '用户角色', type: 'array', wide: true, hint: '添加允许访问该页面的角色。' },
        { key: 'components', label: '页面组件', type: 'array', wide: true },
        { key: 'actions', label: '交互动作', type: 'array', wide: true },
        { key: 'dataFields', label: '数据字段', type: 'array', wide: true },
        { key: 'validation', label: '校验规则', type: 'array', wide: true },
        { key: 'states', label: '页面状态', type: 'array', wide: true },
        { key: 'permissions', label: '权限规则', type: 'array', wide: true },
        { key: 'acceptance', label: '验收标准', type: 'array', wide: true },
      ]
    case 'prototype_html':
      return [
        { key: 'entryFile', label: '入口文件', placeholder: 'index.html', hint: 'HTML 原型必须填写入口文件。' },
        { key: 'previewViewport', label: '预览视口', placeholder: '1440x900' },
      ]
    case 'ui_design_system':
      return [
        { key: 'tokens', label: '设计令牌', type: 'object', wide: true, hint: '可添加 color.primary、font.family、space.md 等键值。' },
        { key: 'components', label: '组件清单', type: 'array', wide: true },
        { key: 'accessibility', label: '可访问性要求', type: 'array', wide: true },
      ]
    case 'ui_page_impl':
      return [
        { key: 'pageId', label: '页面标识', placeholder: 'home' },
        { key: 'previewUrl', label: '预览地址', placeholder: '/preview/home' },
        { key: 'entryFile', label: '入口文件', placeholder: 'dist/index.html', hint: 'previewUrl 与 entryFile 至少填写一项。' },
        { key: 'summary', label: '实现说明', type: 'textarea', wide: true },
      ]
    case 'architecture_md':
      return [
        { key: 'modules', label: '模块清单', type: 'array', wide: true, hint: '架构文档必须包含至少一个模块。' },
        { key: 'summary', label: '架构摘要', type: 'textarea', wide: true },
      ]
    case 'database_schema_sql':
      return [
        { key: 'migrationId', label: '迁移编号', placeholder: 'V001' },
        { key: 'dialect', label: 'SQL 方言', options: [{ label: 'PostgreSQL', value: 'postgresql' }, { label: 'MySQL', value: 'mysql' }, { label: 'SQL Server', value: 'sqlserver' }] },
        { key: 'summary', label: '变更摘要', type: 'textarea', wide: true },
      ]
    case 'openapi_yaml':
      return [
        { key: 'openapiVersion', label: 'OpenAPI 版本', placeholder: '3.1.0' },
        { key: 'apiTitle', label: 'API 标题', placeholder: 'ForgeCore Local API' },
        { key: 'summary', label: '接口摘要', type: 'textarea', wide: true },
      ]
    case 'erd_mermaid':
      return [
        { key: 'schemaVersion', label: 'Schema 版本', placeholder: '1.0' },
        { key: 'summary', label: '模型摘要', type: 'textarea', wide: true },
      ]
    case 'development_tasks':
      return [
        { key: 'tasks', label: '开发任务列表', type: 'array', wide: true, hint: '点击“添加列表项”，将类型切换为对象后填写 title、role、acceptance 等任务字段。' },
        { key: 'summary', label: '任务计划摘要', type: 'textarea', wide: true },
      ]
    case 'test_report':
      return [
        { key: 'status', label: '测试状态', options: [{ label: '通过', value: 'passed' }, { label: '失败', value: 'failed' }, { label: '跳过', value: 'skipped' }] },
        { key: 'testCommand', label: '测试命令', placeholder: 'npm test' },
        { key: 'summary', label: '测试摘要', type: 'textarea', wide: true, hint: '测试报告必须包含测试状态和摘要。' },
      ]
    case 'delivery_report':
      return [
        { key: 'version', label: '交付版本', placeholder: '1.0.0' },
        { key: 'commitSha', label: '提交编号', placeholder: '可选，填写 Git 提交 SHA' },
        { key: 'summary', label: '交付摘要', type: 'textarea', wide: true, hint: '交付报告必须包含版本和摘要。' },
        { key: 'releaseNotes', label: '发布说明', type: 'textarea', wide: true, placeholder: '说明本次交付的功能、变更和已知限制' },
      ]
    default:
      return [{ key: 'summary', label: '摘要', type: 'textarea', wide: true, placeholder: '说明该产物的内容和用途' }]
  }
})

const previewOpen = ref(false); const previewTitle = ref(''); const previewText = ref(''); const previewUrl = ref(''); const previewIsBinary = ref(false)
const versionsOpen = ref(false); const versions = ref<ArtifactRow[]>([]); const diffOpen = ref(false); const diffForm = reactive({ leftId: '', rightId: '' }); const diffResult = ref<ArtifactDiff | null>(null)
async function load() { loading.value = true; error.value = ''; try { projects.value = await apiFetch<ProjectRow[]>('/api/v1/projects'); if (!selectedProjectId.value && projects.value.length) selectedProjectId.value = projects.value[0].id; if (selectedProjectId.value) rows.value = await apiFetch<ArtifactRow[]>('/api/v1/artifacts?projectId=' + encodeURIComponent(selectedProjectId.value)); else rows.value = [] } catch (e) { error.value = e instanceof Error ? e.message : '加载产物失败' } finally { loading.value = false } }
function projectChanged() { form.projectId = selectedProjectId.value; load() }
function openUpload() { form.projectId = selectedProjectId.value; form.artifactType = 'requirement_prd'; form.artifactKey = ''; form.name = ''; form.metadata = {}; file.value = null; uploading.value = true }
function choose(event: Event) { file.value = (event.target as HTMLInputElement).files?.[0] ?? null }
async function upload() { if (!form.projectId) { error.value = '请选择项目'; return } if (!file.value) { error.value = '请选择文件'; return } error.value = ''; notice.value = ''; const body = new FormData(); body.append('projectId', form.projectId); body.append('artifactType', form.artifactType); body.append('artifactKey', form.artifactKey); body.append('name', form.name); body.append('contentType', file.value.type || 'application/octet-stream'); body.append('metadata', JSON.stringify(form.metadata ?? {})); body.append('file', file.value); try { const created = await apiUpload<ArtifactRow>('/api/v1/artifacts', body); uploading.value = false; notice.value = '已上传 ' + created.artifactKey + ' v' + created.versionNo; form.artifactKey = ''; form.name = ''; form.metadata = {}; file.value = null; await load() } catch (e) { error.value = e instanceof Error ? e.message : '上传失败' } }
async function openVersions(id: string) { try { versions.value = await apiFetch<ArtifactRow[]>('/api/v1/artifacts/' + id + '/versions'); versionsOpen.value = true } catch (e) { error.value = e instanceof Error ? e.message : '加载版本失败' } }
async function preview(row: ArtifactRow) { error.value = ''; try { const fileData = await apiBlob('/api/v1/artifacts/' + row.id + '/content'); previewTitle.value = row.name + ' · ' + artifactTypeLabel(row.artifactType); const textual = fileData.contentType.startsWith('text/') || fileData.contentType.includes('json') || fileData.contentType.includes('yaml') || fileData.contentType.includes('xml'); previewIsBinary.value = !textual; if (textual) previewText.value = await fileData.blob.text(); else previewUrl.value = URL.createObjectURL(fileData.blob); previewOpen.value = true } catch (e) { error.value = e instanceof Error ? e.message : '预览失败' } }
function openDiff(leftId: string) { diffForm.leftId = leftId; diffForm.rightId = rows.value.find(r => r.id !== leftId)?.id ?? ''; diffResult.value = null; diffOpen.value = true }
async function compare() { if (!diffForm.leftId || !diffForm.rightId) { error.value = '请选择两个产物版本'; return } error.value = ''; try { diffResult.value = await apiFetch<ArtifactDiff>('/api/v1/artifacts/' + diffForm.leftId + '/diff/' + diffForm.rightId); } catch (e) { error.value = e instanceof Error ? e.message : '对比失败' } }
onMounted(load)
</script>
<template><div>
  <div class="page-title-row"><h2 class="page-title">研发产物</h2><a-space><select v-model="selectedProjectId" class="native-select" @change="projectChanged"><option v-for="p in projects" :key="p.id" :value="p.id">{{ p.name }}</option></select><a-button type="primary" @click="openUpload">上传产物</a-button></a-space></div>
  <a-alert v-if="error" type="error" :message="error" show-icon style="margin-bottom:12px" /><a-alert v-if="notice" type="success" :message="notice" show-icon style="margin-bottom:12px" />
  <a-card><a-table :data-source="rows" :loading="loading" row-key="id"><a-table-column title="产物标识" data-index="artifactKey" /><a-table-column title="类型"><template #default="{ record }">{{ artifactTypeLabel(record.artifactType) }}</template></a-table-column><a-table-column title="名称" data-index="name" /><a-table-column title="版本" data-index="versionNo" /><a-table-column title="Checksum"><template #default="{ record }"><code>{{ String(record.checksum).slice(0, 14) }}</code></template></a-table-column><a-table-column title="操作"><template #default="{ record }"><a-space><a-button size="small" @click="preview(record)">预览</a-button><a-button size="small" @click="openVersions(String(record.id))">版本</a-button><a-button size="small" @click="openDiff(String(record.id))">对比</a-button></a-space></template></a-table-column></a-table></a-card>
  <a-modal v-model:open="uploading" title="上传产物" width="760px" ok-text="上传" cancel-text="取消" @ok="upload">
    <a-form layout="vertical">
      <div class="artifact-form-grid">
        <a-form-item label="项目"><select v-model="form.projectId" class="native-select"><option v-for="p in projects" :key="p.id" :value="p.id">{{ p.name }}</option></select></a-form-item>
        <a-form-item label="类型"><select v-model="form.artifactType" class="native-select"><option v-for="t in ['requirement_prd','product_page_spec','prototype_html','ui_design_system','ui_page_impl','architecture_md','database_schema_sql','openapi_yaml','erd_mermaid','development_tasks','test_report','delivery_report']" :key="t">{{ artifactTypeLabel(t) }}</option></select></a-form-item>
        <a-form-item label="产物标识"><a-input v-model:value="form.artifactKey" placeholder="例如 prd.main" /></a-form-item>
        <a-form-item label="名称"><a-input v-model:value="form.name" placeholder="例如 需求分析 PRD" /></a-form-item>
      </div>
      <a-form-item label="产物元数据" class="artifact-meta-item">
        <div class="artifact-metadata-editor">
          <StructuredDataEditor v-model="form.metadata" :presets="metadataPresets" add-label="添加自定义元数据" empty-text="暂无元数据" />
        </div>
        <div class="artifact-form-hint">根据产物类型展示常用元数据字段，可直接填写文本、数字、开关、列表或嵌套对象，无需手写 JSON。</div>
      </a-form-item>
      <a-form-item label="文件"><input type="file" @change="choose" /></a-form-item>
    </a-form>
  </a-modal>
  <a-modal v-model:open="previewOpen" :title="previewTitle" width="980px" :footer="null"><pre v-if="!previewIsBinary" class="code-preview">{{ previewText }}</pre><div v-else><p class="muted">二进制产物，可在新窗口打开。</p><a :href="previewUrl" target="_blank" rel="noopener">打开产物</a></div></a-modal>
  <a-modal v-model:open="versionsOpen" title="产物版本历史" width="820px" :footer="null"><a-table :data-source="versions" row-key="id" size="small"><a-table-column title="版本" data-index="versionNo" /><a-table-column title="名称" data-index="name" /><a-table-column title="Checksum"><template #default="{ record }"><code>{{ String(record.checksum).slice(0, 14) }}</code></template></a-table-column><a-table-column title="创建时间" data-index="createdAt" /></a-table></a-modal>
  <a-modal v-model:open="diffOpen" title="产物对比" width="820px" :footer="null"><a-form layout="vertical"><a-form-item label="左版本"><select v-model="diffForm.leftId" class="native-select"><option v-for="r in rows" :key="r.id" :value="r.id">{{ r.artifactKey }} v{{ r.versionNo }}</option></select></a-form-item><a-form-item label="右版本"><select v-model="diffForm.rightId" class="native-select"><option v-for="r in rows" :key="r.id" :value="r.id">{{ r.artifactKey }} v{{ r.versionNo }}</option></select></a-form-item><a-button type="primary" @click="compare">计算差异</a-button></a-form><div v-if="diffResult" style="margin-top:16px"><a-alert v-if="diffResult.binary" type="info" message="二进制产物不做文本行对比" /><template v-else><h4>新增行</h4><pre class="code-preview">{{ diffResult.added.join('\n') || '无' }}</pre><h4>删除行</h4><pre class="code-preview">{{ diffResult.removed.join('\n') || '无' }}</pre></template></div></a-modal>
</div></template>

<style scoped>
.artifact-form-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 0 12px; }
.artifact-metadata-editor { padding: 10px; border: 1px solid var(--fc-border); border-radius: 10px; background: var(--fc-surface-2); }
.artifact-form-hint { margin-top: 6px; color: var(--fc-muted); font-size: 11px; line-height: 1.6; }
@media (max-width: 640px) { .artifact-form-grid { grid-template-columns: 1fr; } }
</style>
