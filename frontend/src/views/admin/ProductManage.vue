<template>
  <div>
    <div class="page-header">
      <h2>商品管理</h2>
      <el-button type="primary" @click="openForm()">新增商品</el-button>
    </div>

    <div class="filter-bar">
      <el-select v-model="query.categoryId" clearable placeholder="按分类筛选" @change="handleFilter" style="width:150px">
        <el-option v-for="c in categories" :key="c.id" :label="c.name" :value="c.id" />
      </el-select>
      <el-input
        v-model="query.keyword"
        placeholder="搜索商品名称"
        clearable
        @keyup.enter="handleFilter"
        @clear="handleFilter"
        style="width:220px"
      />
    </div>

    <el-table :data="list" stripe>
      <el-table-column prop="id" label="ID" width="60" />
      <el-table-column label="图片" width="90">
        <template #default="{ row }">
          <el-image
            v-if="row.image"
            :src="row.image"
            class="prod-thumb"
            fit="cover"
          />
          <span v-else class="prod-thumb--empty">-</span>
        </template>
      </el-table-column>
      <el-table-column prop="name" label="商品名称" />
      <el-table-column prop="price" label="价格" width="100">
        <template #default="{ row }">¥{{ row.price }}</template>
      </el-table-column>
      <el-table-column label="状态" width="80">
        <template #default="{ row }">
          <el-tag :type="row.status === 1 ? 'success' : 'info'" effect="plain" size="small">
            {{ row.status === 1 ? '上架' : '下架' }}
          </el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="160" fixed="right">
        <template #default="{ row }">
          <el-button link type="primary" @click="openForm(row)">编辑</el-button>
          <el-button link type="danger" @click="handleDelete(row.id)">删除</el-button>
        </template>
      </el-table-column>
    </el-table>

    <div class="pagination-wrap">
      <el-pagination v-if="total > query.size" :total="total" :page-size="query.size"
        v-model:current-page="query.page" @current-change="loadData" layout="prev, pager, next" />
    </div>

    <el-dialog v-model="dialogVisible" :title="form.id ? '编辑商品' : '新增商品'" width="620px" destroy-on-close>
      <el-form :model="form" label-width="80px">
        <el-form-item label="分类">
          <el-select v-model="form.categoryId" placeholder="请选择分类" style="width:100%">
            <el-option v-for="c in categories" :key="c.id" :label="c.name" :value="c.id" />
          </el-select>
        </el-form-item>
        <el-form-item label="名称"><el-input v-model="form.name" maxlength="100" placeholder="请输入商品名称" /></el-form-item>
        <el-form-item label="图片">
          <div class="prod-upload-wrap">
            <el-upload
              class="prod-upload"
              :http-request="handleUpload"
              :disabled="uploading || saving"
              :before-upload="beforeUpload"
              :show-file-list="false"
              accept=".jpg,.jpeg,.png,.gif,.webp,image/jpeg,image/png,image/gif,image/webp"
            >
              <div class="upload-box" :class="{ 'is-uploading': uploading }">
                <el-image
                  v-if="form.image"
                  :key="form.image"
                  :src="form.image"
                  :preview-disabled="true"
                  class="upload-box__img"
                  fit="cover"
                />
                <div v-else class="upload-placeholder">
                  <el-icon :size="24"><UploadFilled /></el-icon>
                  <span>点击上传图片</span>
                </div>
                <div v-if="form.image && !uploading" class="upload-box__mask">点击替换</div>
                <div v-if="uploading" class="upload-box__loading">上传中…</div>
              </div>
            </el-upload>
            <div class="upload-meta">
              <el-button
                v-if="form.image && !uploading"
                link
                type="danger"
                size="small"
                @click="form.image = ''"
              >清除图片</el-button>
              <p class="upload-tip">支持 JPG / PNG / GIF / WEBP，单张不超过 5MB</p>
            </div>
          </div>
        </el-form-item>
        <el-form-item label="价格"><el-input-number v-model="form.price" :min="0" :precision="2" style="width:100%" /></el-form-item>
        <el-form-item label="描述"><el-input v-model="form.description" type="textarea" :rows="3" placeholder="请输入商品描述" /></el-form-item>
        <el-form-item label="状态"><el-switch v-model="form.status" :active-value="1" :inactive-value="0" active-text="上架" inactive-text="下架" /></el-form-item>

        <el-divider content-position="left">规格配置</el-divider>
        <div v-for="(group, type) in specGroups" :key="type" class="spec-section">
          <div class="spec-type-title">{{ specLabels[type] || type }}</div>
          <div v-for="(spec, i) in group" :key="i" class="spec-row">
            <el-input v-model="spec.specName" maxlength="50" placeholder="请输入规格名称" style="width:150px" />
            <el-input-number v-model="spec.priceDiff" :min="0" :precision="2" placeholder="加价" size="small" />
            <el-button link type="danger" @click="removeSpec(type, i)">删除</el-button>
          </div>
          <el-button size="small" @click="addSpec(type)">+ 添加{{ specLabels[type] || type }}</el-button>
        </div>
        <div class="spec-actions">
          <el-button size="small" @click="addSpecGroup('cup_size')">+ 杯型</el-button>
          <el-button size="small" @click="addSpecGroup('sweetness')">+ 糖度</el-button>
          <el-button size="small" @click="addSpecGroup('ice')">+ 冰度</el-button>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="uploading" @click="handleSave">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ref, reactive, computed, shallowRef, onMounted } from 'vue'
