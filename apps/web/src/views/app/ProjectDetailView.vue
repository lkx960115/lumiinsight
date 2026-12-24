<template>
  <div v-if="project">
    <div class="page-head">
      <div>
        <h2>{{ project.name }}</h2>
        <p class="muted">
          {{ project.brand }} {{ project.mainModel }} · {{ deliveryLabel(project.delivery) }} · 评论 {{ project.reviewCount }} 条{{ competitorNote }}
          <template v-if="latestReport && reportMonth"> · {{ formatMonth(reportMonth) }}洞察已生成，可打开</template>
          <template v-else-if="!reportMonths.length"> · 还没有带时间的评论，请先同步或导入后再选洞察月份</template>
        </p>
      </div>
      <div class="page-actions">
        <el-button text @click="load">刷新</el-button>
        <el-select
          v-model="reportMonth"
          placeholder="洞察月份"
          style="width: 140px"
          :disabled="busy || !reportMonths.length"
          @change="onReportMonthChange"
        >
          <el-option v-for="m in reportMonths" :key="m" :label="formatMonth(m)" :value="m" />
        </el-select>
        <el-button
          v-if="latestReport && reportMonth"
          type="primary"
          :disabled="busy"
          @click="openInsight"
        >打开洞察</el-button>
        <el-button
          v-else
          v-permission="'report:generate'"
          type="primary"
          :disabled="busy || !reportMonths.length || !reportMonth"
          @click="generateReport"
        >生成本月洞察</el-button>
        <el-button v-if="latestReport && reportMonth" v-permission="'report:generate'" text :disabled="busy" @click="generateReport">重新生成</el-button>
        <el-button v-else text :disabled="!reportMonth" @click="openInsight">打开洞察</el-button>
        <el-dropdown @command="onMoreCommand">
          <el-button text>更多</el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item v-permission="'pipeline:execute'" command="clean">仅清洗</el-dropdown-item>
              <el-dropdown-item v-permission="'pipeline:execute'" command="analyze">仅分析</el-dropdown-item>
              <el-dropdown-item v-permission="'pipeline:execute'" command="run">清洗并分析</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
        <el-button text @click="router.push('/app/projects')">返回列表</el-button>
      </div>
    </div>

    <div v-if="runningJob" class="run-banner is-running">
      <div>
        <strong>正在处理</strong>
        <p>{{ jobTypeLabel(runningJob.type) }}进行中（{{ jobStatusLabel(runningJob.status) }}）{{ runningNote ? '，' + runningNote : '' }}。可以离开此页，稍后再回来看结果。</p>
      </div>
    </div>
    <div v-else-if="latestFailed" class="run-banner is-failed">
      <div>
        <strong>上次没有完成</strong>
        <p>{{ latestFailedNote }}</p>
      </div>
      <el-button v-permission="'pipeline:execute'" :disabled="busy" @click="retryJob(latestFailed.id)">重试</el-button>
    </div>

    <el-card class="block">
      <template #header>本月判断</template>
      <p class="muted">打开先看这一屏：先定本月改哪一类，再看怎么动、依据是什么。点问题或信号会换主标题与原话。</p>
      <div v-loading="briefLoading">
        <template v-if="picked">
          <div class="brief-dash">
            <section class="brief-step brief-step-verdict">
              <p class="brief-step-tag">① 本月结论</p>
              <h3 class="brief-hero">{{ heroTitle }}</h3>
              <div class="brief-chips">
                <span v-if="brief?.monthLabel" class="brief-chip">{{ brief.monthLabel }}</span>
                <span class="brief-chip">有效评论 {{ brief?.counted || 0 }}</span>
                <span class="brief-chip is-neg">负向 {{ brief?.negPercent ?? 0 }}%</span>
                <span class="brief-chip">{{ briefModeLabel }}</span>
              </div>
              <p v-if="picked.quote" class="brief-hero-quote">「{{ picked.quote }}」</p>
              <p v-else class="muted">这条还没有可挂的原评。</p>
              <div class="row-actions">
                <el-button text :disabled="!hasEvidence(picked)" @click="openPickEvidence(picked)">查看原评</el-button>
                <span class="cell-note">{{ pickedLabel }} · {{ briefModeNote }}</span>
              </div>
            </section>

            <section class="brief-step brief-step-action">
              <p class="brief-step-tag">② 所以呢 · 可排期</p>
              <template v-if="topImprovements.length">
                <div v-for="item in topImprovements" :key="item.key" class="brief-action">
                  <div class="brief-action-main">
                    <p>
                      <span class="improve-pri" :data-level="item.priority">【{{ item.priorityLabel }}】</span>
                      {{ item.aspect }} · {{ item.name }}
                      <em>{{ item.count }} 条</em>
                    </p>
                    <p class="cell-note">建议：{{ item.action }}</p>
                  </div>
                  <div class="row-actions">
                    <el-button text :disabled="!(item.evidences && item.evidences.length)" @click="openImprove(item)">查看原评</el-button>
                  </div>
                </div>
              </template>
              <div v-else class="brief-fallback">
                <p v-if="briefClustered">还没有可排期的改进项。</p>
                <p v-else-if="latestReport">本月洞察已生成，但差评未收成可排期类（样本少或表述单一时常如此）。可打开洞察查看，或重新生成再试。</p>
                <p v-else>本月还没归并。生成后会出现差评归并类和可排期改进项。</p>
                <div v-if="!briefClustered && latestReport" class="row-actions">
                  <el-button text @click="openInsight">打开洞察 →</el-button>
                  <el-button text :disabled="busy || !reportMonth" @click="generateReport">重新生成</el-button>
                </div>
                <el-button v-else-if="!briefClustered" text :disabled="busy || !reportMonth" @click="generateReport">生成本月洞察 →</el-button>
              </div>
            </section>

            <section class="brief-step">
              <div class="brief-why-head">
                <p class="brief-step-tag">③ 为什么 · {{ briefModeLabel }}</p>
                <el-button v-if="lampAvailable" text @click="lampOpen = !lampOpen">
                  {{ lampOpen ? '收起产品热点' : '显示产品热点' }}
                </el-button>
              </div>
              <div class="brief-dash-main" :class="{ 'has-lamp': showLampHotspot }">
                <div v-if="showLampHotspot" class="brief-lamp-pair">
                  <LampHotspot
                    :issues="brief?.issues || []"
                    :active-key="briefKey || picked?.key"
                    :active-aspect="picked?.aspect"
                    @pick="pickBrief"
                  />
                  <div class="brief-rank">
                    <button
                      v-for="item in brief?.issues || []"
                      :key="item.key"
                      type="button"
                      class="brief-issue"
                      :class="{ 'is-on': issueCardOn(item) }"
                      @click="pickBrief(item)"
                    >
                      <b>{{ item.name }}</b>
                      <div class="brief-issue-body">
                        <div class="brief-track" aria-hidden="true">
                          <i :style="{ width: issueBarWidth(item.count) }" />
                        </div>
                        <span v-if="item.reason" class="brief-reason">{{ item.reason }}</span>
                      </div>
                      <em>{{ item.count }} 条</em>
                    </button>
                    <p v-if="!(brief?.issues || []).length" class="muted">还没有成类的问题。请先清洗并分析，或生成本月洞察做归并。</p>
                  </div>
                </div>
                <div v-else class="brief-rank">
                  <button
                    v-for="item in brief?.issues || []"
                    :key="item.key"
                    type="button"
                    class="brief-issue"
                    :class="{ 'is-on': issueCardOn(item) }"
                    @click="pickBrief(item)"
                  >
                    <b>{{ item.name }}</b>
                    <div class="brief-issue-body">
                      <div class="brief-track" aria-hidden="true">
                        <i :style="{ width: issueBarWidth(item.count) }" />
                      </div>
                      <span v-if="item.reason" class="brief-reason">{{ item.reason }}</span>
                    </div>
                    <em>{{ item.count }} 条</em>
                  </button>
                  <p v-if="!(brief?.issues || []).length" class="muted">还没有成类的问题。请先清洗并分析，或生成本月洞察做归并。</p>
                </div>
                <div class="brief-sigs">
                  <button
                    v-for="item in brief?.signals || []"
                    :key="item.key"
                    type="button"
                    class="brief-sig"
                    :class="{ 'is-on': item.key === briefKey }"
                    @click="pickBrief(item)"
                  >
                    <span class="brief-sig-tag">{{ item.name }}</span>
                    <strong class="brief-sig-title" :title="item.title">{{ signalShort(item.title) }}</strong>
                  </button>
                </div>
              </div>
              <div v-if="(brief?.platforms || []).length" class="brief-plats">
                <div v-for="item in brief.platforms" :key="item.platform" class="brief-plat">
                  <span>{{ platformLabel(item.platform) }}</span>
                  <strong>{{ item.count }}</strong>
                  <div class="brief-track" aria-hidden="true">
                    <i :style="{ width: platformBarWidth(item.count) }" />
                  </div>
                </div>
              </div>
            </section>
          </div>
        </template>
        <p v-else-if="!briefLoading" class="muted">还没有能改品的判断。请先同步评价并完成清洗并分析。</p>
      </div>
    </el-card>

    <el-card class="block">
      <template #header>舆情</template>
      <p class="muted">按月看声量与突发。点某个月，上面的本月判断会跟着换；点「查看原评」可回到当月原话。明细收在下面，不重复上面的结论。</p>
      <div v-loading="moodLoading">
        <template v-if="moodPoint">
          <div class="mood-strip">
            <button
              v-for="row in mood?.points || []"
              :key="row.key"
              type="button"
              class="mood-point"
              :class="{ 'is-on': row.key === moodKey }"
              @click="pickMood(row)"
            >
              <span class="mood-point-label">{{ row.label }}</span>
              <div class="brief-track" aria-hidden="true">
                <i :style="{ width: moodBarWidth(row.volume) }" />
              </div>
              <span class="mood-point-num">声量 {{ row.volume }} · 负向 {{ row.neg }}</span>
              <span v-if="row.burst" class="cell-note">突发</span>
              <span v-if="row.key === moodKey" class="cell-note">当前洞察月</span>
            </button>
          </div>
          <el-collapse v-model="moodOpen" class="mt">
            <el-collapse-item title="按月明细" name="detail">
              <el-table
                v-if="moodOpen.includes('detail')"
                :data="mood?.points || []"
                highlight-current-row
                empty-text="还没有带时间的评论。同步或导入后再看。"
                @row-click="pickMood"
              >
                <el-table-column label="月份" min-width="110">
                  <template #default="{ row }">
                    {{ row.label }}
                    <p v-if="row.key === moodKey" class="cell-note">当前洞察月</p>
                  </template>
                </el-table-column>
                <el-table-column label="声量" width="88">
                  <template #default="{ row }">{{ row.volume }}</template>
                </el-table-column>
                <el-table-column label="负向" width="88">
                  <template #default="{ row }">{{ row.neg }}</template>
                </el-table-column>
                <el-table-column label="变化" min-width="120">
                  <template #default="{ row }">
                    <span v-if="row.burst" class="brief-burst">突发</span>
                    <span v-else class="muted">平稳</span>
                  </template>
                </el-table-column>
                <el-table-column label="操作" width="110">
                  <template #default="{ row }">
                    <div class="row-actions">
                      <el-button text :disabled="!(row.quotes && row.quotes.length)" @click.stop="openMood(row)">查看原评</el-button>
                    </div>
                  </template>
                </el-table-column>
              </el-table>
            </el-collapse-item>
          </el-collapse>
        </template>
        <p v-else-if="!moodLoading" class="muted">{{ mood?.message || '还没有舆情可看。请先同步评价并完成清洗并分析。' }}</p>
      </div>
    </el-card>

    <el-card class="block">
      <template #header>口碑预警</template>
      <p class="muted">跟页头「洞察月份」联动：对照所选月和上一月。方面负向突然变多、新出现的槽点、有效评论明显变少，会出现在这里。每次对照的结论和原评会留在本项目，方便复盘。没有评论时间时无法对照。</p>
      <div v-loading="alertsLoading">
        <p v-if="!alertsLoading && !alerts.length" class="muted">最近没有需要盯的变化。请先同步评价并完成清洗并分析。</p>
        <div v-for="item in alerts" :key="(item.kind || 'neg_spike') + ':' + (item.aspect || '') + ':' + (item.recentLabel || '')" class="report-claim">
          <p>{{ item.summary }}</p>
          <div class="row-actions">
            <el-button v-if="item.evidences?.length" text @click="openAlert(item)">查看原评</el-button>
          </div>
        </div>
      </div>
    </el-card>

    <el-card class="block">
      <template #header>爆品拆解</template>
      <p class="muted">跟页头「洞察月份」联动。选一个竞品，按方面看它靠什么卖、本品缺哪几句原话。名称要和评论里的商品名对得上。</p>
      <div v-if="competitorNames.length" class="toolbar">
        <el-select v-model="hitRival" placeholder="选择竞品" style="width: 220px" @change="loadHit">
          <el-option v-for="name in competitorNames" :key="name" :label="name" :value="name" />
        </el-select>
        <el-button v-permission="'project:edit'" text @click="openEdit">编辑竞品</el-button>
      </div>
      <div v-else class="row-actions">
        <el-button v-permission="'project:edit'" text @click="openEdit">填写竞品</el-button>
      </div>
      <div v-loading="hitLoading">
        <template v-if="hit?.headline">
          <h3 class="brief-title">{{ hit.headline }}</h3>
          <p v-if="hit.rivalQuote" class="brief-quote">{{ hit.rival }}：「{{ hit.rivalQuote }}」</p>
          <p v-if="hit.ownQuote" class="brief-quote">本品：「{{ hit.ownQuote }}」</p>
          <el-table :data="hit.aspects || []" class="mt" empty-text="这个竞品还没有可拆的方面。请先清洗并分析。">
            <el-table-column label="方面" min-width="100">
              <template #default="{ row }">{{ row.aspect }}</template>
            </el-table-column>
            <el-table-column label="竞品靠什么卖" min-width="220">
              <template #default="{ row }">
                <template v-if="row.rivalPos > 0 && row.rivalQuote">
                  正向 {{ row.rivalPos }} 条
                  <p class="cell-note">「{{ row.rivalQuote }}」</p>
                </template>
                <span v-else class="muted">还没有卖点原话</span>
              </template>
            </el-table-column>
            <el-table-column label="本品缺的原话" min-width="220">
              <template #default="{ row }">
                <template v-if="row.ownNeg > 0 && row.ownQuote">
                  负向 {{ row.ownNeg }} 条
                  <p class="cell-note">「{{ row.ownQuote }}」</p>
                </template>
                <span v-else class="muted">{{ row.gap ? '还缺能对上的原话' : '这一面还没有差评' }}</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="110">
              <template #default="{ row }">
                <div class="row-actions">
                  <el-button text :disabled="!row.rivalQuote && !row.ownQuote" @click="openHit(row)">查看原评</el-button>
                </div>
              </template>
            </el-table-column>
          </el-table>
        </template>
        <template v-else-if="!hitLoading">
          <p class="muted">{{ hit?.message || '还没有竞品可拆。填写竞品并导入对应评论后，再点清洗并分析。' }}</p>
          <div v-if="competitorNames.length" class="row-actions">
            <el-button v-permission="'project:edit'" text @click="openEdit">改竞品名称</el-button>
            <el-button v-permission="'import:execute'" text :disabled="busy" @click="syncAll">同步各平台</el-button>
          </div>
        </template>
      </div>
    </el-card>

    <el-card class="block">
      <template #header>评论概览</template>
      <p class="muted">已导入是写进来的全部评论，有效评论是清洗后留下的，和列表上的评论条数一致。后面两个数跟页头「洞察月份」走，只看该月。按月只展示有声量的月份，点月份切换洞察月；点方面条可看对应原评。</p>
      <OverviewCharts
        :overview="overview"
        :selected-month="reportMonth"
        @select-aspect="onSelectAspect"
        @select-month="pickOverviewMonth"
      />
    </el-card>

    <el-card class="block">
      <template #header>店铺同步</template>
      <p class="muted">{{ syncHint }}</p>
      <div class="toolbar">
        <el-upload :show-file-list="false" :http-request="upload" accept=".xlsx,.xls,.csv">
          <el-button v-permission="'import:execute'" text>导入文件</el-button>
        </el-upload>
        <el-button v-permission="'import:execute'" :disabled="busy" @click="syncAll">同步各平台</el-button>
        <el-button text @click="router.push({ path: '/app/products', query: { project: String(id) } })">查找商品ID</el-button>
      </div>
      <el-table :data="shops" class="mt" empty-text="还没有店铺。保存项目后再回来。">
        <el-table-column label="平台" min-width="88">
          <template #default="{ row }">{{ platformLabel(row.platform) }}</template>
        </el-table-column>
        <el-table-column label="店铺" min-width="180">
          <template #default="{ row }">{{ row.shopName }}</template>
        </el-table-column>
        <el-table-column label="状态" min-width="220">
          <template #default="{ row }">
            <span class="status-text" :class="{ 'is-ok': row.status === 'READY', 'is-bad': row.status === 'FAILED' }">
              {{ shopStatusLabel(row) }}
            </span>
            <p v-if="shopNote(row)" class="cell-note">{{ shopNote(row) }}</p>
          </template>
        </el-table-column>
        <el-table-column label="时间" width="168">
          <template #default="{ row }">{{ formatClock(row.lastSyncedAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="88">
          <template #default="{ row }">
            <el-button v-permission="'import:execute'" text :disabled="busy" @click="syncOne(row.platform)">同步</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-table :data="jobs.records" class="mt" empty-text="还没有同步记录。">
        <el-table-column label="来源" min-width="180">
          <template #default="{ row }">{{ row.filename }}</template>
        </el-table-column>
        <el-table-column label="状态" min-width="200">
          <template #default="{ row }">
            <span class="status-text" :class="{ 'is-ok': row.status === 'READY', 'is-bad': row.status === 'FAILED' }">
              {{ jobStatusLabel(row.status) }}
            </span>
            <p v-if="importRemark(row) !== '—'" class="cell-note">{{ importRemark(row) }}</p>
          </template>
        </el-table-column>
        <el-table-column label="时间" width="168">
          <template #default="{ row }">{{ formatClock(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="180">
          <template #default="{ row }">
            <el-button v-if="row.errorObjectKey" text @click="downloadErrors(row.id)">下载失败行</el-button>
            <el-button
              v-if="Number(row.successRows) > 0"
              v-permission="'pipeline:execute'"
              text
              :disabled="busy"
              @click="triggerRun"
            >
              清洗并分析
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card class="block">
      <template #header>分析流水线</template>
      <p class="muted">同步完成后可一键清洗并分析。会清洗全部评论，只分析还没有结果的新评论。改过方面词典后，到「更多」里点「仅分析」，会按新词典重算全部。失败时状态下方会写清是分析服务没开、超时，还是没配模型已按词典，可点重试。点开评论左侧箭头可看方面-情感-原因和置信度。方面名必须落在词典或「其它」。</p>
      <el-table :data="pipeline.records" class="mt" empty-text="还没有分析记录。">
        <el-table-column label="类型" min-width="120">
          <template #default="{ row }">{{ jobTypeLabel(row.type) }}</template>
        </el-table-column>
        <el-table-column label="状态" min-width="220">
          <template #default="{ row }">
            <span class="status-text" :class="{ 'is-ok': row.status === 'READY', 'is-bad': row.status === 'FAILED' }">
              {{ jobStatusLabel(row.status) }}
            </span>
            <p v-if="pipelineRemark(row.message) !== '—'" class="cell-note">{{ pipelineRemark(row.message) }}</p>
          </template>
        </el-table-column>
        <el-table-column label="时间" width="168">
          <template #default="{ row }">{{ formatClock(row.createdAt) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="88">
          <template #default="{ row }">
            <el-button
              v-if="row.status === 'FAILED'"
              v-permission="'pipeline:execute'"
              text
              :disabled="busy"
              @click="retryJob(row.id)"
            >
              重试
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <el-card class="block">
      <template #header>评论列表</template>
      <p class="muted">时间、平台、情感、本品或竞品、方面和说法可以一次叠上，结果仍是原评。</p>
      <div class="toolbar">
        <el-select v-model="month" clearable placeholder="全部月份" style="width: 140px" @change="searchReviews">
          <el-option v-for="item in monthOptions" :key="item.value" :label="item.label" :value="item.value" />
        </el-select>
        <el-select v-model="platform" clearable placeholder="全部平台" style="width: 140px" @change="searchReviews">
          <el-option label="小红书" value="xiaohongshu" />
          <el-option label="京东" value="jd" />
          <el-option label="淘宝" value="taobao" />
          <el-option label="抖音" value="douyin" />
          <el-option label="亚马逊" value="amazon" />
        </el-select>
        <el-select v-model="sentiment" clearable placeholder="全部情感" style="width: 120px" @change="searchReviews">
          <el-option label="正向" value="pos" />
          <el-option label="负向" value="neg" />
          <el-option label="中性" value="neu" />
        </el-select>
        <el-select v-model="party" clearable placeholder="全部商品" style="width: 160px" @change="searchReviews">
          <el-option label="本品" value="own" />
          <el-option v-for="name in competitorNames" :key="name" :label="name" :value="name" />
        </el-select>
        <el-select v-model="aspect" clearable placeholder="全部方面" style="width: 140px" @change="searchReviews">
          <el-option v-for="item in overview?.aspects || []" :key="item.name" :label="item.name" :value="item.name" />
        </el-select>
        <el-select v-model="searchMode" style="width: 120px" @change="searchReviews">
          <el-option label="搜原文" value="text" />
          <el-option label="按意思找" value="meaning" />
        </el-select>
        <el-input
          v-model="keyword"
          clearable
          :placeholder="searchMode === 'meaning' ? '例如安装麻烦、色温偏冷' : '搜索原文'"
          style="width: 220px"
          @keyup.enter="searchReviews"
        />
        <el-button @click="searchReviews">查询</el-button>
        <el-button text @click="resetReviews">重置</el-button>
      </div>
      <el-table :data="reviews.records" v-loading="reviewsLoading" :empty-text="reviewEmptyText">
        <el-table-column type="expand">
          <template #default="{ row }">
            <div v-if="row.aspects?.length" class="aspect-detail">
              <div v-for="item in row.aspects" :key="item.name" class="aspect-line">
                <el-tag size="small" :type="sentimentType(item.sentiment)">{{ sentimentLabel(item.sentiment) }}</el-tag>
                <strong>{{ item.name }}</strong>
                <span>{{ item.reason || '—' }}</span>
                <span class="muted">置信度 {{ confText(item.confidence) }}</span>
              </div>
            </div>
            <p v-else class="muted">尚未分析。导入后点「清洗并分析」。展开本行可看方面、情感、原因和置信度。</p>
            <p v-if="cleanTagList(row).length || row.cleanReason || row.likeCount" class="muted">
              <template v-if="cleanTagList(row).length">清洗 {{ cleanTagList(row).map(tagLabel).join('、') }}</template>
              <template v-if="row.cleanReason"> · {{ row.cleanReason }}</template>
              <template v-if="row.likeCount"> · 点赞 {{ row.likeCount }}</template>
            </p>
          </template>
        </el-table-column>
        <el-table-column label="评论" min-width="280" show-overflow-tooltip>
          <template #default="{ row }">{{ row.content }}</template>
        </el-table-column>
        <el-table-column label="平台" min-width="160">
          <template #default="{ row }">
            <div>{{ platformLabel(row.platform) }}</div>
            <p v-if="aspectDisplay(row).length" class="cell-note">{{ aspectDisplay(row).map((item) => item.name).join('、') }}</p>
          </template>
        </el-table-column>
        <el-table-column label="情感" width="88">
          <template #default="{ row }">
            <span v-if="row.sentiment" class="status-text" :class="{ 'is-ok': row.sentiment === 'pos', 'is-bad': row.sentiment === 'neg' }">
              {{ sentimentLabel(row.sentiment) }}
            </span>
            <span v-else class="muted">—</span>
          </template>
        </el-table-column>
        <el-table-column label="时间" width="168">
          <template #default="{ row }">{{ formatDateTime(row.reviewTime) }}</template>
        </el-table-column>
      </el-table>
      <el-pagination
        v-if="searchMode !== 'meaning'"
        class="pager"
        background
        hide-on-single-page
        layout="total, prev, pager, next"
        :page-size="10"
        :total="reviews.total"
        v-model:current-page="reviewPage"
        @current-change="loadReviews"
      />
    </el-card>

    <el-drawer v-model="alertDrawer" title="对应原评" size="480px">
      <div v-if="alertEvidences.length" class="report-evidence-list">
        <div v-for="item in alertEvidences" :key="item.id" class="report-evidence-item">
          <p class="muted">{{ evidenceMeta(item) }}</p>
          <p class="report-quote">{{ item.content || item.quote || '—' }}</p>
        </div>
      </div>
      <p v-else class="muted">对应原评已不存在。</p>
    </el-drawer>

    <el-dialog v-model="editVisible" title="编辑项目" width="560px">
      <el-form label-width="100px">
        <el-form-item label="名称"><el-input v-model="form.name" /></el-form-item>
        <el-form-item label="品类">
          <el-select v-model="form.aspectPackId" placeholder="选方面词典品类" style="width: 100%">
            <el-option
              v-for="pack in allowedPacks"
              :key="pack.id"
              :label="pack.name"
              :value="pack.id"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="交付档">
          <el-checkbox v-model="form.delivery.lighting" disabled>灯具包</el-checkbox>
          <el-checkbox v-model="form.delivery.appliance">家电包</el-checkbox>
          <el-checkbox v-model="form.delivery.personalCare">个护包</el-checkbox>
          <el-checkbox v-model="form.delivery.overseas" @change="onOverseasChange">海外档</el-checkbox>
        </el-form-item>
        <el-form-item label="品牌"><el-input v-model="form.brand" /></el-form-item>
        <el-form-item label="主型号"><el-input v-model="form.mainModel" placeholder="例如演示吸顶灯" /></el-form-item>
        <el-form-item label="竞品"><el-input v-model="competitorsText" placeholder="例如星辉竞品灯" /></el-form-item>
        <el-form-item label="关键词"><el-input v-model="keywordsText" placeholder="逗号分隔" /></el-form-item>
        <el-form-item label="平台">
          <el-checkbox-group v-model="form.platforms" @change="onPlatformsChange">
            <el-checkbox label="xiaohongshu">小红书</el-checkbox>
            <el-checkbox label="jd">京东</el-checkbox>
            <el-checkbox label="taobao">淘宝</el-checkbox>
            <el-checkbox label="douyin">抖音</el-checkbox>
            <el-checkbox label="amazon">亚马逊</el-checkbox>
          </el-checkbox-group>
        </el-form-item>
        <el-form-item label="商品ID">
          <el-button text @click="editVisible = false; router.push({ path: '/app/products', query: { project: String(id) } })">查找商品ID</el-button>
        </el-form-item>
        <el-form-item label="京东商品ID"><el-input v-model="form.channelProducts.jd" placeholder="数据服务用，可空" /></el-form-item>
        <el-form-item label="淘宝商品ID"><el-input v-model="form.channelProducts.taobao" placeholder="数据服务用，可空" /></el-form-item>
        <el-form-item label="抖音商品ID"><el-input v-model="form.channelProducts.douyin" placeholder="数据服务用，可空" /></el-form-item>
        <el-form-item label="小红书商品ID"><el-input v-model="form.channelProducts.xiaohongshu" placeholder="数据服务用，可空" /></el-form-item>
        <el-form-item v-if="overseasOn" label="亚马逊商品ID"><el-input v-model="form.channelProducts.amazon" placeholder="数据服务用，可空" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" @click="saveProject">保存</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import type { UploadRequestOptions } from 'element-plus'
