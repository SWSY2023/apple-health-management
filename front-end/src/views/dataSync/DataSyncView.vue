<script setup lang="ts">
import { getRequestErrorMessage } from '@/api/client'
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import AppIcon from '@/components/AppIcon.vue'
import { appleApi, type ImportRun } from '@/api/apple'

const runs = ref<ImportRun[]>([])
const loading = ref(false)
const error = ref('')
const uploadPending = ref(false)
const uploadError = ref('')
const uploadNotice = ref('')
const fileInput = ref<HTMLInputElement | null>(null)
const selectedFile = ref<File | null>(null)
let pollTimer: ReturnType<typeof setInterval> | undefined

const runningRun = computed(() => runs.value.find((run) => run.status === 'RUNNING') ?? null)
const datasetSummary = ref<{
  recordCount: number
  workoutCount: number
  earliestAt: string | null
  latestAt: string | null
} | null>(null)

function formatNumber(value: number | null | undefined) {
  if (value == null || !Number.isFinite(value)) return '—'
  return new Intl.NumberFormat('zh-CN').format(value)
}

function formatSize(bytes: number) {
  if (bytes >= 1 << 30) return `${(bytes / (1 << 30)).toFixed(2)} GB`
  if (bytes >= 1 << 20) return `${(bytes / (1 << 20)).toFixed(1)} MB`
  return `${(bytes / (1 << 10)).toFixed(0)} KB`
}

function formatTime(value: string | null | undefined) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime())
    ? '—'
    : new Intl.DateTimeFormat('zh-CN', {
        timeZone: 'Asia/Shanghai',
        year: 'numeric',
        month: '2-digit',
        day: '2-digit',
        hour: '2-digit',
        minute: '2-digit',
        hour12: false,
      }).format(date)
}

function statusText(run: ImportRun) {
  if (run.status === 'RUNNING') return '导入中'
  if (run.status === 'SUCCEEDED') return '成功'
  return '失败'
}

async function loadRuns(quiet = false) {
  if (!quiet) loading.value = true
  try {
    runs.value = await appleApi.getImportRuns(20)
    error.value = ''
  } catch (cause) {
    if (!quiet) error.value = getRequestErrorMessage(cause)
  } finally {
    if (!quiet) loading.value = false
  }
}

async function loadSummary() {
  try {
    const summary = await appleApi.getSummary()
    datasetSummary.value = summary
  } catch {
    datasetSummary.value = null
  }
}

function chooseFile() {
  fileInput.value?.click()
}

function onFileChange(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  selectedFile.value = file ?? null
  uploadError.value = ''
  uploadNotice.value = ''
}

async function upload() {
  const file = selectedFile.value
  if (!file || uploadPending.value) return
  if (!file.name.toLowerCase().endsWith('.zip')) {
    uploadError.value = '请选择 Apple 健康「导出所有健康数据」生成的 .zip 压缩包。'
    return
  }
  uploadPending.value = true
  uploadError.value = ''
  uploadNotice.value = ''
  try {
    const run = await appleApi.uploadExportZip(file)
    uploadNotice.value = `导入任务 #${run.id} 已启动，数据量较大，解析会在后台持续进行。`
    selectedFile.value = null
    if (fileInput.value) fileInput.value.value = ''
    await loadRuns(true)
  } catch (cause) {
    uploadError.value = getRequestErrorMessage(cause)
  } finally {
    uploadPending.value = false
  }
}

onMounted(() => {
  void loadRuns()
  void loadSummary()
  pollTimer = setInterval(() => {
    if (runningRun.value) {
      void loadRuns(true)
      if (!runningRun.value) void loadSummary()
    }
  }, 4000)
})

onBeforeUnmount(() => {
  if (pollTimer) clearInterval(pollTimer)
})
</script>

