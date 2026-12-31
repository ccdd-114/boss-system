<template>
  <div class="page">
    <div class="page-head">
      <div>
        <h2 class="page-head__title">业务全轴</h2>
        <p class="page-head__desc">销售、技术、工程三系统事件汇成一条业务时间线</p>
      </div>
      <el-button :loading="loading" :icon="Refresh" @click="reload">刷新</el-button>
    </div>

    <div class="summary-grid">
      <div class="summary-card">
        <div class="summary-card__num">{{ summary.total ?? '—' }}</div>
        <div class="summary-card__label">全部事件</div>
      </div>
      <div class="summary-card">
        <div class="summary-card__num" style="color: #3155d9">{{ summary.subjects ?? '—' }}</div>
        <div class="summary-card__label">业务 / 项目</div>
      </div>
    </div>

    <div class="card axis-card">
      <el-tabs v-model="activeTab" @tab-change="onTabChange">
        <!-- 项目阶段轴：先看项目列表，点「查看」进入该项目的节点轴详情 -->
        <el-tab-pane label="项目阶段轴" name="ordered">
          <div class="toolbar">
              <el-input v-model="orderedKeyword" clearable placeholder="搜索业务 / 项目 / 客户" style="width: 260px" @keyup.enter="loadOrdered" @clear="loadOrdered" />
              <el-button type="primary" @click="loadOrdered">查询</el-button>
              <span class="muted">共 {{ orderedTotal }} 条业务 / 项目</span>
            </div>
            <el-table v-loading="orderedLoading" :data="pagedOrdered" border>
              <el-table-column label="业务 / 项目" min-width="220">
                <template #default="{ row }">
                  <div class="chain-name">{{ row.bizName || row.key || '—' }}</div>
                  <div class="muted">{{ row.key }}</div>
                </template>
              </el-table-column>
              <el-table-column prop="customerName" label="客户" min-width="160" show-overflow-tooltip />
              <el-table-column prop="ownerName" label="负责人" width="110" />
              <el-table-column prop="currentStageLabel" label="当前阶段" width="170" show-overflow-tooltip />
              <el-table-column label="节点" width="70" align="center">
                <template #default="{ row }">{{ (row.stages || []).length }}</template>
              </el-table-column>
              <el-table-column label="操作" width="90" fixed="right">
                <template #default="{ row }">
                  <el-button link type="primary" size="small" @click.stop="openStageView(row)">查看</el-button>
                </template>
              </el-table-column>
              <template #empty><el-empty description="暂无业务 / 项目" :image-size="60" /></template>
            </el-table>
            <div class="pagination-bar">
              <el-pagination
                v-model:current-page="orderedPage"
                :page-size="orderedSize"
                :total="orderedTotal"
                layout="total, prev, pager, next"
              />
            </div>
        </el-tab-pane>
        <!-- 统一业务时间轴 -->
        <el-tab-pane label="业务时间轴" name="timeline">
          <div class="toolbar filter-bar">
            <el-select
              v-model="filters.customer"
              clearable
              filterable
              placeholder="客户"
              style="width: 170px"
              @change="loadTimeline(true)"
            >
              <el-option
                v-for="c in options.customers"
                :key="c.value"
                :label="c.label"
                :value="c.value"
              />
            </el-select>
            <el-select
              v-model="filters.bizKey"
              clearable
              filterable
              placeholder="业务 / 项目"
              style="width: 240px"
              @change="loadTimeline(true)"
            >
              <el-option
                v-for="b in options.businesses"
                :key="b.value"
                :label="bizOptionLabel(b)"
                :value="b.value"
              />
            </el-select>
            <el-select
              v-model="filters.owner"
              clearable
              filterable
              placeholder="负责人"
              style="width: 160px"
              @change="loadTimeline(true)"
            >
              <el-option-group
                v-for="g in options.ownerGroups"
                :key="g.dept"
                :label="g.label"
              >
                <el-option
                  v-for="o in g.options"
                  :key="o.value"
                  :label="o.label"
                  :value="o.value"
                />
              </el-option-group>
            </el-select>
            <el-select
              v-model="filters.bizType"
              clearable
              filterable
              placeholder="业务 / 项目类型"
              style="width: 170px"
              @change="loadTimeline(true)"
            >
              <el-option
                v-for="t in options.bizTypes"
                :key="t.value"
                :label="t.label"
                :value="t.value"
              />
            </el-select>
            <el-radio-group v-model="filters.system" @change="loadTimeline(true)">
              <el-radio-button value="">全部系统</el-radio-button>
              <el-radio-button value="CRM">销售</el-radio-button>
              <el-radio-button value="TECH">技术</el-radio-button>
              <el-radio-button value="EPC">工程</el-radio-button>
            </el-radio-group>
            <el-input
              v-model="filters.keyword"
              clearable
              placeholder="搜索事件 / 项目 / 客户"
              style="width: 200px"
              @keyup.enter="loadTimeline(true)"
              @clear="loadTimeline(true)"
            />
            <el-date-picker
              v-model="filters.since"
              type="date"
              value-format="YYYY-MM-DD"
              placeholder="起始日期"
              style="width: 140px"
              @change="loadTimeline(true)"
            />
            <el-button type="primary" @click="loadTimeline(true)">查询</el-button>
            <span class="muted">共 {{ axisTotal }} 条事件</span>
          </div>

          <div v-loading="axisLoading" class="axis-wrap">
            <div v-if="!axisEvents.length && !axisLoading" class="axis-empty">
              <el-empty description="暂无业务事件" :image-size="70" />
            </div>
            <div v-else class="timeline">
              <template v-for="(ev, i) in axisEvents" :key="ev.id || ev.eventId || i">
                <div v-if="i === 0 || !sameDay(ev.occurredAt, axisEvents[i - 1].occurredAt)" class="timeline-day">
                  {{ dayLabel(ev.occurredAt) }}
                </div>
                <div class="timeline-item">
                  <div class="timeline-time" :title="fmtTime(ev.occurredAt)">{{ timeOnly(ev.occurredAt) }}</div>
                  <div class="timeline-rail">
                    <span class="timeline-node" :style="{ background: systemColor(ev.sourceSystem) }" />
                  </div>
                  <div class="timeline-card" @click="openEvent(ev)">
                    <div class="timeline-card__head">
                      <span class="sys-badge" :style="{ '--c': systemColor(ev.sourceSystem) }">
                        {{ systemName(ev.sourceSystem) }}
                      </span>
                      <span class="timeline-card__title">{{ ev.title }}</span>
                      <el-tag
                        v-if="ev.severity && ev.severity !== 'NORMAL'"
                        size="small"
                        :type="ev.severity === 'HIGH' || ev.severity === 'CRITICAL' ? 'danger' : 'warning'"
                      >
                        {{ severityLabel(ev.severity) }}
                      </el-tag>
                    </div>
                    <div v-if="ev.summary" class="timeline-card__summary">{{ ev.summary }}</div>
                    <div v-if="hasMeta(ev)" class="timeline-card__meta">
                      <span v-if="ev.bizName">业务：{{ ev.bizName }}</span>
                      <span v-if="ev.customerName">客户：{{ ev.customerName }}</span>
                      <span v-if="ev.bizTypeLabel">类型：{{ ev.bizTypeLabel }}</span>
                      <span v-if="ev.phase">{{ ev.phase }}</span>
                      <span v-if="ev.actor || ev.ownerName">{{ ev.actor || ev.ownerName }}</span>
                    </div>
                  </div>
                </div>
              </template>
              <div v-if="axisEvents.length < axisTotal" class="load-more">
                <el-button :loading="axisLoading" @click="loadMore">加载更多</el-button>
              </div>
            </div>
          </div>
        </el-tab-pane>

        <!-- 业务链路 -->
        <el-tab-pane label="业务链路" name="chains">
          <div class="toolbar">
            <el-input v-model="chainKeyword" clearable placeholder="搜索业务 / 客户 / 负责人" style="width: 260px" @keyup.enter="loadChains" @clear="loadChains" />
            <el-button type="primary" @click="loadChains">查询</el-button>
            <span class="muted">共 {{ chainTotal }} 条链路</span>
          </div>
          <el-table v-loading="chainsLoading" :data="chains" border @row-click="openChain">
            <el-table-column label="业务 / 项目" min-width="200">
              <template #default="{ row }">
                <div class="chain-name">{{ row.bizName || row.bizKey || '—' }}</div>
                <div class="muted">{{ row.customerName || '—' }}</div>
              </template>
            </el-table-column>
            <el-table-column label="类型" width="110">
              <template #default="{ row }">{{ row.bizTypeLabel || '—' }}</template>
            </el-table-column>
            <el-table-column prop="ownerName" label="负责人" width="110" />
            <el-table-column label="金额" width="120">
              <template #default="{ row }">{{ row.amount ? fmtAmount(row.amount) : '—' }}</template>
            </el-table-column>
            <el-table-column label="覆盖系统" width="190">
              <template #default="{ row }">
                <div class="flex gap-8 flex-wrap">
                  <span
                    v-for="l in row.lanes || []"
                    :key="l"
                    class="sys-badge"
                    :style="{ '--c': systemColor(laneToSystem(l)) }"
                  >
                    {{ systemName(laneToSystem(l)) }}
                  </span>
                  <span v-if="!(row.lanes || []).length" class="muted">—</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="事件数" width="80" align="center">
              <template #default="{ row }">{{ row.eventCount ?? 0 }}</template>
            </el-table-column>
            <el-table-column label="最近更新" width="150">
              <template #default="{ row }">{{ fmtTime(row.lastAt) }}</template>
            </el-table-column>
            <el-table-column label="操作" width="90" fixed="right">
              <template #default="{ row }">
                <el-button link type="primary" size="small" @click.stop="openChain(row)">查看链路</el-button>
              </template>
            </el-table-column>
            <template #empty><el-empty description="暂无业务链路" :image-size="60" /></template>
          </el-table>
          <div class="pagination-bar">
            <el-pagination
              v-model:current-page="chainPage"
              :page-size="chainSize"
              :total="chainTotal"
              layout="total, prev, pager, next"
              @current-change="loadChains"
            />
          </div>
        </el-tab-pane>
      </el-tabs>
    </div>

    <!-- 链路详情 -->
    <el-drawer v-model="chainVisible" :title="chainDetail?.bizName || '业务链路详情'" size="620px">
      <template v-if="chainDetail">
        <div class="drawer-section">
          <div class="flex gap-8 flex-wrap items-center">
            <span
              v-for="l in chainDetail.lanes || []"
              :key="l"
              class="sys-badge"
              :style="{ '--c': systemColor(laneToSystem(l)) }"
            >
              {{ systemName(laneToSystem(l)) }}
            </span>
            <span class="muted">共 {{ chainDetail.eventCount ?? 0 }} 个事件</span>
            <span class="muted">首次：{{ fmtTime(chainDetail.firstAt) }}</span>
            <span class="muted">最近：{{ fmtTime(chainDetail.lastAt) }}</span>
          </div>
          <div class="chain-info">
            <div><span class="muted">客户：</span>{{ chainDetail.customerName || '—' }}</div>
            <div><span class="muted">负责人：</span>{{ chainDetail.ownerName || '—' }}</div>
            <div><span class="muted">类型：</span>{{ chainDetail.bizTypeLabel || '—' }}</div>
            <div><span class="muted">金额：</span>{{ chainDetail.amount ? fmtAmount(chainDetail.amount) : '—' }}</div>
            <div><span class="muted">业务标识：</span>{{ chainDetail.bizKey || '—' }}</div>
          </div>
        </div>
        <div class="drawer-section">
          <div class="drawer-section__title">完整轨迹</div>
          <el-timeline v-if="(chainDetail.recentEvents || []).length">
            <el-timeline-item
              v-for="ev in chainDetail.recentEvents"
              :key="ev.id || ev.eventId"
              :timestamp="fmtTime(ev.occurredAt)"
              :color="systemColor(ev.sourceSystem)"
              placement="top"
            >
              <div class="tl-card" @click="openEvent(ev)">
                <div class="flex items-center gap-8 flex-wrap">
                  <span class="sys-badge" :style="{ '--c': systemColor(ev.sourceSystem) }">
                    {{ systemName(ev.sourceSystem) }}
                  </span>
                  <span class="tl-card__title">{{ ev.title }}</span>
                  <el-tag v-if="ev.phase" size="small" effect="plain">{{ ev.phase }}</el-tag>
                </div>
                <div v-if="ev.summary" class="muted tl-card__summary">{{ ev.summary }}</div>
              </div>
            </el-timeline-item>
          </el-timeline>
          <div v-else class="muted">暂无事件</div>
          <el-button class="load-more-btn" text type="primary" @click="loadChainEvents(chainDetail)">加载完整事件列表</el-button>
        </div>
      </template>
    </el-drawer>

    <!-- 事件详情 -->
    <el-drawer v-model="eventVisible" title="事件详情" size="520px">
      <template v-if="eventDetail">
        <div class="drawer-section">
          <div class="drawer-section__title">{{ eventDetail.title }}</div>
          <div class="pre-wrap">{{ eventDetail.summary || '—' }}</div>
        </div>
        <div class="drawer-section">
          <el-descriptions :column="1" border size="small">
            <el-descriptions-item label="来源系统">{{ systemName(eventDetail.sourceSystem) }}</el-descriptions-item>
            <el-descriptions-item label="业务">{{ eventDetail.bizName || eventDetail.bizKey || '—' }}</el-descriptions-item>
            <el-descriptions-item label="客户">{{ eventDetail.customerName || '—' }}</el-descriptions-item>
            <el-descriptions-item label="业务类型">{{ eventDetail.bizTypeLabel || '—' }}</el-descriptions-item>
            <el-descriptions-item label="负责人">{{ eventDetail.ownerName || '—' }}<template v-if="eventDetail.ownerDeptLabel"> · {{ eventDetail.ownerDeptLabel }}</template></el-descriptions-item>
            <el-descriptions-item label="金额">{{ eventDetail.amount ? fmtAmount(eventDetail.amount) : '—' }}</el-descriptions-item>
            <el-descriptions-item label="阶段">{{ eventDetail.phase || '—' }}</el-descriptions-item>
            <el-descriptions-item label="事件类型">{{ eventDetail.eventType || '—' }}</el-descriptions-item>
            <el-descriptions-item label="单据">{{ eventDetail.entityType }} {{ eventDetail.entityNo || '' }} {{ eventDetail.entityName || '' }}</el-descriptions-item>
            <el-descriptions-item label="状态变化">{{ eventDetail.statusBefore || '—' }} → {{ eventDetail.statusAfter || '—' }}</el-descriptions-item>
            <el-descriptions-item label="操作人">{{ eventDetail.actor || '—' }}</el-descriptions-item>
            <el-descriptions-item label="发生时间">{{ fmtTime(eventDetail.occurredAt) }}</el-descriptions-item>
          </el-descriptions>
          <div v-if="eventDetail.refs && Object.keys(eventDetail.refs).length" style="margin-top: 12px">
            <div class="drawer-section__title">关联信息</div>
            <el-descriptions :column="2" border size="small">
              <el-descriptions-item v-for="(v, k) in eventDetail.refs" :key="k" :label="String(k)">{{ v }}</el-descriptions-item>
            </el-descriptions>
          </div>
          <div v-if="eventDetail.sourceUrl" style="margin-top: 12px">
            <el-button type="primary" plain size="small" @click="openSource(eventDetail.sourceUrl)">打开来源系统</el-button>
          </div>
        </div>
      </template>
    </el-drawer>


    <!-- 项目阶段轴抽屉：点列表「查看」打开 -->
    <el-drawer v-model="stageAxisVisible" :title="stageAxisBiz?.bizName || stageAxisBiz?.key || '项目阶段轴'" size="85vw">
      <template v-if="stageAxisBiz">
        <div class="drawer-section">
          <div class="stage-view-head">
            <span class="sys-badge" :style="{ '--c': systemColor(stageAxisBiz.system) }">{{ systemName(stageAxisBiz.system) }}</span>
            <span class="stage-view-title">{{ stageAxisBiz.bizName || stageAxisBiz.key }}</span>
          </div>
          <div class="ordered-biz__meta stage-view-meta">
            <span v-if="stageAxisBiz.customerName">客户：{{ stageAxisBiz.customerName }}</span>
            <span v-if="stageAxisBiz.ownerName">负责人：{{ stageAxisBiz.ownerName }}</span>
            <span v-if="stageAxisBiz.currentStageLabel">当前阶段：{{ stageAxisBiz.currentStageLabel }}</span>
          </div>
        </div>
        <div v-if="stageBizInfo" class="drawer-section stage-biz-info">
          <div class="stage-axis-card__title">{{ stageBizInfo.title || '业务基础信息' }}</div>
          <div class="stage-biz-info__grid">
            <div v-for="f in (stageBizInfo.fields || [])" :key="f.label" class="stage-biz-info__item">
              <span class="stage-biz-info__label">{{ f.label }}</span>
              <span class="stage-biz-info__value">{{ f.value ?? '—' }}</span>
            </div>
          </div>
        </div>
        <div class="drawer-section">
          <div class="stage-axis-card__title">项目阶段</div>
          <div class="chain stage-chain">
            <div
              v-for="(st, i) in (stageAxisBiz.stages || [])"
              :key="(st.code != null ? st.code : st.key) + '-' + i"
              class="chain-node stage-clickable"
              :class="{ done: st.done, current: st.current, skipped: st.skipped, 'after-sale-node': st.afterSale, selected: stageModalVisible && stageModalStage === st }"
              :title="st.label"
              @click="openStageNode(stageAxisBiz, st, i)"
            >
              <div class="dot">{{ st.skipped ? '跳' : (st.done ? '✓' : i + 1) }}</div>
              <div class="chain-label">{{ st.label }}</div>
            </div>
            <div v-if="!(stageAxisBiz.stages || []).length" class="muted">暂无节点</div>
          </div>

          <div class="stage-gm-bar">
            <el-button size="small" @click="goPage('/approvals')">审批中心</el-button>
            <el-button size="small" type="primary" @click="openDispatchDialog">发起督办</el-button>
            <el-button size="small" @click="openSourceSystem">打开源系统</el-button>
            <el-button size="small" @click="openAllAttachments">项目附件资料</el-button>
            <el-button size="small" @click="goPage('/announcements')">公告中心</el-button>
            <el-button size="small" @click="goPage('/feedback')">留言反馈</el-button>
          </div>
        </div>
      </template>
    </el-drawer>

    <!-- 阶段记录弹窗（对齐 EPC「阶段资料」：只展示该阶段已完成资料，逐条折叠、点开看详情） -->
    <el-dialog v-model="stageModalVisible" :title="stageModalTitle" width="860px" append-to-body destroy-on-close>
      <div v-loading="stageModalLoading" class="stage-modal">
        <template v-if="stageModalData">
          <div class="stage-modal__head">
            <el-tag v-if="stageModalState" size="small" :type="stageModalStateType">{{ stageModalState }}</el-tag>
            <span v-if="stageModalData.guide?.summary" class="stage-modal__summary">{{ stageModalData.guide.summary }}</span>
          </div>
          <div class="stage-modal__section">
            已完成内容
            <span v-if="modalIsEpItemOnly" class="stage-modal__section-tip">（当前阶段无独立记录，以下为项目级资料）</span>
          </div>
          <div v-if="!(stageModalData.record?.groups || []).length" class="stage-modal__empty">暂无记录</div>
          <template v-else>
            <div v-for="g in stageModalData.record.groups" :key="g.key" class="stage-modal__group">
              <div class="stage-modal__group-title">{{ g.title }}</div>
              <template v-if="g.entries && g.entries.length">
                <div v-for="e in g.entries" :key="e.key" class="stage-modal__item">
                  <div class="stage-modal__row" :class="{ 'stage-modal__row--open': isModalKeyOpen(g.key, e.key) }" @click="toggleModalKey(g.key, e.key)">
                    <span class="stage-modal__caret">{{ isModalKeyOpen(g.key, e.key) ? '▾' : '▸' }}</span>
                    <span class="stage-modal__row-title">{{ e.title }}</span>
                    <el-tag v-if="e.tag" size="small" effect="plain">{{ e.tag }}</el-tag>
                    <span v-if="e.download" class="stage-modal__dl" @click.stop="downloadByMeta(e.download, e.title)">下载</span>
                    <span class="stage-modal__row-arrow">{{ isModalKeyOpen(g.key, e.key) ? '收起' : '详情' }}</span>
                  </div>
                  <div v-if="isModalKeyOpen(g.key, e.key)" class="stage-modal__detail">
                    <div v-if="e.text" class="stage-modal__entry-text">{{ e.text }}</div>
                    <div v-if="e.fields && e.fields.length" class="stage-modal__fields">
                      <div v-for="(f, fi) in e.fields" :key="'ef'+fi" class="stage-modal__field" :class="{ 'stage-modal__field--full': f.full }">
                        <span class="stage-modal__label">{{ f.label }}</span>
                        <span class="stage-modal__value">{{ f.value }}</span>
                      </div>
                    </div>
                    <div v-if="e.attachments && e.attachments.length" class="stage-modal__att-list">
                      <div v-for="(af, afi) in e.attachments" :key="'af'+afi" class="stage-modal__att-row">
                        <span class="stage-modal__att-name">{{ af.name }}</span>
                        <span v-if="af.download" class="stage-modal__dl" @click.stop="downloadByMeta(af.download, af.name)">下载</span>
                      </div>
                    </div>
                  </div>
                </div>
              </template>
              <template v-else-if="g.fields && g.fields.length">
                <div class="stage-modal__row" :class="{ 'stage-modal__row--open': isModalKeyOpen(g.key, 'fields') }" @click="toggleModalKey(g.key, 'fields')">
                  <span class="stage-modal__caret">{{ isModalKeyOpen(g.key, 'fields') ? '▾' : '▸' }}</span>
                  <span class="stage-modal__row-title">{{ g.title }}</span>
                  <span class="stage-modal__row-count">{{ g.fields.length }} 项</span>
                  <span class="stage-modal__row-arrow">{{ isModalKeyOpen(g.key, 'fields') ? '收起' : '展开' }}</span>
                </div>
                <div v-if="isModalKeyOpen(g.key, 'fields')" class="stage-modal__detail">
                  <div class="stage-modal__fields">
                    <div v-for="(f, fi) in g.fields" :key="'f'+fi" class="stage-modal__field" :class="{ 'stage-modal__field--full': f.full }">
                      <span class="stage-modal__label">{{ f.label }}</span>
                      <span class="stage-modal__value">{{ f.value }}</span>
                    </div>
                  </div>
                </div>
              </template>
              <div v-else class="stage-modal__empty">{{ g.emptyText || '暂无记录' }}</div>
            </div>
          </template>
        </template>
        <div v-else-if="!stageModalLoading" class="stage-modal__empty">暂无阶段信息</div>
      </div>
      <template #footer>
        <el-button type="primary" @click="stageModalVisible = false">知道了</el-button>
      </template>
    </el-dialog>

    <!-- 发起督办弹窗 -->
    <el-dialog v-model="dispatchVisible" title="发起督办" width="600px" append-to-body destroy-on-close>
      <el-form label-width="90px">
        <el-form-item label="标题"><el-input v-model="dispatchForm.title" maxlength="200" show-word-limit /></el-form-item>
        <el-form-item label="内容"><el-input v-model="dispatchForm.content" type="textarea" :rows="3" /></el-form-item>
        <el-form-item label="负责人">
          <el-select v-model="dispatchForm.ownerName" filterable placeholder="请选择负责人" style="width: 100%">
            <el-option v-for="o in dispatchOwnerOptions" :key="o.value" :label="o.label" :value="o.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="截止日期"><el-date-picker v-model="dispatchForm.dueDate" type="date" value-format="YYYY-MM-DD" style="width: 100%" /></el-form-item>
        <el-form-item label="优先级">
          <el-select v-model="dispatchForm.priority" style="width: 100%">
            <el-option label="普通" value="NORMAL" />
            <el-option label="高" value="HIGH" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dispatchVisible = false">取消</el-button>
        <el-button type="primary" :loading="dispatchSaving" @click="submitDispatch">提交督办</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Refresh } from '@element-plus/icons-vue'