import http from '@/api/http'
import OverviewCharts from './OverviewCharts.vue'
import LampHotspot from '@/components/LampHotspot.vue'
import { setInsightMonth } from '@/utils/insightContext'
import { deliveryLabel, formatClock, formatDateTime, formatMonth, friendlyMessage, importRemark, isRunningStatus, jobStatusLabel, jobTypeLabel, pipelineRemark, platformLabel, sentimentLabel } from '@/utils/labels'

const route = useRoute()
const router = useRouter()
const id = Number(route.params.id)
const project = ref<any>(null)
const overview = ref<any>(null)
const shops = ref<any[]>([])
const jobs = reactive({ records: [] as any[] })
const pipeline = reactive({ records: [] as any[] })
const reviews = reactive({ records: [] as any[], total: 0 })
const platform = ref('')
const aspect = ref('')
const keyword = ref('')
const sentiment = ref('')
const month = ref('')
const party = ref('')
const searchMode = ref<'text' | 'meaning'>('text')
const reviewPage = ref(1)
const reviewsLoading = ref(false)
const reviewLoadError = ref('')
const reportBusy = ref(false)
const submitting = ref(false)
const watchingJobId = ref<number | null>(null)
const latestReport = ref<any>(null)
const alerts = ref<any[]>([])
const alertsLoading = ref(false)
const brief = ref<any>(null)
const briefLoading = ref(false)
const briefKey = ref('')
const hit = ref<any>(null)
const hitLoading = ref(false)
const hitRival = ref('')
const mood = ref<any>(null)
const moodLoading = ref(false)
const moodKey = ref('')
const moodOpen = ref<string[]>([])
const alertDrawer = ref(false)
const alertEvidences = ref<any[]>([])
const editVisible = ref(false)
const competitorsText = ref('')
const keywordsText = ref('')
const packs = ref<any[]>([])
const reportMonths = ref<string[]>([])
const reportMonth = ref('')
watch(reportMonth, (value) => setInsightMonth(value), { immediate: true })
const form = reactive({
  name: '',
  aspectPackId: null as number | null,
  delivery: {
    lighting: true,
    appliance: false,
    personalCare: false,
    overseas: false,
  },
  brand: '',
  mainModel: '',
  platforms: [] as string[],
  channelProducts: {
    jd: '',
    taobao: '',
    douyin: '',
    xiaohongshu: '',
    amazon: '',
  },
})
const allowedPacks = computed(() => {
  const codes = new Set<string>(['lighting'])
  if (form.delivery.appliance) codes.add('appliance')
  if (form.delivery.personalCare) codes.add('personal_care')
  return packs.value.filter((row) => codes.has(row.code))
})
let pollTimer: ReturnType<typeof setInterval> | null = null
const competitorNames = computed(() => {
  const rows = project.value?.competitors
  return Array.isArray(rows) ? rows.filter(Boolean) : []
})
const competitorNote = computed(() => {
  if (!competitorNames.value.length) return ''
  return ' · 竞品 ' + competitorNames.value.join('、')
})
const syncHint = computed(() => {
  const rows = shops.value || []
  if (rows.some((row) => row.liveReady)) {
    return '已填商品ID且配好数据服务的平台会真拉评价，竞品编号也会一起拉。未填的会跳过。没有编号可点「查找商品ID」。完成后请点清洗并分析。也可以导入评价表。'
  }
  return '系统管理配好数据服务，并在项目里填各平台商品ID后，同步会真拉评价；现在未配齐时仍写入样例。没有编号可点「查找商品ID」。也可以导入评价表。完成后请点清洗并分析。'
})
const runningJob = computed(() => {
  const pipe = pipeline.records[0]
  if (pipe && isRunningStatus(pipe.status)) return pipe
  return jobs.records.find((row) => isRunningStatus(row.status)) || null
})
const busy = computed(() => reportBusy.value || submitting.value || Boolean(runningJob.value))
const latestFailed = computed(() => {
  if (runningJob.value) return null
  const row = pipeline.records[0]
  return row?.status === 'FAILED' ? row : null
})
const latestFailedNote = computed(() => {
  const note = pipelineRemark(latestFailed.value?.message)
  return !note || note === '—' ? '请点重试，或先确认分析服务已启动。' : note
})
const runningNote = computed(() => {
  const row = runningJob.value
  if (!row) return ''
  if (row.type === 'SYNC' || row.type === 'IMPORT') {
    const note = importRemark(row)
    return !note || note === '—' ? '' : note
  }
  const note = pipelineRemark(row.message)
  if (note && /已完成|第 \d+ \/ \d+ 步/.test(note)) return note
  return ''
})
const briefPicks = computed(() => {
  const issues = brief.value?.issues || []
  const signals = brief.value?.signals || []
  return [...issues, ...signals]
})
const picked = computed(() => briefPicks.value.find((item) => item.key === briefKey.value) || briefPicks.value[0] || null)
const heroTitle = computed(() => {
  const title = String(picked.value?.title || '').trim()
  if (title) return title
  return String(brief.value?.headline || '').trim() || '本月还没有能改品的判断'
})
const briefClustered = computed(() => {
  if (brief.value?.mode) return String(brief.value.mode) === 'clustered'
  return (brief.value?.issues || []).some((row: any) => row.kind === 'cluster')
})
const briefModeLabel = computed(() => briefClustered.value
  ? '差评归并 ' + (brief.value?.issues || []).length + ' 类'
  : '按方面统计')