<template>
  <div class="sync-view">
    <header class="page-heading sync-heading">
      <div class="heading-row">
        <h1>数据同步</h1>
        <button
          type="button"
          class="glass-button refresh-button"
          :disabled="loading"
          @click="() => loadRuns()"
        >
          <AppIcon name="refresh" :size="17" :class="{ rotating: loading }" />
          {{ loading ? '正在刷新' : '刷新记录' }}
        </button>
      </div>
      <p>从 Apple 健康 App 导出数据包，上传后自动解析入库；重复导入只会补齐新增数据。</p>
    </header>

    <div v-if="error" class="state-message sync-alert" role="alert">
      <AppIcon name="alert" :size="20" /><span>{{ error }}</span>
    </div>

    <section class="surface sync-guide" aria-labelledby="sync-guide-heading">
      <div class="sync-guide-copy">
        <h2 id="sync-guide-heading"><AppIcon name="apple" :size="19" /> 如何导出健康数据</h2>
        <ol class="sync-steps">
          <li>iPhone 打开<span class="sync-em">健康 App</span>，点击右上角头像。</li>
          <li>下滑找到「导出所有健康数据」，确认导出。</li>
          <li>稍等片刻后会生成 zip 压缩包（可能超过 1 GB），保存到本地。</li>
          <li>回到本页上传该 zip 文件，导入在后台异步执行，可随时离开页面。</li>
        </ol>
      </div>
      <div class="surface sync-upload">
        <input
          ref="fileInput"
          type="file"
          accept=".zip,application/zip"
          class="sr-only"
          @change="onFileChange"
        />
        <button class="primary-button upload-button" type="button" @click="chooseFile">
          <AppIcon name="upload" :size="17" />
          {{ selectedFile ? '重新选择' : '选择 zip 数据包' }}
        </button>
        <p v-if="selectedFile" class="upload-file">
          <AppIcon name="download" :size="15" />
          <span class="upload-name">{{ selectedFile.name }}</span>
          <span class="muted">{{ formatSize(selectedFile.size) }}</span>
        </p>
        <button
          class="glass-button upload-confirm"
          type="button"
          :disabled="!selectedFile || uploadPending"
          @click="upload"
        >
          <span v-if="uploadPending" class="upload-spinner" aria-hidden="true" />
          {{ uploadPending ? '正在上传…' : '开始导入' }}
        </button>
        <p v-if="uploadError" class="upload-error" role="alert">
          <AppIcon name="alert" :size="15" />{{ uploadError }}
        </p>
        <p v-if="uploadNotice" class="upload-notice">
          <AppIcon name="check" :size="15" />{{ uploadNotice }}
        </p>
      </div>
    </section>

    <section
      v-if="runningRun"
      class="surface running-card"
      :aria-busy="true"
      aria-labelledby="running-heading"
    >
      <div class="running-head">
        <span class="running-dot" aria-hidden="true" />
        <h2 id="running-heading">正在导入 {{ runningRun.fileName }}</h2>
      </div>
      <div class="running-stats">
        <span>已解析记录 {{ formatNumber(runningRun.counts?.recordsParsed ?? 0) }} 条</span>
        <span>运动 {{ formatNumber(runningRun.counts?.workoutsParsed ?? 0) }} 次</span>
        <span>活动摘要 {{ formatNumber(runningRun.counts?.summariesParsed ?? 0) }} 天</span>
      </div>
      <div class="running-bar" aria-hidden="true"><span class="running-fill" /></div>
      <p class="muted running-hint">数据量大时导入需要十几分钟，此页面每 4 秒自动刷新进度。</p>
    </section>

    <section class="surface dataset-card" aria-labelledby="dataset-heading">
      <div class="section-topline">
        <div>
          <h2 id="dataset-heading" class="section-title">当前数据集</h2>
        </div>
      </div>
      <div class="dataset-grid">
        <div class="dataset-item">
          <strong>{{ formatNumber(datasetSummary?.recordCount ?? 0) }}</strong>
          <span>健康记录</span>
        </div>
        <div class="dataset-item">
          <strong>{{ formatNumber(datasetSummary?.workoutCount ?? 0) }}</strong>
          <span>运动记录</span>
        </div>
        <div class="dataset-item">
          <strong>{{
            datasetSummary?.earliestAt ? formatTime(datasetSummary.earliestAt) : '—'
          }}</strong>
          <span>最早数据</span>
        </div>
        <div class="dataset-item">
          <strong>{{
            datasetSummary?.latestAt ? formatTime(datasetSummary.latestAt) : '—'
          }}</strong>
          <span>最新数据</span>
        </div>
      </div>
    </section>

    <section class="surface runs-card" aria-labelledby="runs-heading">
      <div class="section-topline">
        <div>
          <h2 id="runs-heading" class="section-title">导入历史</h2>
        </div>
      </div>
      <p v-if="!runs.length && !loading" class="muted runs-empty">
        还没有导入记录，先按上方步骤导出并上传一次数据吧。
      </p>
      <ul v-else class="runs-list">
        <li v-for="run in runs" :key="run.id" class="run-row" :data-status="run.status">
          <div class="run-main">
            <strong>#{{ run.id }} {{ run.fileName }}</strong>
            <span class="muted"
              >{{ formatSize(run.fileSizeBytes) }} · {{ formatTime(run.startedAt) }}</span
            >
            <span v-if="run.status === 'SUCCEEDED' && run.counts" class="muted run-counts">
              新增/更新 {{ formatNumber(run.counts.recordsAffected ?? 0) }} 条记录 · 运动
              {{ formatNumber(run.counts.workoutsParsed ?? 0) }} 次 · 轨迹
              {{ formatNumber(run.counts.routeFiles ?? 0) }} 条
            </span>
            <span v-if="run.errorMessage" class="run-error">{{ run.errorMessage }}</span>
          </div>
          <span class="run-status" :data-status="run.status">
            <AppIcon
              :name="
                run.status === 'RUNNING'
                  ? 'refresh'
                  : run.status === 'SUCCEEDED'
                    ? 'check'
                    : 'alert'
              "
              :size="14"
              :class="{ spin: run.status === 'RUNNING' }"
            />
            {{ statusText(run) }}
          </span>
        </li>
      </ul>
    </section>
  </div>
</template>

<style scoped src="./DataSyncView.css"></style>