import { get, post } from '@/api/http'
import { fmtAmount, fmtDate, fmtTime, systemColor, systemName, severityLabel } from '@/utils/format'

const route = useRoute()
const router = useRouter()

const loading = ref(false)
const activeTab = ref('ordered')
const summary = ref<any>({})

const filters = reactive({
  system: '',
  keyword: '',
  since: '' as any,
  customer: '',
  bizKey: '',
  owner: '',
  bizType: '',
})
const options = reactive<{
  customers: any[]
  businesses: any[]
  ownerGroups: any[]
  bizTypes: any[]
}>({ customers: [], businesses: [], ownerGroups: [], bizTypes: [] })

const axisEvents = ref<any[]>([])
const axisTotal = ref(0)
const axisPage = ref(0)
const axisSize = 40
const axisLoading = ref(false)

const chainsLoading = ref(false)
const chains = ref<any[]>([])
const chainKeyword = ref('')
const chainPage = ref(1)
const chainSize = 20
const chainTotal = ref(0)

const chainVisible = ref(false)
const chainDetail = ref<any>(null)

const eventVisible = ref(false)
const eventDetail = ref<any>(null)


function bizOptionLabel(b: any) {
  const name = b.bizName || b.bizKey || ''
  return b.customerName ? `${name} · ${b.customerName}` : name
}

