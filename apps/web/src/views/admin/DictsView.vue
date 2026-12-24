<template>
  <div>
    <div class="page-head">
      <div>
        <h2>方面词典</h2>
        <p class="muted">换一套方面词典就是另一个品类。改词后请到项目里点「仅分析」，按新词典重算全部评论。</p>
      </div>
      <div class="page-actions">
        <el-button v-permission="'admin:dict:edit'" text @click="openPack()">新品类</el-button>
        <el-button v-permission="'admin:dict:edit'" type="primary" @click="openAspect()">新增方面</el-button>
      </div>
    </div>

    <div class="product-section">
      <h3>品类词典</h3>
      <div class="panel">
        <el-table :data="packs" empty-text="还没有品类词典。">
          <el-table-column label="品类" min-width="120">
            <template #default="{ row }">
              {{ row.name }}
              <p class="cell-note">{{ row.code }} · {{ row.aspectCount || 0 }} 个方面</p>
            </template>
          </el-table-column>
          <el-table-column label="启用" width="100">
            <template #default="{ row }">
              <el-switch
                v-model="row.enabled"
                :active-value="1"
                :inactive-value="0"
                :disabled="!canEdit || row.code === 'lighting'"
                @change="(val) => togglePack(row, val)"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="160">
            <template #default="{ row }">
              <div class="row-actions">
                <el-button text @click="selectPack(row)">看方面</el-button>
                <el-button v-permission="'admin:dict:edit'" text @click="openPack(row)">编辑</el-button>
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <div class="product-section">
      <h3>方面 · {{ currentPackName }}</h3>
      <div class="toolbar">
        <el-select v-model="packId" placeholder="品类" style="width: 160px" @change="loadAspects">
          <el-option v-for="pack in enabledPacks" :key="pack.id" :label="pack.name" :value="pack.id" />
        </el-select>
      </div>
      <div class="panel">
        <el-table :data="rows" empty-text="这个品类还没有方面，请先新增。">
          <el-table-column label="方面" min-width="140">
            <template #default="{ row }">{{ row.name }}</template>
          </el-table-column>
          <el-table-column prop="keywords" label="匹配词" min-width="200" />
          <el-table-column label="启用" width="100">
            <template #default="{ row }">
              <el-switch
                v-model="row.enabled"
                :active-value="1"
                :inactive-value="0"
                :disabled="!canEdit"
                @change="(val) => toggleAspect(row, val)"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="100">
            <template #default="{ row }">
              <el-button v-permission="'admin:dict:edit'" text @click="openAspect(row)">编辑</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>
    </div>

    <el-dialog v-model="packVisible" :title="packForm.id ? '编辑品类' : '新品类'" width="480px">
      <el-form label-width="90px">
        <el-form-item label="名称"><el-input v-model="packForm.name" placeholder="例如家电" /></el-form-item>
        <el-form-item label="编码">
          <el-input v-model="packForm.code" :disabled="packForm.codeLocked" placeholder="例如 appliance" />
        </el-form-item>
        <el-form-item label="顺序"><el-input-number v-model="packForm.sortNo" :min="0" /></el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="packForm.enabled" :active-value="1" :inactive-value="0" :disabled="packForm.code === 'lighting'" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="packVisible = false">取消</el-button>
        <el-button type="primary" @click="savePack">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog v-model="visible" :title="form.id ? '编辑方面' : '新增方面'" width="480px">
      <el-form label-width="90px">
        <el-form-item label="品类">
          <el-select v-model="form.packId" :disabled="!!form.id" style="width: 100%">
            <el-option v-for="pack in enabledPacks" :key="pack.id" :label="pack.name" :value="pack.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="名称"><el-input v-model="form.name" /></el-form-item>
        <el-form-item label="匹配词"><el-input v-model="form.keywords" placeholder="逗号分隔，如：色温,暖光,冷光" /></el-form-item>
        <el-form-item label="顺序"><el-input-number v-model="form.sortNo" :min="0" /></el-form-item>
        <el-form-item label="启用">
          <el-switch v-model="form.enabled" :active-value="1" :inactive-value="0" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="visible = false">取消</el-button>
        <el-button type="primary" @click="saveAspect">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import http from '@/api/http'