import { adminGetProducts, adminCreateProduct, adminUpdateProduct, adminDeleteProduct, adminGetCategories, adminGetProduct, adminUpload } from '@/api'
import { validateImageFile } from '@/utils/upload'
import { ElMessage, ElMessageBox } from 'element-plus'
import { UploadFilled } from '@element-plus/icons-vue'

const list = ref([])
const total = ref(0)
const categories = ref([])
const dialogVisible = ref(false)
const saving = ref(false)
const uploadingForm = shallowRef(null)
const uploading = computed(() => uploadingForm.value === form.value)
const query = reactive({ categoryId: null, keyword: '', page: 1, size: 10 })
const form = ref({ categoryId: null, name: '', image: '', price: 0, description: '', status: 1, specs: [] })
const specGroups = ref({})
const specLabels = { cup_size: '杯型', sweetness: '糖度', ice: '冰度' }

onMounted(async () => {
  try {
    categories.value = (await adminGetCategories()).data || []
  } catch (e) {
    ElMessage.error(e.message || '加载分类失败')
  }
  loadData()
})

function handleFilter() {
  query.page = 1
  loadData()
}

async function loadData() {
  try {
    const res = await adminGetProducts(query)
    list.value = res.data.records || []
    total.value = res.data.total || 0
  } catch (e) {
    ElMessage.error(e.message || '加载商品失败')
  }
}

function beforeUpload(file) {
  const err = validateImageFile(file)
  if (err) {
    ElMessage.error(err)
    return false
  }
  return true
}

async function handleUpload({ file }) {
  if (uploading.value || saving.value) return
  const target = form.value
  uploadingForm.value = target
  try {
    const { data } = await adminUpload(file)
    if (!dialogVisible.value || form.value !== target) return
    target.image = data
    ElMessage.success('上传成功')
  } catch (e) {
    if (!dialogVisible.value || form.value !== target) return
    ElMessage.error(e.message || '上传失败，请稍后重试')
  } finally {
    if (uploadingForm.value === target) uploadingForm.value = null
  }
}

async function openForm(row) {
  if (row) {
    try {
      const p = (await adminGetProduct(row.id)).data
      form.value = {
        id: p.id,
        categoryId: p.categoryId,
        name: p.name,
        image: p.image || '',
        price: Number(p.price ?? 0),
        description: p.description ?? '',
        status: p.status,
      }
      const normalized = {}
      for (const [type, group] of Object.entries(p.specs || {})) {
        normalized[type] = group.map((s) => ({
          id: s.id,
          specType: s.specType || type,
          specName: s.specName ?? '',
          priceDiff: Number(s.priceDiff ?? 0),
        }))
      }
      specGroups.value = normalized
    } catch (e) {
      ElMessage.error(e.message || '加载商品详情失败')
      return
    }
  } else {
    form.value = { categoryId: categories.value[0]?.id, name: '', image: '', price: 0, description: '', status: 1 }
    specGroups.value = {}
  }
  dialogVisible.value = true
}

