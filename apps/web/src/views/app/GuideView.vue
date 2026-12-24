<template>
  <div>
    <div class="page-head">
      <div>
        <h2>怎么用</h2>
        <p class="muted">大约 15 分钟走完一次：同步各平台 → 清洗并分析 → 选洞察月份看判断 → 生成本月洞察并导出。</p>
      </div>
    </div>

    <el-card class="block">
      <template #header>1. 登录</template>
      <p class="muted">用启动日志里打印过一次的管理员账号。分析员账号只能进工作台，看不到系统管理。</p>
    </el-card>

    <el-card class="block">
      <template #header>2. 打开或新建项目</template>
      <p class="muted">侧栏「项目」。已有「演示吸顶灯」可直接点进去；没有就点「新建项目」，主型号填「演示吸顶灯」，竞品填「星辉竞品灯」。默认灯具包，需要时可勾选家电包、个护包或海外档。</p>
      <el-button @click="router.push('/app/projects')">去项目列表</el-button>
    </el-card>

    <el-card class="block">
      <template #header>3. 同步各平台</template>
      <p class="muted">进入项目后点「同步各平台」。没有商品ID时，走侧栏「商品」，先选项目，按关键词查出编号并核对后再填入；已有详情链接可直接取出。未配数据服务或未填商品ID时写入样例（含本型号和竞品，亦可含亚马逊英文原评）；配齐后从数据服务真拉。完成后点清洗并分析。也可以导入评价表。</p>
    </el-card>

    <el-card class="block">
      <template #header>4. 清洗并分析</template>
      <p class="muted">点页头主按钮「清洗并分析」。会清洗全部评论，只分析还没有结果的新评论；没有新评论时沿用上次结果。清洗、分析、建检索都能看到完成多少，可以离开页面再回来。改过方面词典后，到「更多」里点「仅分析」，会按新词典重算全部。失败了在分析记录里点「重试」。若提示连不上分析服务，先在本机启动分析进程。</p>
    </el-card>

    <el-card class="block">
      <template #header>5. 选洞察月份，看判断与原评</template>
      <p class="muted">页头先选「洞察月份」。本月判断、舆情、爆品拆解、口碑预警、评论概览会跟着走；按月情感图点某一月也能切换。点方面条或筛选项看对应原评。评论列表可改成「按意思找」。口碑预警对照所选月与上一月，点「查看原评」核原文。</p>
    </el-card>

    <el-card class="block">
      <template #header>6. 生成本月洞察并导出</template>
      <p class="muted">选好月份后点「生成本月洞察」，或点「打开洞察」看已生成的那一份。也可走侧栏「报告」，按月份筛、按品牌型号搜。摘要和建议带原评；配了摘要模型时会改写成顾问口吻，失败仍用规则稿。右侧「问原评」跟当前洞察月份收窄原评。需要带走时导出 PDF、PPT、表格或文稿，文末有引用编号。</p>
      <el-button @click="router.push('/app/reports')">去报告列表</el-button>
    </el-card>

    <el-card class="block">
      <template #header>若出错</template>
      <p class="muted">导入失败时状态会写清哪一列没认上、丢掉了哪几行，可下载失败行。清洗分析失败会写清是分析服务没开、超时，还是没配模型已按词典，可点重试。这个月没有原评时，请先同步并完成分析，再点「生成本月洞察」。导出失败时重启后台后再试。PDF 需要本机有中文字体。</p>
    </el-card>
  </div>
</template>

<script setup lang="ts">
import { useRouter } from 'vue-router'

const router = useRouter()
</script>