function ownerParams() {
  const raw = String(filters.owner || '')
  const idx = raw.indexOf('|')
  if (idx < 0) return { ownerDept: '', ownerName: '' }
  return { ownerDept: raw.slice(0, idx), ownerName: raw.slice(idx + 1) }
}

async function loadOptions() {
  try {
    const res = await get<any>('/axis/options')
    options.customers = res?.customers || []
    options.businesses = res?.businesses || []
    options.ownerGroups = res?.ownerGroups || []
    options.bizTypes = res?.bizTypes || []
  } catch {
    // 选项加载失败时保留空选项，不阻塞时间轴
  }
}

async function loadSummary() {
  try {
    summary.value = (await get('/axis/summary')) || {}
  } catch {
    // 忽略
  }
}

async function loadTimeline(reset = true) {
  if (reset) {
    axisPage.value = 0
  }
  axisLoading.value = true
  try {
    const owner = ownerParams()
    const res = await get<any>('/axis/events', {
      system: filters.system,
      keyword: filters.keyword,
      since: filters.since,
      customer: filters.customer,
      bizKey: filters.bizKey,
      bizType: filters.bizType,
      ownerDept: owner.ownerDept,
      ownerName: owner.ownerName,
      page: axisPage.value,
      size: axisSize,
    })
    const items = res?.items || []
    axisEvents.value = reset ? items : [...axisEvents.value, ...items]
    axisTotal.value = Number(res?.total ?? axisEvents.value.length)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载业务时间轴失败')
  } finally {
    axisLoading.value = false
  }
}