const briefModeNote = computed(() => briefClustered.value
  ? '差评归并为模型归纳，需核对原评；每类挂至少两条原评。'
  : '结论口径：按方面统计，未做模型归并。')
const pickedLabel = computed(() => {
  const row = picked.value
  if (!row) return ''
  return '当前：' + (row.name || '提示')
})
const topImprovements = computed(() => (brief.value?.improvements || []).slice(0, 3))
const lampAvailable = computed(() => {
  const packs = project.value?.delivery?.packs
  if (!packs || !packs.length) return true
  return packs.includes('lighting')
})
const lampOpen = ref(true)
const showLampHotspot = computed(() => lampAvailable.value && lampOpen.value)
const issueMax = computed(() => {
  const rows = brief.value?.issues || []
  let max = 0
  for (const row of rows) {
    const n = Number(row.count) || 0
    if (n > max) max = n
  }
  return Math.max(1, max)
})
const platformMax = computed(() => {
  const rows = brief.value?.platforms || []
  let max = 0
  for (const row of rows) {
    const n = Number(row.count) || 0
    if (n > max) max = n
  }
  return Math.max(1, max)
})
const moodMax = computed(() => {
  const rows = mood.value?.points || []
  let max = 0
  for (const row of rows) {
    const n = Number(row.volume) || 0
    if (n > max) max = n
  }
  return Math.max(1, max)
})
function moodBarWidth(volume: number) {
  const n = Number(volume) || 0
  return Math.max(8, Math.round((n / moodMax.value) * 100)) + '%'
}
const moodPoint = computed(() => {
  const points = mood.value?.points || []
  return points.find((item: { key: string }) => item.key === moodKey.value) || points[0] || null
})
const monthOptions = computed(() => {
  const rows = overview.value?.months || []
  return rows
    .filter((item: { label?: string; pos?: number; neg?: number; neu?: number }) => (item.pos || 0) + (item.neg || 0) + (item.neu || 0) > 0)
    .map((item: { label: string }) => ({ value: item.label, label: formatMonth(item.label) }))
})
const hasReviewFilter = computed(() => Boolean(
  platform.value || aspect.value || keyword.value || sentiment.value || month.value || party.value
))
const reviewEmptyText = computed(() => {
  if (reviewLoadError.value) return reviewLoadError.value
  if (searchMode.value === 'meaning') {
    if (!keyword.value.trim()) return '请输入要找的意思，例如安装麻烦、色温偏冷。'
    return '没有相近的原评。试试换个说法，或改回搜原文。'
  }
  if (hasReviewFilter.value) return '没有符合条件的评论。试试重置筛选。'
  return '还没有评论。请先同步各平台，再点清洗并分析。'
})