function addSpecGroup(type) { if (!specGroups.value[type]) specGroups.value[type] = []; specGroups.value[type].push({ specType: type, specName: '', priceDiff: 0 }) }
function addSpec(type) { specGroups.value[type].push({ specType: type, specName: '', priceDiff: 0 }) }
function removeSpec(type, i) { specGroups.value[type].splice(i, 1); if (!specGroups.value[type].length) delete specGroups.value[type] }

async function handleSave() {
  if (uploading.value || saving.value) return
  if (!form.value.categoryId) {
    ElMessage.warning('请选择分类')
    return
  }
  const name = (form.value.name || '').trim()
  if (!name) {
    ElMessage.warning('请输入商品名称')
    return
  }
  if (form.value.price == null || Number(form.value.price) < 0) {
    ElMessage.warning('请输入有效价格')
    return
  }
  const specs = []
  for (const [type, group] of Object.entries(specGroups.value)) {
    for (const s of group) {
      const specName = (s.specName || '').trim()
      if (!specName) continue
      specs.push({
        ...(s.id != null ? { id: s.id } : {}),
        specType: s.specType || type,
        specName,
        priceDiff: Number(s.priceDiff ?? 0),
      })
    }
  }
  saving.value = true
  try {
    const payload = { ...form.value, name, specs }
    form.value.id ? await adminUpdateProduct(form.value.id, payload) : await adminCreateProduct(payload)
    ElMessage.success('保存成功')
    dialogVisible.value = false
    loadData()
  } catch (e) {
    ElMessage.error(e.message || '保存失败')
  } finally {
    saving.value = false
  }
}

async function handleDelete(id) {
  try {
    await ElMessageBox.confirm('确定要删除该商品吗？', '提示', { type: 'warning' })
  } catch {
    return
  }
  try {
    await adminDeleteProduct(id)
    ElMessage.success('删除成功')
    loadData()
  } catch (e) {
    ElMessage.error(e.message || '删除失败')
  }
}
</script>

<style scoped>
.page-header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 20px; }
.page-header h2 { margin: 0; font-size: 20px; font-weight: 600; color: var(--text-primary); }
.filter-bar { display: flex; gap: 12px; margin-bottom: 16px; }
.pagination-wrap { display: flex; justify-content: flex-end; margin-top: 16px; }
.spec-section { margin-bottom: 16px; }
.spec-type-title { font-weight: 600; font-size: 14px; margin-bottom: 8px; color: var(--text-primary); }
.spec-row { display: flex; gap: 8px; align-items: center; margin-bottom: 8px; }
.spec-actions { display: flex; gap: 8px; margin-top: 12px; }
.prod-thumb { width: 52px; height: 52px; border-radius: 6px; display: block; }
.prod-thumb--empty { color: var(--tea-text-3, #909399); }
.prod-upload-wrap { display: flex; align-items: flex-end; gap: 14px; }
.prod-upload :deep(.el-upload) { display: block; }
.upload-box {
  position: relative;
  width: 112px;
  height: 112px;
  border-radius: 8px;
  overflow: hidden;
  cursor: pointer;
}
.upload-box__img { width: 112px; height: 112px; display: block; }
.upload-box__mask {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(0, 0, 0, 0.45);
  color: #fff;
  font-size: 13px;
  opacity: 0;
  transition: opacity 0.2s;
}
.upload-box:hover .upload-box__mask { opacity: 1; }
.upload-box.is-uploading { pointer-events: none; }
.upload-box__loading {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(255, 255, 255, 0.85);
  color: var(--text-primary);
  font-size: 13px;
}
.upload-placeholder {
  width: 112px;
  height: 112px;
  border: 2px dashed var(--border-color);
  border-radius: 8px;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  color: #909399;
  font-size: 12px;
  cursor: pointer;
  transition: all 0.2s;
}
.upload-placeholder:hover { border-color: var(--primary-color); color: var(--primary-color); }
.upload-meta { display: flex; flex-direction: column; align-items: flex-start; gap: 4px; }
.upload-tip { margin: 0; font-size: 12px; color: var(--tea-text-3, #909399); line-height: 1.5; }
</style>