import { useAuthStore } from '@/stores/auth'

const auth = useAuthStore()
const canEdit = computed(() => auth.has('admin:dict:edit'))
const packs = ref<any[]>([])
const rows = ref<any[]>([])
const packId = ref<number | null>(null)
const visible = ref(false)
const packVisible = ref(false)
const form = reactive<any>({ id: null, packId: null, name: '', keywords: '', sortNo: 0, enabled: 1 })
const packForm = reactive<any>({ id: null, name: '', code: '', sortNo: 0, enabled: 1, codeLocked: false })

const enabledPacks = computed(() => packs.value.filter((row) => row.enabled === 1))
const currentPackName = computed(() => {
  const hit = packs.value.find((row) => row.id === packId.value)
  return hit?.name || '—'
})

async function loadPacks() {
  const { data } = await http.get('/admin/dicts/packs')
  packs.value = data.data || []
  if (!packId.value && packs.value.length) {
    const lighting = packs.value.find((row) => row.code === 'lighting')
    packId.value = lighting?.id || packs.value[0].id
  }
}

async function loadAspects() {
  if (!packId.value) {
    rows.value = []
    return
  }
  const { data } = await http.get('/admin/dicts/aspects', { params: { packId: packId.value } })
  rows.value = data.data || []
}

function selectPack(row: any) {
  packId.value = row.id
  loadAspects()
}

function openPack(row?: any) {
  if (row) {
    Object.assign(packForm, {
      id: row.id,
      name: row.name,
      code: row.code,
      sortNo: row.sortNo || 0,
      enabled: row.enabled,
      codeLocked: row.code === 'lighting',
    })
  } else {
    Object.assign(packForm, { id: null, name: '', code: '', sortNo: packs.value.length + 1, enabled: 1, codeLocked: false })
  }
  packVisible.value = true
}

function openAspect(row?: any) {
  if (row) {
    Object.assign(form, { ...row })
  } else {
    Object.assign(form, {
      id: null,
      packId: packId.value,
      name: '',
      keywords: '',
      sortNo: 0,
      enabled: 1,
    })
  }
  visible.value = true
}

async function togglePack(row: any, enabled: number) {
  try {
    await http.put(`/admin/dicts/packs/${row.id}`, {
      name: row.name,
      code: row.code,
      sortNo: row.sortNo,
      enabled,
    })
    ElMessage.success(enabled === 1 ? '已启用' : '已停用')
    await loadPacks()
  } catch {
    row.enabled = enabled === 1 ? 0 : 1
  }
}

async function toggleAspect(row: any, enabled: number) {
  try {
    await http.put(`/admin/dicts/aspects/${row.id}`, {
      packId: row.packId || packId.value,
      name: row.name,
      keywords: row.keywords,
      sortNo: row.sortNo,
      enabled,
    })
    ElMessage.success(enabled === 1 ? '已启用' : '已停用')
  } catch {
    row.enabled = enabled === 1 ? 0 : 1
  }
}

async function savePack() {
  const payload = {
    name: packForm.name,
    code: packForm.code,
    sortNo: packForm.sortNo,
    enabled: packForm.enabled,
  }
  if (packForm.id) await http.put(`/admin/dicts/packs/${packForm.id}`, payload)
  else await http.post('/admin/dicts/packs', payload)
  ElMessage.success('已保存')
  packVisible.value = false
  await loadPacks()
  await loadAspects()
}

async function saveAspect() {
  const payload = {
    packId: form.packId || packId.value,
    name: form.name,
    keywords: form.keywords,
    sortNo: form.sortNo,
    enabled: form.enabled,
  }
  if (form.id) await http.put(`/admin/dicts/aspects/${form.id}`, payload)
  else await http.post('/admin/dicts/aspects', payload)
  ElMessage.success('已保存，请到项目里点「仅分析」')
  visible.value = false
  await loadPacks()
  await loadAspects()
}

onMounted(async () => {
  await loadPacks()
  await loadAspects()
})
</script>