function searchReviews() {
  reviewPage.value = 1
  loadReviews()
}

function resetReviews() {
  platform.value = ''
  keyword.value = ''
  aspect.value = ''
  sentiment.value = ''
  month.value = ''
  party.value = ''
  searchMode.value = 'text'
  reviewLoadError.value = ''
  searchReviews()
}

function reviewQueryParams() {
  return {
    platform: platform.value || undefined,
    aspect: aspect.value || undefined,
    sentiment: sentiment.value || undefined,
    month: month.value || undefined,
    party: party.value || undefined,
  }
}

function signalShort(title: string) {
  const text = String(title || '').trim()
  return text.length > 16 ? text.slice(0, 16) + '…' : text
}

function hasEvidence(item: any) {
  return Boolean(item?.evidences?.length || item?.quote)
}

function openPickEvidence(item: any) {
  if (item?.evidences?.length) {
    alertEvidences.value = item.evidences
  } else if (item?.quote) {
    alertEvidences.value = [{
      id: item.reviewId ?? item.key,
      reviewId: item.reviewId,
      aspectName: item.aspect,
      sentiment: 'neg',
      quote: item.quote,
      content: item.quote,
    }]
  } else {
    alertEvidences.value = []
  }
  alertDrawer.value = true
}

function onMoreCommand(cmd: string) {
  if (cmd === 'clean') triggerClean()
  else if (cmd === 'analyze') triggerAnalyze()
  else if (cmd === 'run') triggerRun()
}