function loadMore() {
  axisPage.value += 1
  loadTimeline(false)
}

async function loadChains() {
  chainsLoading.value = true
  try {
    const res = await get<any>('/axis/chains', {
      keyword: chainKeyword.value,
      limit: chainSize * chainPage.value,
    })
    const items = res?.items || []
    chainTotal.value = items.length >= chainSize * chainPage.value ? chainPage.value * chainSize + 1 : (chainPage.value - 1) * chainSize + items.length
    chains.value = items.slice((chainPage.value - 1) * chainSize, chainPage.value * chainSize)
  } catch (e: any) {
    ElMessage.error(e?.message || '加载业务链路失败')
  } finally {
    chainsLoading.value = false
  }
}

function onTabChange(name: any) {
  if (name === 'timeline') loadTimeline(true)
  else if (name === 'chains') loadChains()
  else if (name === 'ordered') loadOrdered(true)
}

async function openChain(row: any) {
  chainDetail.value = row
  chainVisible.value = true
  try {
    const res = await get<any>('/axis/chains', { keyword: row.bizKey, limit: 5 })
    const found = (res?.items || []).find((c: any) => c.bizKey === row.bizKey)
    if (found) chainDetail.value = { ...row, ...found }
  } catch {
    // 使用列表中的数据
  }
}