function pickBrief(item: { key: string; aspect?: string }) {
  briefKey.value = item.key
  if (item.aspect) onSelectAspect(item.aspect)
}

function issueBarWidth(count: number) {
  const n = Number(count) || 0
  return Math.max(8, Math.round((n / issueMax.value) * 100)) + '%'
}

function platformBarWidth(count: number) {
  const n = Number(count) || 0
  return Math.max(8, Math.round((n / platformMax.value) * 100)) + '%'
}

function issueCardOn(item: { key: string; aspect?: string }) {
  if (item.key === briefKey.value) return true
  const current = picked.value
  if (!current?.aspect || current.aspect !== item.aspect) return false
  const issueSelected = (brief.value?.issues || []).some((row: { key: string }) => row.key === briefKey.value)
  return !issueSelected
}

function onSelectAspect(name: string) {
  aspect.value = name
  searchReviews()
}

function splitNames(value: string) {
  return value.split(/[,，]/).map((s) => s.trim()).filter(Boolean)
}

function defaultPackId() {
  const lighting = packs.value.find((row) => row.code === 'lighting')
  return lighting?.id || packs.value[0]?.id || null
}

async function loadPacks() {
  const { data } = await http.get('/dicts/packs')
  packs.value = data.data || []
}

async function loadReportMonths() {
  try {
    const { data } = await http.get(`/projects/${id}/report-months`)
    reportMonths.value = data.data || []
    if (!reportMonth.value && reportMonths.value.length) {
      reportMonth.value = reportMonths.value[0]
    }
    if (reportMonth.value) {
      month.value = reportMonth.value
      moodKey.value = reportMonth.value
    }
  } catch {
    reportMonths.value = []
  }
}