async function loadChainEvents(chain: any) {
  if (!chain?.bizKey) return
  try {
    const res = await get<any>('/axis/events', { bizKey: chain.bizKey, page: 0, size: 200 })
    chain.recentEvents = res?.items || []
  } catch (e: any) {
    ElMessage.error(e?.message || '加载失败')
  }
}

function openEvent(ev: any) {
  eventDetail.value = ev
  eventVisible.value = true
}

function openSource(url: string) {
  if (!url) return
  window.open(url, '_blank')
}

function laneToSystem(lane?: string) {
  if (lane === 'SALES') return 'CRM'
  if (lane === 'TECH') return 'TECH'
  if (lane === 'EPC') return 'EPC'
  return lane || 'CRM'
}

function timeOnly(v?: string | null) {
  const s = fmtTime(v)
  return s.length >= 16 ? s.slice(11, 16) : '—'
}

function sameDay(a?: string | null, b?: string | null) {
  return fmtDate(a) === fmtDate(b)
}

function dayLabel(v?: string | null) {
  const s = fmtDate(v)
  if (s === '—') return '时间未知'
  const d = new Date(s + 'T00:00:00')
  if (Number.isNaN(d.getTime())) return s
  const today = new Date()
  const yesterday = new Date(today.getFullYear(), today.getMonth(), today.getDate() - 1)
  const todayKey = `${today.getFullYear()}-${String(today.getMonth() + 1).padStart(2, '0')}-${String(today.getDate()).padStart(2, '0')}`
  const yesterdayKey = `${yesterday.getFullYear()}-${String(yesterday.getMonth() + 1).padStart(2, '0')}-${String(yesterday.getDate()).padStart(2, '0')}`
  const text = new Intl.DateTimeFormat('zh-CN', { month: 'long', day: 'numeric', weekday: 'short' }).format(d)
  if (s === todayKey) return `今天 · ${text}`
  if (s === yesterdayKey) return `昨天 · ${text}`
  return text
}

function hasMeta(ev: any) {
  return Boolean(ev.bizName || ev.customerName || ev.bizTypeLabel || ev.phase || ev.actor || ev.ownerName)
}

const orderedKeyword = ref('')
const orderedLoading = ref(false)
const orderedList = ref<any[]>([])
const orderedTotal = ref(0)
const orderedPage = ref(1)
const orderedSize = 20
const stageAxisVisible = ref(false)
const stageAxisBiz = ref<any>(null)
const stageBizInfo = ref<any>(null)
const stageBizInfoLoading = ref(false)

const pagedOrdered = computed(() => {
  const start = (orderedPage.value - 1) * orderedSize
  return orderedList.value.slice(start, start + orderedSize)
})

async function loadOrdered() {
  orderedLoading.value = true
  try {
    const res = await get<any>('/axis/stageboard', { keyword: orderedKeyword.value })
    orderedList.value = res?.items || []
    orderedTotal.value = res?.total ?? orderedList.value.length
    orderedPage.value = 1
    if (res?.errors?.length) {
      ElMessage.warning(res.errors.map((e: any) => `${systemName(e.system)}：${e.message}`).join('；'))
    }
  } catch (e: any) {
    ElMessage.error(e?.message || '加载项目阶段轴失败')
  } finally {
    orderedLoading.value = false
  }
}

const stageModalVisible = ref(false)
const stageModalLoading = ref(false)
const stageModalData = ref<any>(null)
const stageModalStage = ref<any>(null)
const stageModalBiz = ref<any>(null)

const dispatchVisible = ref(false)
const dispatchSaving = ref(false)
const dispatchForm = reactive({ title: '', content: '', ownerName: '', dueDate: '', priority: 'NORMAL' })

const STAGE_STATE_LABEL: Record<number, string> = {
  0: '业务信息', 2: '需求评估', 10: '现场踏勘', 11: '水质分析与工艺方案编制', 3: '方案报价',
  4: '商务谈判', 5: '赢单签约', 13: '生产中', 7: '履约交付', 8: '回款完结', 12: '售后服务',
}

function openStageView(b: any) {
  stageAxisBiz.value = b
  stageModalStage.value = null
  stageModalVisible.value = false
  stageAxisVisible.value = true
  loadStageBizInfo(b)
}

/** 抽屉打开时拉「业务基础信息」（CRM stage=0 的 business 分组），直接显示在阶段轴上方 */
async function loadStageBizInfo(b: any) {
  stageBizInfo.value = null
  const bizKey = b?.key
  if (!bizKey) return
  stageBizInfoLoading.value = true
  try {
    const res = await get<any>('/axis/stage-record', { bizKey, system: 'CRM', stage: '0' })
    const groups = res?.record?.groups || []
    const g = groups.find((x: any) => x?.key === 'business') || null
    stageBizInfo.value = g && (g.fields || []).length ? g : null
  } catch {
    stageBizInfo.value = null
  } finally {
    stageBizInfoLoading.value = false
  }
}

const stageModalTitle = computed(() => {
  const st = stageModalStage.value
  if (!st) return '阶段记录与待填写内容'
  if (st.key === 'ALL_ATTACHMENTS' || st.label === '项目附件资料') return '项目附件资料'
  return `「${st.label}」阶段记录与待填写内容`
})

const stageModalState = computed(() => {
  const st = stageModalStage.value
  if (!st) return ''
  if (st.label === '项目附件资料') return ''
  if (st.afterSale) return st.done ? '售后已完成' : '售后维修中'
  if (st.done) return '已完成'
  if (st.current) return '当前阶段'
  if (st.skipped) return '已跳过'
  return '未开始'
})

const stageModalStateType = computed(() => {
  const s = stageModalState.value
  if (s === '已完成' || s === '售后已完成') return 'success'
  if (s === '当前阶段' || s === '售后维修中') return 'warning'
  return 'info'
})

/** 折叠列表的展开状态：key = `groupKey::entryKey`，默认全部收起，点一行展开详情。 */
const expandedModalKeys = ref<Record<string, boolean>>({})

function isModalKeyOpen(groupKey: any, entryKey: any) {
  return !!expandedModalKeys.value[`${groupKey}::${entryKey}`]
}

function toggleModalKey(groupKey: any, entryKey: any) {
  const k = `${groupKey}::${entryKey}`
  expandedModalKeys.value = { ...expandedModalKeys.value, [k]: !expandedModalKeys.value[k] }
}

/** 当前弹窗是否为「EPC 节点只剩项目级资料」的情形（用于顶部提示）。 */
const modalIsEpItemOnly = computed(() => {
  if (!stageModalData.value) return false
  const sys = String(stageModalStage.value?.system || '').toUpperCase()
  if (sys !== 'EPC') return false
  const groups = stageModalData.value?.record?.groups || []
  const keys = groups.map((g: any) => g?.key)
  return keys.length > 0 && keys.every((k: any) => k === 'project' || k === 'attachments')
})

async function openStageNode(b: any, st: any, idx: number) {
  stageModalStage.value = st
  stageModalBiz.value = b
  stageModalData.value = null
  expandedModalKeys.value = {}
  stageModalVisible.value = true
  stageModalLoading.value = true
  try {
    // 节点属于哪个系统：st.system（MIXED 行的 EPC 节点用 epcKey）
    const sys = String(st.system || b.system || 'CRM').toUpperCase()
    const bizKey = sys === 'EPC' ? (b.epcKey || b.key) : (b.key)
    const params: any = { bizKey, system: sys, isCurrent: !!st.current }
    if (sys === 'EPC') {
      params.stageCode = st.code || st.key
    } else {
      // CRM 数字阶段（0/2/10…）与折叠后的报价节点（QUOTE）统一按字符串传，后端再区分
      const c = st.code != null ? st.code : st.key
      params.stage = c != null ? String(c) : null
    }
    const res = await get<any>('/axis/stage-record', params)
    if (stageModalStage.value === st) {
      stageModalData.value = res || null
    }
  } catch (e: any) {
    ElMessage.error(e?.message || '加载阶段记录失败')
  } finally {
    stageModalLoading.value = false
  }
}

function goPage(path: string) {
  stageAxisVisible.value = false
  router.push(path)
}

/** 抽屉里的「项目附件资料」入口：打开弹窗，展示该 EPC 项目的全部附件（不按阶段过滤）。 */
async function openAllAttachments() {
  const b = stageAxisBiz.value
  if (!b) return
  const bizKey = b.epcKey || b.key
  if (!bizKey) return
  stageModalStage.value = { label: '项目附件资料', system: 'EPC' } as any
  stageModalBiz.value = b
  stageModalData.value = null
  expandedModalKeys.value = {}
  stageModalVisible.value = true
  stageModalLoading.value = true
  try {
    const res = await get<any>('/axis/stage-record', { bizKey, system: 'EPC', stageCode: 'ALL_ATTACHMENTS' })
    stageModalData.value = res || null
  } catch (e: any) {
    ElMessage.error(e?.message || '加载项目附件资料失败')
  } finally {
    stageModalLoading.value = false
  }
}

/** 资料下载：按 entry 的 download 标识调 boss 下载代理，取 blob 触发浏览器保存。 */
async function downloadByMeta(meta: any, fallbackName?: string) {
  if (!meta || !meta.kind) return
  const params = new URLSearchParams()
  params.set('kind', String(meta.kind))
  ;['projectId', 'attachmentId', 'docId', 'orderId', 'voucherId', 'archiveId'].forEach((k) => {
    if (meta[k] !== undefined && meta[k] !== null && meta[k] !== '') params.set(k, String(meta[k]))
  })
  const token = localStorage.getItem('boss_token') || ''
  try {
    const res = await fetch('/boss/admin-api/axis/download?' + params.toString(), {
      headers: { Authorization: 'Bearer ' + token },
    })
    if (!res.ok) {
      // 失败时后端返回 JSON 错误
      let msg = '下载失败'
      try {
        const j = await res.json()
        if (j?.msg) msg = j.msg
      } catch { /* ignore */ }
      ElMessage.error(msg)
      return
    }
    const blob = await res.blob()
    let fileName = fallbackName || 'file'
    const cd = res.headers.get('Content-Disposition') || ''
    const m = /filename\*=UTF-8''([^;]+)/i.exec(cd)
    if (m && m[1]) {
      try { fileName = decodeURIComponent(m[1]) } catch { fileName = m[1] }
    }
    const url = URL.createObjectURL(blob)
    const a = document.createElement('a')
    a.href = url
    a.download = fileName
    document.body.appendChild(a)
    a.click()
    document.body.removeChild(a)
    setTimeout(() => URL.revokeObjectURL(url), 10000)
  } catch (e: any) {
    ElMessage.error(e?.message || '下载失败')
  }
}

const dispatchOwnerOptions = ref<any[]>([])
const DISPATCH_OWNER_SOURCES = [
  { system: 'CRM', dept: 'SALES', label: '销售部' },
  { system: 'TECH', dept: 'TECH', label: '技术部' },
  { system: 'EPC', dept: 'EPC', label: '工程部' },
]

async function loadDispatchOwners() {
  const seen = new Set<string>()
  const options: any[] = []
  for (const src of DISPATCH_OWNER_SOURCES) {
    try {
      const res = await get<any>('/feedback/targets', { system: src.system })
      const users = res?.users || res?.items || []
      for (const u of users) {
        const name = String(u.name ?? u.nickname ?? u.realName ?? u.username ?? u.label ?? '').trim()
        if (!name || seen.has(name)) continue
        seen.add(name)
        const role = String(u.role ?? '').trim()
        options.push({ value: name, label: role ? `${name}（${role}）` : name })
      }
    } catch {
      // 该系统不可用则跳过
    }
  }
  dispatchOwnerOptions.value = options
}

function openDispatchDialog() {
  const b = stageAxisBiz.value || {}
  dispatchForm.title = `${b.bizName || b.key || ''} · ${b.currentStageLabel || '督办'}`
  dispatchForm.content = ''
  dispatchForm.ownerName = ''
  dispatchForm.dueDate = ''
  dispatchForm.priority = 'NORMAL'
  dispatchVisible.value = true
  if (!dispatchOwnerOptions.value.length) loadDispatchOwners()
}

async function submitDispatch() {
  if (!dispatchForm.title || !dispatchForm.title.trim()) {
    ElMessage.warning('请填写督办标题')
    return
  }
  dispatchSaving.value = true
  try {
    await post('/dispatches', {
      title: dispatchForm.title.trim(),
      content: dispatchForm.content,
      ownerName: dispatchForm.ownerName,
      dueDate: dispatchForm.dueDate || null,
      priority: dispatchForm.priority,
    })
    ElMessage.success('督办已创建')
    dispatchVisible.value = false
  } catch (e: any) {
    ElMessage.error(e?.message || '创建督办失败')
  } finally {
    dispatchSaving.value = false
  }
}