/** 依赖页头「洞察月份」的面板：先定月份再拉 */
async function loadMonthPanels() {
  await Promise.all([loadLatestReport(), loadBrief(), loadMood(), loadAlerts(), loadHit(), loadOverview()])
}

function deliveryFromRow(row: any) {
  const packs = row?.delivery?.packs || ['lighting']
  return {
    lighting: true,
    appliance: packs.includes('appliance'),
    personalCare: packs.includes('personal_care'),
    overseas: !!row?.delivery?.overseas,
  }
}

const overseasOn = computed(() =>
  !!form.delivery.overseas
  || (form.platforms || []).includes('amazon'),
)

function onPlatformsChange() {
  if ((form.platforms || []).includes('amazon')) {
    form.delivery.overseas = true
  }
}

function onOverseasChange() {
  if (!form.delivery.overseas) {
    form.platforms = (form.platforms || []).filter((code) => code !== 'amazon')
  }
}

function deliveryPayload() {
  const packs = ['lighting']
  if (form.delivery.appliance) packs.push('appliance')
  if (form.delivery.personalCare) packs.push('personal_care')
  return { packs, overseas: overseasOn.value }
}

function openEdit() {
  const row = project.value
  if (!row) return
  form.name = row.name || ''
  form.delivery = deliveryFromRow(row)
  form.aspectPackId = row.aspectPackId || defaultPackId()
  if (!allowedPacks.value.some((pack) => pack.id === form.aspectPackId)) {
    form.aspectPackId = allowedPacks.value[0]?.id || form.aspectPackId
  }
  form.brand = row.brand || ''
  form.mainModel = row.mainModel || ''
  form.platforms = [...(row.platforms || [])].filter((code) => code !== 'shopee')
  if ((form.platforms || []).includes('amazon')) {
    form.delivery.overseas = true
  } else if (!form.delivery.overseas) {
    form.platforms = form.platforms.filter((code) => code !== 'amazon')
  }
  const products = row.channelProducts || {}
  form.channelProducts.jd = products.jd || ''
  form.channelProducts.taobao = products.taobao || ''
  form.channelProducts.douyin = products.douyin || ''
  form.channelProducts.xiaohongshu = products.xiaohongshu || ''
  form.channelProducts.amazon = products.amazon || ''
  competitorsText.value = competitorNames.value.join(',')
  keywordsText.value = (row.keywords || []).join(',')
  editVisible.value = true
}

async function saveProject() {
  await http.put(`/projects/${id}`, {
    name: form.name,
    aspectPackId: form.aspectPackId,
    delivery: deliveryPayload(),
    brand: form.brand,
    mainModel: form.mainModel,
    competitors: splitNames(competitorsText.value),
    keywords: splitNames(keywordsText.value),
    platforms: form.platforms,
    channelProducts: {
      jd: form.channelProducts.jd,
      taobao: form.channelProducts.taobao,
      douyin: form.channelProducts.douyin,
      xiaohongshu: form.channelProducts.xiaohongshu,
      amazon: overseasOn.value ? form.channelProducts.amazon : '',
    },
    competitorChannelProducts: project.value?.competitorChannelProducts || {},
  })
  ElMessage.success('已保存')
  editVisible.value = false
  await load()
}