const SOURCE_BASE: Record<string, string> = {
  CRM: 'http://localhost:5174',
  EPC: 'http://localhost:5175',
}

function openSourceSystem() {
  const b = stageAxisBiz.value || {}
  const sys = String(b.system || 'CRM').toUpperCase()
  const base = SOURCE_BASE[sys] || ''
  const url = sys === 'EPC'
    ? `${base}/project/${b.epcProjectId || ''}`
    : `${base}/m04/followup-business`
  window.open(url, '_blank')
}

async function reload() {
  loading.value = true
  try {
    await Promise.all([loadOptions(), loadSummary(), loadTimeline(true)])
  } finally {
    loading.value = false
  }
  if (activeTab.value === 'chains') loadChains()
  else if (activeTab.value === 'ordered') {
    const viewKey = stageAxisBiz.value?.key
    await loadOrdered()
    if (viewKey && stageAxisVisible.value) {
      stageAxisBiz.value = orderedList.value.find((b: any) => b.key === viewKey) || stageAxisBiz.value
    }
  }
}

onMounted(async () => {
  const q = String(route.query.tab || '')
  if (['timeline', 'lanes', 'chains', 'ordered'].includes(q)) {
    activeTab.value = q === 'lanes' ? 'timeline' : q
  }
  await Promise.all([loadOptions(), loadSummary()])
  onTabChange(activeTab.value)
})
</script>

<style scoped>
.summary-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 14px;
  margin-bottom: 16px;
}
.summary-card {
  background: #fff;
  border-radius: 14px;
  padding: 16px 18px;
  border: 1px solid var(--boss-border);
  box-shadow: var(--boss-shadow);
}
.summary-card__num {
  font-size: 25px;
  font-weight: 700;
  color: #101828;
  line-height: 1.2;
  letter-spacing: -0.4px;
}
.summary-card__label {
  font-size: 12.5px;
  color: var(--boss-muted);
  margin-top: 4px;
}
.axis-card {
  padding-top: 10px;
}
.filter-bar {
  row-gap: 8px;
}
.axis-wrap {
  min-height: 220px;
}
.axis-empty {
  padding: 20px 0;
}
.timeline {
  position: relative;
  padding: 4px 0 8px;
}
.timeline-day {
  padding-left: 96px;
  margin: 18px 0 10px;
  font-size: 12px;
  font-weight: 600;
  color: #98a2b3;
  letter-spacing: 0.2px;
}
.timeline-day:first-child {
  margin-top: 4px;
}
.timeline-item {
  display: grid;
  grid-template-columns: 78px 18px minmax(0, 1fr);
  gap: 0 10px;
  align-items: stretch;
}
.timeline-time {
  padding-top: 13px;
  text-align: right;
  font-size: 12px;
  color: #98a2b3;
  font-variant-numeric: tabular-nums;
  line-height: 1.4;
}
.timeline-rail {
  position: relative;
  display: flex;
  justify-content: center;
}
.timeline-rail::before {
  content: '';
  position: absolute;
  top: 0;
  bottom: 0;
  width: 1px;
  background: #e4e9f2;
}
.timeline-item:last-child .timeline-rail::before {
  bottom: 22px;
}
.timeline-node {
  position: relative;
  z-index: 1;
  width: 9px;
  height: 9px;
  margin-top: 19px;
  border-radius: 50%;
  box-shadow: 0 0 0 3px #fff;
}
.timeline-card {
  background: #fff;
  border: 1px solid var(--boss-border);
  border-radius: 12px;
  padding: 12px 14px;
  margin-bottom: 10px;
  cursor: pointer;
  transition: border-color 0.15s, box-shadow 0.15s, transform 0.15s;
}
.timeline-card:hover {
  border-color: #cfd9ee;
  box-shadow: 0 8px 20px rgba(15, 23, 42, 0.06);
  transform: translateY(-1px);
}
.timeline-card__head {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.timeline-card__title {
  flex: 1;
  min-width: 0;
  font-size: 14px;
  font-weight: 600;
  color: #1d2939;
  line-height: 1.45;
}
.timeline-card__summary {
  margin-top: 5px;
  font-size: 12.5px;
  color: #667085;
  line-height: 1.55;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.timeline-card__meta {
  margin-top: 8px;
  display: flex;
  flex-wrap: wrap;
  gap: 4px 14px;
  font-size: 12px;
  color: #98a2b3;
}
.sys-badge {
  --c: #3155d9;
  display: inline-flex;
  align-items: center;
  flex: none;
  padding: 2px 8px;
  border-radius: 6px;
  font-size: 11.5px;
  font-weight: 600;
  line-height: 1.45;
  color: var(--c);
  background: color-mix(in srgb, var(--c) 11%, #ffffff);
}
.load-more {
  display: flex;
  justify-content: center;
  padding: 8px 0 4px 96px;
}
.load-more-btn {
  margin-top: 4px;
}
.chain-name {
  font-weight: 600;
  color: #1f2937;
}
.chain-info {
  display: grid;
  grid-template-columns: repeat(2, 1fr);
  gap: 8px 16px;
  margin-top: 12px;
  font-size: 13.5px;
}
.tl-card {
  background: #fff;
  border: 1px solid var(--boss-border);
  border-radius: 10px;
  padding: 9px 11px;
  cursor: pointer;
}
.tl-card:hover {
  border-color: #c7d2fe;
}
.tl-card__title {
  font-size: 13.5px;
  font-weight: 600;
}
.tl-card__summary {
  margin-top: 4px;
  line-height: 1.5;
}
.ordered-wrap {
  min-height: 200px;
}
.ordered-biz {
  border: 1px solid var(--boss-border);
  border-radius: 12px;
  padding: 12px 14px;
  margin-bottom: 12px;
  background: #fff;
}
.ordered-biz__head {
  cursor: pointer;
  margin-bottom: 10px;
}
.ordered-biz__name {
  font-size: 14.5px;
  font-weight: 600;
  color: #1d2939;
}
.ordered-biz__meta {
  margin-top: 3px;
  display: flex;
  gap: 4px 14px;
  flex-wrap: wrap;
  font-size: 12px;
  color: #98a2b3;
}
.stage-chain {
  display: flex;
  align-items: flex-start;
  gap: 0;
  margin-top: 8px;
  padding: 4px 2px 2px;
  overflow-x: auto;
}
.stage-chain .chain-node {
  position: relative;
  flex: 1 0 0;
  min-width: 70px;
  display: flex;
  flex-direction: column;
  align-items: center;
  color: #9ca3af;
}
.stage-chain .chain-node:not(:last-child)::after {
  content: '';
  position: absolute;
  top: 13px;
  left: calc(50% + 17px);
  width: calc(100% - 34px);
  height: 2px;
  background: #e5e7eb;
  z-index: 0;
}
.stage-chain .chain-node.done:not(:last-child)::after {
  background: #67c23a;
}
.stage-chain .chain-node .dot {
  position: relative;
  z-index: 1;
  width: 26px;
  height: 26px;
  line-height: 26px;
  text-align: center;
  border-radius: 50%;
  border: 1px solid #d1d5db;
  background: #f9fafb;
  color: #9ca3af;
  font-size: 13px;
  font-weight: 600;
  margin-bottom: 7px;
  transition: all 0.2s ease;
}
.stage-chain .chain-node.done .dot {
  border-color: #67c23a;
  background: #f0f9eb;
  color: #67c23a;
}
.stage-chain .chain-node.current .dot {
  border-color: #409eff;
  background: #409eff;
  color: #fff;
  box-shadow: 0 0 0 3px rgba(64, 158, 255, 0.16);
}
.stage-chain .chain-node.current .chain-label {
  color: #409eff;
  font-weight: 600;
}
.stage-chain .chain-node.done .chain-label {
  color: #4b5563;
}
.stage-chain .chain-node.skipped .dot {
  border-color: #d1d5db;
  background: #f3f4f6;
  color: #9ca3af;
  box-shadow: none;
  font-size: 11px;
}
.stage-chain .chain-node.skipped .chain-label {
  color: #9ca3af;
  font-weight: 400;
}
.stage-chain .chain-node.after-sale-node.current .dot {
  border-color: #e6a23c;
  background: #e6a23c;
  box-shadow: 0 0 0 3px rgba(230, 162, 60, 0.18);
}
.stage-chain .chain-node.after-sale-node.current .chain-label {
  color: #d48806;
}
.stage-chain .chain-node.after-sale-node.current:not(:last-child)::after {
  background: #e5e7eb;
}
.stage-chain .chain-node.after-sale-node.done .dot {
  border-color: #67c23a;
  background: #f0f9eb;
  color: #67c23a;
}
.stage-chain .chain-node.skipped:not(:last-child)::after {
  background: #e5e7eb;
}
.stage-chain .chain-node:hover .dot {
  transform: scale(1.08);
}
.stage-chain .chain-node.skipped:hover .dot {
  transform: none;
}
.stage-chain .chain-label {
  min-height: 34px;
  font-size: 13px;
  text-align: center;
  line-height: 1.35;
  padding: 0 2px;
  word-break: break-word;
}
.stage-chain .stage-clickable {
  cursor: pointer;
}
.stage-view-head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 6px;
}
.stage-view-title {
  font-size: 15px;
  font-weight: 600;
  color: #1d2939;
}
.stage-view-meta {
  margin-bottom: 10px;
}
.stage-axis-card {
  border-radius: 12px;
}
.stage-axis-card__title {
  font-size: 14px;
  font-weight: 700;
  color: #1d2939;
  margin-bottom: 4px;
}

.stage-biz-info__grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(230px, 1fr));
  gap: 6px 24px;
  padding-top: 4px;
}
.stage-biz-info__item {
  display: flex;
  gap: 8px;
  font-size: 13px;
  line-height: 22px;
  min-width: 0;
}
.stage-biz-info__label {
  color: #667085;
  flex: 0 0 auto;
}
.stage-biz-info__value {
  color: #1d2939;
  font-weight: 500;
  overflow-wrap: anywhere;
}