async function load() {
  const { data } = await http.get(`/projects/${id}`)
  project.value = data.data
  if (!hitRival.value && competitorNames.value.length) hitRival.value = competitorNames.value[0]
  await Promise.all([loadShops(), loadJobs(), loadPipeline(), loadReviews()])
  await loadReportMonths()
  await loadMonthPanels()
  if (reportMonth.value) {
    searchReviews()
  }
}

async function loadAlerts() {
  alertsLoading.value = true
  try {
    const { data } = await http.get(`/projects/${id}/alerts`, {
      params: reportMonth.value ? { month: reportMonth.value } : undefined,
      timeout: 120000,
      silent: true,
    } as any)
    alerts.value = data.data || []
  } catch {
    alerts.value = []
  } finally {
    alertsLoading.value = false
  }
}

function evidenceMeta(item: { platform?: string; reviewTime?: string; sentiment?: string; aspectName?: string }) {
  const parts = []
  if (item.platform) parts.push(platformLabel(item.platform))
  if (item.reviewTime) parts.push(formatDateTime(item.reviewTime))
  const sentiment = sentimentLabel(item.sentiment)
  if (sentiment && sentiment !== '—') parts.push(sentiment)
  if (item.aspectName) parts.push(item.aspectName)
  return parts.join(' · ') || '原评'
}

function openAlert(item: { evidences?: any[] }) {
  alertEvidences.value = item.evidences || []
  alertDrawer.value = true
}

function openImprove(item: { evidences?: any[] }) {
  alertEvidences.value = item.evidences || []
  alertDrawer.value = true
}

function openHit(row: {
  aspect?: string
  rivalQuote?: string
  ownQuote?: string
  rivalReviewId?: number
  ownReviewId?: number
}) {
  const items: any[] = []
  if (row.rivalQuote) {
    items.push({
      id: 'hit-rival-' + (row.rivalReviewId || row.aspect),
      aspectName: (hit.value?.rival || '竞品') + ' · ' + (row.aspect || ''),
      sentiment: 'pos',
      quote: row.rivalQuote,
      content: row.rivalQuote,
    })
  }
  if (row.ownQuote) {
    items.push({
      id: 'hit-own-' + (row.ownReviewId || row.aspect),
      aspectName: '本品 · ' + (row.aspect || ''),
      sentiment: 'neg',
      quote: row.ownQuote,
      content: row.ownQuote,
    })
  }
  alertEvidences.value = items
  alertDrawer.value = true
  if (row.aspect) onSelectAspect(row.aspect)
}

async function loadMood() {
  moodLoading.value = true
  try {
    const { data } = await http.get(`/projects/${id}/mood-timeline`)
    mood.value = data.data
    const points = data.data?.points || []
    if (reportMonth.value && points.some((item: { key: string }) => item.key === reportMonth.value)) {
      moodKey.value = reportMonth.value
    } else if (points.length && !points.some((item: { key: string }) => item.key === moodKey.value)) {
      const burst = points.find((item: { burst?: boolean }) => item.burst)
      moodKey.value = (burst || points[0]).key
    }
  } catch {
    mood.value = null
  } finally {
    moodLoading.value = false
  }
}

async function pickMood(row: { key: string }) {
  moodKey.value = row.key
  if (!row.key || reportMonth.value === row.key) {
    return
  }
  reportMonth.value = row.key
  await onReportMonthChange()
}

async function openMood(row: { key: string; aspect?: string; quotes?: any[] }) {
  await pickMood(row)
  alertEvidences.value = row.quotes || []
  alertDrawer.value = true
  if (row.aspect) onSelectAspect(row.aspect)
}

async function loadHit() {
  if (!competitorNames.value.length) {
    hit.value = null
    hitRival.value = ''
    return
  }
  if (!hitRival.value || !competitorNames.value.includes(hitRival.value)) {
    hitRival.value = competitorNames.value[0]
  }
  hitLoading.value = true
  try {
    const { data } = await http.get(`/projects/${id}/hit-teardown`, {
      params: {
        rival: hitRival.value,
        month: reportMonth.value || undefined,
      },
    })
    hit.value = data.data
    if (data.data?.rival) hitRival.value = data.data.rival
  } catch {
    hit.value = null
  } finally {
    hitLoading.value = false
  }
}

async function loadBrief() {
  briefLoading.value = true
  try {
    const { data } = await http.get(`/projects/${id}/brief`, {
      params: reportMonth.value ? { month: reportMonth.value } : undefined,
      timeout: 15000,
      silent: true,
    } as any)
    brief.value = data.data
    const first = data.data?.issues?.[0]
    if (first && !briefPicksHas(briefKey.value, data.data)) briefKey.value = first.key
  } catch {
    brief.value = null
  } finally {
    briefLoading.value = false
  }
}

function briefPicksHas(key: string, row: any) {
  const all = [...(row?.issues || []), ...(row?.signals || [])]
  return all.some((item) => item.key === key)
}

async function loadOverview() {
  try {
    const { data } = await http.get(`/projects/${id}/overview`, {
      params: reportMonth.value ? { month: reportMonth.value } : undefined,
    })
    overview.value = data.data
  } catch {
    overview.value = null
  }
}

async function pickOverviewMonth(raw: string) {
  if (!raw || reportMonth.value === raw) return
  reportMonth.value = raw
  await onReportMonthChange()
}

async function loadLatestReport() {
  try {
    const { data } = await http.get(`/projects/${id}/reports/latest`, {
      params: reportMonth.value ? { month: reportMonth.value } : undefined,
    })
    latestReport.value = data.data
  } catch {
    latestReport.value = null
  }
}

async function onReportMonthChange() {
  briefKey.value = ''
  if (reportMonth.value) {
    moodKey.value = reportMonth.value
    month.value = reportMonth.value
  }
  await loadMonthPanels()
  if (reportMonth.value) {
    searchReviews()
  }
}

async function openInsight() {
  if (!reportMonth.value) {
    ElMessage.warning('请先选择洞察月份')
    return
  }
  try {
    const { data } = await http.get(`/projects/${id}/reports/latest`, {
      params: { month: reportMonth.value },
    })
    const row = data.data
    if (!row?.id) {
      ElMessage.warning(formatMonth(reportMonth.value) + ' 还没有洞察，请先点「生成本月洞察」')
      return
    }
    latestReport.value = row
    router.push(`/app/reports/${row.id}`)
  } catch {
    ElMessage.warning('打开失败，请稍后重试')
  }
}

async function loadShops() {
  try {
    const { data } = await http.get(`/projects/${id}/channels`)
    shops.value = data.data || []
  } catch {
    shops.value = []
  }
}

async function loadJobs() {
  const { data } = await http.get(`/projects/${id}/imports`)
  jobs.records = data.data.records
}

function shopStatusLabel(row: { status?: string; volume?: number }) {
  if (row.status === 'IMPORTING') return '同步中'
  if (row.status === 'READY') return '已同步'
  if (row.status === 'FAILED') return '失败'
  return '已授权'
}