.stage-chain .chain-node.selected .dot {
  box-shadow: 0 0 0 3px rgba(64, 158, 255, 0.28);
}
.stage-gm-bar {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px dashed var(--boss-border);
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.stage-modal {
  min-height: 120px;
}
.stage-modal__head {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
  flex-wrap: wrap;
}
.stage-modal__summary {
  color: #475467;
  font-size: 13px;
  line-height: 1.5;
}
.stage-modal__section {
  font-size: 14px;
  font-weight: 700;
  color: #1d2939;
  margin: 14px 0 8px;
}
.stage-modal__section-tip {
  margin-left: 6px;
  font-size: 12px;
  font-weight: 400;
  color: #98a2b3;
}
.stage-modal__empty {
  color: #98a2b3;
  font-size: 12.5px;
  padding: 4px 0;
}
.stage-modal__group {
  border: 1px solid var(--boss-border);
  border-radius: 10px;
  padding: 8px 12px;
  margin-bottom: 8px;
  background: #fff;
}
.stage-modal__group-title {
  font-size: 13px;
  font-weight: 600;
  color: #1d2939;
  margin-bottom: 6px;
}
.stage-modal__caret {
  color: #98a2b3;
  font-size: 12px;
  width: 12px;
  flex: none;
}
.stage-modal__row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 8px;
  border-radius: 6px;
  cursor: pointer;
  user-select: none;
}
.stage-modal__row:hover {
  background: #f4f7fb;
}
.stage-modal__row--open {
  background: #f0f6ff;
}
.stage-modal__row-title {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  color: #1d2939;
  word-break: break-word;
}
.stage-modal__row-count {
  flex: none;
  font-size: 12px;
  color: #98a2b3;
}
.stage-modal__row-arrow {
  flex: none;
  font-size: 12px;
  color: #409eff;
}
.stage-modal__dl {
  flex: none;
  font-size: 12px;
  color: #409eff;
  padding: 0 6px;
  border: 1px solid #c6e2ff;
  border-radius: 4px;
  cursor: pointer;
  line-height: 18px;
  background: #f4f9ff;
}
.stage-modal__dl:hover {
  background: #409eff;
  color: #fff;
  border-color: #409eff;
}
.stage-modal__att-list {
  margin-top: 6px;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.stage-modal__att-row {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12.5px;
  color: #475467;
}
.stage-modal__att-name {
  flex: 1;
  min-width: 0;
  word-break: break-all;
}
.stage-modal__detail {
  margin: 2px 0 8px 20px;
  padding: 8px 10px;
  border-left: 2px solid #e5e9f0;
  background: #fafcff;
  border-radius: 0 8px 8px 0;
}
.stage-modal__fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 4px 18px;
  font-size: 13px;
}
.stage-modal__field {
  display: flex;
  gap: 8px;
}
.stage-modal__field--full {
  grid-column: 1 / -1;
}
.stage-modal__label {
  color: #667085;
  flex: none;
  min-width: 82px;
}
.stage-modal__value {
  color: #1d2939;
  word-break: break-all;
}
.stage-modal__entry-text {
  font-size: 12.5px;
  color: #475467;
  margin-bottom: 4px;
}
@media (max-width: 900px) {
  .summary-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
  }
  .timeline-item {
    grid-template-columns: 46px 16px minmax(0, 1fr);
    gap: 0 6px;
  }
  .timeline-day {
    padding-left: 68px;
  }
  .load-more {
    padding-left: 68px;
  }
}
</style>