function shopNote(row: {
  status?: string
  volume?: number
  liveReady?: boolean
  productId?: string
}) {
  if (row.status === 'IMPORTING') {
    return row.liveReady ? '正在从数据服务拉取' : '正在拉取评价'
  }
  const parts: string[] = []
  const n = Number(row.volume) || 0
  parts.push(n > 0 ? n + ' 条' : '等待首次同步')
  if (row.liveReady) {
    parts.push('走数据服务')
  } else if (row.productId) {
    parts.push('未配数据服务，同步用样例')
  } else {
    parts.push('未填商品ID，同步用样例')
  }
  return parts.join(' · ')
}

async function loadPipeline() {
  const { data } = await http.get(`/projects/${id}/pipeline`)
  pipeline.records = data.data.records
}

async function loadReviews() {
  reviewsLoading.value = true
  reviewLoadError.value = ''
  try {
    if (searchMode.value === 'meaning') {
      const q = keyword.value.trim()
      if (!q) {
        reviews.records = []
        reviews.total = 0
        return
      }
      const { data } = await http.get(`/projects/${id}/reviews/semantic`, {
        params: {
          q,
          ...reviewQueryParams(),
        },
      })
      reviews.records = data.data.records || []
      reviews.total = Number(data.data.total || 0)
      return
    }
    const { data } = await http.get(`/projects/${id}/reviews`, {
      params: {
        page: reviewPage.value,
        size: 10,
        counted: 1,
        keyword: keyword.value || undefined,
        ...reviewQueryParams(),
      },
    })
    reviews.records = data.data.records
    reviews.total = Number(data.data.total)
  } catch (err) {
    reviews.records = []
    reviews.total = 0
    reviewLoadError.value = apiErrorMessage(err) || (searchMode.value === 'meaning'
      ? '按意思查找失败。请确认已配置向量检索模型，并完成清洗并分析。'
      : '没有符合条件的评论。试试重置筛选。')
  } finally {
    reviewsLoading.value = false
  }
}

function apiErrorMessage(err: unknown) {
  if (!err || typeof err !== 'object') return ''
  const row = err as { message?: string; response?: { data?: { message?: string } } }
  return friendlyMessage(row.response?.data?.message || row.message)
}

async function upload(opt: UploadRequestOptions) {
  const form = new FormData()
  form.append('file', opt.file)
  await http.post(`/projects/${id}/imports`, form)
  ElMessage.success('已提交导入任务')
  setTimeout(load, 800)
}

async function generateReport() {
  if (busy.value) return
  if (!reportMonths.value.length) {
    ElMessage.warning('还没有带时间的评论，请先同步或导入后再生成本月洞察')
    return
  }
  if (!reportMonth.value) {
    ElMessage.warning('请先选择洞察月份')
    return
  }
  reportBusy.value = true
  try {
    const { data } = await http.post(`/projects/${id}/reports`, null, {
      params: { month: reportMonth.value },
    })
    ElMessage.success('已生成本月洞察')
    await loadReportMonths()
    router.push(`/app/reports/${data.data.id}`)
  } finally {
    reportBusy.value = false
  }
}

async function triggerClean() {
  await runPipeline(`/projects/${id}/pipeline/clean`, '已开始清洗，可以离开此页')
}

async function triggerAnalyze() {
  await runPipeline(`/projects/${id}/pipeline/analyze`, '已开始分析，可以离开此页')
}

async function triggerRun() {
  await runPipeline(`/projects/${id}/pipeline/run`, '已开始清洗并分析，可以离开此页')
}

async function syncAll() {
  await runSync()
}

async function syncOne(platform: string) {
  await runSync(platform)
}

async function runSync(platform?: string) {
  if (busy.value) return
  submitting.value = true
  try {
    const { data } = await http.post(`/projects/${id}/channels/sync`, null, {
      params: platform ? { platform } : undefined,
    })
    watchingJobId.value = Number(data.data?.id) || null
    ElMessage.success('已开始同步，可以离开此页')
    startPoll()
    await tickPipeline()
  } finally {
    submitting.value = false
  }
}

async function retryJob(jobId: number) {
  await runPipeline(`/pipeline/${jobId}/retry`, '已开始重试，可以离开此页')
}

function stopPoll() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

function startPoll() {
  if (pollTimer) return
  pollTimer = setInterval(() => {
    tickPipeline()
  }, 2000)
}

async function tickPipeline() {
  await Promise.all([loadPipeline(), loadJobs(), loadShops()])
  const latest = runningJob.value
    || pipeline.records.find((row) => Number(row.id) === watchingJobId.value)
    || jobs.records.find((row) => Number(row.id) === watchingJobId.value)
    || pipeline.records[0]
  if (latest && isRunningStatus(latest.status)) {
    return
  }
  const watched = watchingJobId.value
  if (watched && (!latest || Number(latest.id) !== watched)) {
    return
  }
  stopPoll()
  watchingJobId.value = null
  await load()
  if (!watched || !latest || Number(latest.id) !== watched) {
    return
  }
  if (latest.status === 'FAILED') {
    ElMessage.error(friendlyMessage(latest.message) || '没有完成')
  } else if (latest.status === 'READY') {
    const note = latest.type === 'SYNC' || latest.type === 'IMPORT'
      ? importRemark(latest)
      : pipelineRemark(latest.message)
    ElMessage.success(!note || note === '—' ? '已完成' : note)
  }
}

async function runPipeline(url: string, pending: string) {
  if (busy.value) {
    return
  }
  submitting.value = true
  try {
    const { data } = await http.post(url)
    watchingJobId.value = Number(data.data?.id) || null
    ElMessage.success(pending)
    startPoll()
    await tickPipeline()
  } finally {
    submitting.value = false
  }
}

function cleanTagList(row: any): string[] {
  return String(row?.cleanTags || '')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
}

function tagLabel(tag: string) {
  const map: Record<string, string> = {
    duplicate: '重复',
    ad: '广告',
    short: '过短',
    masked: '已脱敏',
    template: '模板好评',
  }
  return map[tag] || tag
}

function aspectList(row: any): string[] {
  return String(row?.aspectHits || '')
    .split(',')
    .map((s) => s.trim())
    .filter(Boolean)
}

function aspectDisplay(row: any): { name: string; sentiment?: string }[] {
  if (row?.aspects?.length) {
    return row.aspects
  }
  return aspectList(row).map((name) => ({ name }))
}

function sentimentType(value: string) {
  if (value === 'pos') return 'success'
  if (value === 'neg') return 'danger'
  return 'info'
}

function confText(value: unknown) {
  const n = Number(value)
  if (!Number.isFinite(n)) return '—'
  return Math.round(n * 100) + '%'
}

async function downloadErrors(jobId: number) {
  const resp = await http.get(`/imports/${jobId}/errors`, { responseType: 'blob' })
  const url = URL.createObjectURL(resp.data)
  const a = document.createElement('a')
  a.href = url
  a.download = '失败行.csv'
  a.click()
  URL.revokeObjectURL(url)
}

onMounted(async () => {
  await loadPacks()
  await load()
  if (runningJob.value) {
    watchingJobId.value = Number(runningJob.value.id) || null
    startPoll()
  }
})
onUnmounted(() => {
  stopPoll()
  setInsightMonth('')
})
</script>
